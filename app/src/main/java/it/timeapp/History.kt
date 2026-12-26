package it.timeapp

import android.content.Context
import android.content.SharedPreferences
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.os.Handler
import android.os.Looper
import java.time.LocalDate
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

data class DailyUsage(
    val pkg: String, val date: LocalDate, val millis: Long, val opens: Int,
    val imported: Boolean = false, val endDate: LocalDate = date
)

object History {
    private const val DATABASE = "history.db"
    private const val PENDING = "pendingDays"
    private val worker = ThreadPoolExecutor(0, 1, 5, TimeUnit.SECONDS, LinkedBlockingQueue())

    // Queue completed days in the same preference edit that replaces their counters.
    // A package name alone is a deletion. Replay deletions first if the app was added again.
    @Synchronized
    internal fun persistChanges(
        context: Context, edit: SharedPreferences.Editor,
        days: List<DailyUsage> = emptyList(), removed: Set<String> = emptySet()
    ) {
        val app = context.applicationContext
        val pending = Store.prefs(app).getStringSet(PENDING, null).orEmpty().toMutableSet()
        if (removed.isNotEmpty()) {
            pending.removeAll { it.substringBefore('|') in removed }
            pending.addAll(removed)
        }
        for (day in days) {
            pending.add("${day.pkg}|${day.date.toEpochDay()}|${day.millis}|${day.opens}")
        }
        edit.putStringSet(PENDING, pending).apply()
        worker.execute { archive(app, emptySet()) }
    }

    @Synchronized
    private fun acknowledge(prefs: SharedPreferences, written: Set<String>) {
        val left = prefs.getStringSet(PENDING, null).orEmpty() - written
        val edit = prefs.edit()
        if (left.isEmpty()) edit.remove(PENDING) else edit.putStringSet(PENDING, left)
        edit.apply()
    }

    private inline fun <T> SQLiteDatabase.transaction(block: () -> T): T {
        beginTransaction()
        try {
            val result = block()
            setTransactionSuccessful()
            return result
        } finally {
            endTransaction()
        }
    }

    private inline fun <T> database(app: Context, pending: Set<String>, block: (SQLiteDatabase) -> T): T =
        app.openOrCreateDatabase(DATABASE, Context.MODE_PRIVATE, null).use { db ->
            if (db.version == 0) db.transaction {
                // Rows in the unversioned table were measured locally.
                db.execSQL("CREATE TABLE IF NOT EXISTS days (pkg TEXT, day INTEGER, ms INTEGER, " +
                    "opens INTEGER, PRIMARY KEY(pkg, day)) WITHOUT ROWID")
                db.execSQL("ALTER TABLE days ADD COLUMN imported INTEGER NOT NULL DEFAULT 0")
                db.version = 1
            }
            if (pending.isNotEmpty()) {
                db.transaction {
                    for (pkg in pending) if ('|' !in pkg) db.delete("days", "pkg=?", arrayOf(pkg))
                    for (record in pending) if ('|' in record) {
                        db.execSQL("INSERT OR REPLACE INTO days (pkg, day, ms, opens) VALUES (?, ?, ?, ?)",
                            record.split('|').toTypedArray())
                    }
                }
                acknowledge(Store.prefs(app), pending)
            }
            block(db)
        }

    private fun SQLiteDatabase.queryDays(pkg: String, range: DateRange?): Cursor {
        val select = "SELECT day, ms, opens, imported FROM days WHERE pkg=?"
        if (range == null) return rawQuery("$select ORDER BY day", arrayOf(pkg))
        val start = range.chartStart.toEpochDay()
        // Time and openings can start on different dates. UNION avoids counting either twice.
        return rawQuery("SELECT * FROM ($select ORDER BY day LIMIT 1) " +
            "UNION SELECT * FROM ($select AND imported=0 ORDER BY day LIMIT 1) " +
            "UNION $select AND day BETWEEN ? AND ? ORDER BY day",
            arrayOf(pkg, pkg, pkg, start.toString(), range.end.toEpochDay().toString()))
    }

    private fun archive(app: Context, packages: Set<String>, range: DateRange? = null): List<DailyUsage> {
        try {
            val prefs = Store.prefs(app)
            val pending = prefs.getStringSet(PENDING, null).orEmpty()
            if (pending.none { '|' in it } && !app.getDatabasePath(DATABASE).exists()) {
                if (pending.isNotEmpty()) acknowledge(prefs, pending)
                return emptyList()
            }
            return database(app, pending) { db ->
                buildList {
                    for (pkg in packages) {
                        db.queryDays(pkg, range).use { rows ->
                            while (rows.moveToNext()) {
                                add(DailyUsage(pkg, LocalDate.ofEpochDay(rows.getLong(0)),
                                    rows.getLong(1), rows.getInt(2), rows.getInt(3) != 0))
                            }
                        }
                    }
                }
            }
        } catch (_: RuntimeException) {
            // A full or unavailable database must not interfere with enforcement. Retry on next use.
            return emptyList()
        }
    }

    fun importAndroid(context: Context, packages: Set<String>, done: (ImportResult) -> Unit) =
        importAndroid(context, packages, AndroidHistory::read, done)

    internal fun importAndroid(
        context: Context, packages: Set<String>,
        read: (Context, Set<String>, LocalDate) -> List<DailyUsage>, done: (ImportResult) -> Unit
    ) {
        val app = context.applicationContext
        val requested = packages.toSet()
        worker.execute {
            val result = try {
                val today = LocalDate.now()
                val selected = requested.intersect(Store.config(app).trackedApps())
                val rows = if (selected.isEmpty()) emptyList() else read(app, selected, today)
                if (rows.isEmpty()) ImportResult() else importDays(app, selected, rows, today)
            } catch (_: Exception) {
                ImportResult(failed = true)
            }
            Handler(Looper.getMainLooper()).post { done(result) }
        }
    }

    private fun importDays(app: Context, selected: Set<String>, rows: List<DailyUsage>, today: LocalDate): ImportResult {
        val current = Store.usage(app)
        val pending = Store.prefs(app).getStringSet(PENDING, null).orEmpty()
        return database(app, pending) { db ->
            // A rule might have been removed while Android was reading its history.
            val tracked = selected.intersect(Store.config(app).trackedApps())
            val cutoff = tracked.associateWith { pkg ->
                val limit = minOf(today.toEpochDay(), current[pkg]?.date ?: Long.MAX_VALUE)
                db.rawQuery("SELECT day FROM days WHERE pkg=? AND imported=0 ORDER BY day LIMIT 1",
                    arrayOf(pkg)).use { cursor ->
                    if (cursor.moveToFirst()) minOf(limit, cursor.getLong(0)) else limit
                }
            }
            db.transaction {
                var saved = 0
                var first: LocalDate? = null
                db.compileStatement("INSERT OR IGNORE INTO days (pkg, day, ms, opens, imported) " +
                    "VALUES (?, ?, ?, 0, 1)").use { insert ->
                    for (row in rows) {
                        val before = cutoff[row.pkg] ?: continue
                        val date = row.date.toEpochDay()
                        if (row.endDate < row.date || row.endDate.toEpochDay() >= before || row.millis <= 0) continue
                        insert.bindString(1, row.pkg)
                        insert.bindLong(2, date)
                        insert.bindLong(3, row.millis)
                        // The table has no rowid. Count inserted rows only.
                        if (insert.executeUpdateDelete() > 0) {
                            saved++
                            first = minOf(first ?: row.date, row.date)
                        }
                    }
                }
                ImportResult(saved, first)
            }
        }
    }

    fun load(context: Context, packages: Set<String>, range: DateRange? = null, done: (List<DailyUsage>) -> Unit) {
        val app = context.applicationContext
        val selected = packages.toSet()
        worker.execute {
            val current = Store.usage(app)
            val totals = archive(app, selected, range).filterTo(mutableListOf()) {
                current[it.pkg]?.date != it.date.toEpochDay()
            }
            for (pkg in selected) {
                val u = current[pkg] ?: continue
                if (u.opens > 0 || u.millis > 0) {
                    totals.add(DailyUsage(pkg, LocalDate.ofEpochDay(u.date), u.millis, u.opens))
                }
            }
            Handler(Looper.getMainLooper()).post { done(totals) }
        }
    }
}
