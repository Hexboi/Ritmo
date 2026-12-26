package it.timeapp

import android.app.AlertDialog
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle

class StatisticsPage(
    private val activity: MainActivity,
    private val body: LinearLayout,
    private var today: LocalDate = LocalDate.now()
) {
    private val locale = activity.appLocale
    private val packages = activity.config.trackedApps()
    private val names = packages.associateWith { activity.appName(it) }
    private val filters = buildList {
        add(activity.getString(R.string.stats_all) to packages)
        for (group in activity.config.groups) {
            add(activity.getString(R.string.stats_group, group.name) to group.apps)
        }
        for ((pkg, name) in names.entries.sortedBy { it.value.lowercase(locale) }) add(name to setOf(pkg))
    }
    private var filter = 0
    private var range = DateRange.containing(today, Period.WEEK)
    private var pending: DateRange? = null
    private var loaded: DateRange? = null
    private var request = 0
    private var stopped = false
    private var trackingWarning: TextView? = null
    private var selectedBar = -1
    private var byOpens = false
    private var rows = emptyList<DailyUsage>()
    private val periods = listOf(R.string.stats_day, R.string.stats_week, R.string.stats_month, R.string.stats_year)

    internal fun refreshStatus() {
        trackingWarning?.visibility = if (LimitService.connected) View.GONE else View.VISIBLE
    }

    internal fun onStop() {
        trackingWarning = null
        stopped = true
        request++
        range = pending ?: range
        pending = null
        loaded = null
        rows = emptyList()
        // Keep the scroll extent, but release chart listeners, app icons and their views.
        body.minimumHeight = body.height
        body.removeAllViews()
    }

    internal fun onStart() {
        stopped = false
        if (body.childCount == 0) {
            body.label(activity.getString(R.string.stats_loading)).translationY =
                (body.parent as ScrollView).scrollY.toFloat()
        }
    }

    fun refresh() {
        if (stopped) return
        if (packages.isEmpty()) return show(emptyList())
        val now = LocalDate.now()
        val next = if (range.start > now || (range.period != Period.CUSTOM && today in range.start..range.end))
            DateRange.containing(now, range.period) else range
        today = now
        if (body.childCount == 0) body.label(activity.getString(R.string.stats_loading))
        changeRange(next, force = true)
    }

    fun showImported(first: LocalDate) {
        filter = 0
        byOpens = false
        selectedBar = -1
        changeRange(DateRange(minOf(first, today), today), force = true)
        (body.parent as ScrollView).scrollTo(0, 0)
    }

    private fun changeRange(next: DateRange, force: Boolean = false) {
        val token = ++request
        val cached = loaded
        if (next != range) selectedBar = -1
        if (stopped || !force && (cached == null || (next.chartStart >= cached.chartStart && next.end <= cached.end))) {
            pending = null
            range = next
            if (!stopped) draw()
            return
        }
        pending = next
        History.load(activity, packages, next) {
            if (request != token || activity.isDestroyed || !body.isAttachedToWindow) return@load
            pending = null
            loaded = next
            range = next
            show(it)
        }
    }

    internal fun show(data: List<DailyUsage>) {
        rows = data
        draw()
    }

    private fun date(value: LocalDate, pattern: String = "dMMMy"): String {
        val layout = DateFormat.getBestDateTimePattern(locale, pattern)
        return value.format(DateTimeFormatter.ofPattern(layout, locale))
    }

    private fun periodLabel(end: LocalDate) = when (range.period) {
        Period.YEAR -> range.start.year.toString()
        Period.MONTH -> date(range.start, "MMMMy").replaceFirstChar { it.titlecase(locale) }
        Period.DAY -> date(range.start, "EEEdMMMy")
        else -> if (range.start == end) date(end) else {
            val pattern = if (range.start.year == end.year) "dMMM" else "dMMMy"
            "${date(range.start, pattern)} – ${date(end)}"
        }
    }

    private fun chooseFilter(index: Int) {
        filter = index
        draw()
        (body.parent as ScrollView).scrollTo(0, 0)
    }

    internal fun draw(): Unit = with(activity) {
        body.minimumHeight = 0
        body.removeAllViews()
        val header = pageHeader(body, getString(R.string.stats_title))
        if (packages.isEmpty()) {
            body.statsEmpty(R.string.stats_no_apps)
            body.put(action(getString(R.string.home_add), true) { picker() }, 12)
            return@with
        }
        if (range.end < today || range.period == Period.CUSTOM) {
            header.put(action(getString(R.string.stats_today)) {
                changeRange(DateRange.containing(today, if (range.period == Period.CUSTOM) Period.DAY else range.period))
            }.apply { contentDescription = getString(R.string.stats_current) }, width = WRAP_CONTENT)
        }
        val (title, selected) = filters[filter]
        val menu = body.put(stack(row = true), 12)
        menu.isBaselineAligned = false
        menu.put(action(title) {
            AlertDialog.Builder(activity).setTitle(R.string.stats_filter)
                .setSingleChoiceItems(filters.map { it.first }.toTypedArray(), filter) { dialog, index ->
                    dialog.dismiss()
                    chooseFilter(index)
                }.setNegativeButton(R.string.action_cancel, null).showPanel()
        }.apply {
            contentDescription = getString(R.string.stats_filter) + ", " + title
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            expandIcon(6)
            rounded(R.color.panel, 16, true)
            pad(14, 8)
        }, width = 0, weight = 1f)
        val custom = range.period == Period.CUSTOM
        menu.put(action(getString(R.string.stats_dates), custom) {
            pickRange(range, today) { changeRange(it) }
        }.apply {
            startIcon(R.drawable.ic_calendar)
            rounded(if (custom) R.color.brand else R.color.tint, 16, true)
        }, width = WRAP_CONTENT, left = 8)

        val report = UsageReport(rows, selected, range, today)
        val tabs = body.put(choices(periods, range.period.ordinal, R.color.panel) {
            val date = report.dates.getOrNull(selectedBar) ?: report.end
            changeRange(DateRange.containing(date.coerceIn(range.start, report.end), Period.entries[it]))
        }, 10)
        for (i in periods.indices) {
            tabs.getChildAt(i).layoutParams.width = WRAP_CONTENT
        }
        val navigation = body.put(stack(row = true), 10)
        navigation.arrow(true, R.string.stats_prev) { changeRange(range.shift(-1)) }
        navigation.put(stack(), width = 0, weight = 1f)
            .label(periodLabel(report.end), 16, bold = true).gravity = Gravity.CENTER
        navigation.arrow(false, R.string.stats_next, range.end < today) { changeRange(range.shift(1)) }

        val first = report.first
        if (first == null || report.end < first) {
            body.statsEmpty(if (byOpens) R.string.stats_source_opens else R.string.stats_empty_hint)
        } else {
            drawChart(report)
            if (report.byApp.isEmpty()) body.label(getString(R.string.stats_empty), 15, 16, R.color.muted)
            else if (!byOpens || report.byApp.values.any { it.local }) {
                body.label(getString(R.string.stats_apps), 20, 18, bold = true)
                drawApps(body, report, selected.size > 1)
            }
        }
        val since = if (byOpens) report.firstLocal else first
        if (since != null) body.label(getString(R.string.stats_since, date(since)), 14, 14, R.color.muted)
        trackingWarning = body.label(getString(R.string.stats_off), 14, 12, R.color.warning)
        refreshStatus()
        historyImport.panel(body)
        body.label(getString(R.string.stats_privacy), 13, 12, R.color.muted)
        Unit
    }

    private fun source(sum: Totals) = activity.getString(when {
        byOpens || sum.importedMillis == 0L -> R.string.app_name
        sum.importedMillis == sum.millis -> R.string.stats_source_android
        else -> R.string.stats_source_both
    })

    private fun drawApps(parent: LinearLayout, report: UsageReport, interactive: Boolean) = with(activity) {
        val total = report.total.value(byOpens) ?: 0L
        val percent = if (interactive && total > 0) NumberFormat.getPercentInstance(locale) else null
        for ((pkg, sum) in report.byApp.entries.sortedByDescending { it.value.value(byOpens) }) {
            if (byOpens && !sum.local) continue
            val card = if (interactive) parent.panel(top = 8) {
                chooseFilter(filters.indexOfLast { it.second.size == 1 && pkg in it.second })
            } else parent.panel(top = 8)
            card.pad(14, 12)
            val row = card.put(stack(row = true))
            showIcon(row.put(ImageView(activity), width = dp(36), height = dp(36)), pkg)
            val text = row.put(stack(), width = 0, weight = 1f, left = 10)
            text.label(names.getValue(pkg), 16, bold = true)
            val opens = resources.getQuantityString(R.plurals.home_opens, sum.opens, sum.opens)
            val time = durationLabel(sum.millis)
            val line = when {
                report.hasImports -> (if (byOpens) opens else time) + " · " + source(sum)
                byOpens -> "$opens · $time"
                else -> "$time · $opens"
            }
            text.label(line, 14, 2, R.color.muted)
            if (percent != null) {
                val share = (sum.value(byOpens) ?: 0L).toDouble() / total
                val label = percent.format(share)
                row.label(label, 15, color = R.color.brand, bold = true).apply {
                    contentDescription = getString(R.string.stats_share, label)
                    pad(4, 0)
                }
                card.shareBar(share)
            }
            if (interactive) row.chevron()
        }
    }

    private fun drawChart(report: UsageReport): Unit = with(activity) {
        val card = body.panel(top = 10)
        card.put(choices(listOf(R.string.stats_time, R.string.stats_opens), if (byOpens) 1 else 0, R.color.page) {
            byOpens = it == 1
            draw()
        })
        val number = NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 1 }
        val total = report.total
        val days = if (byOpens) report.localDays else report.elapsedDays
        val value = total.value(byOpens)
        val values = card.put(stack(row = true), 14)
        val showDays = range.period != Period.DAY && days > 0
        val figures = if (showDays) values.put(stack(), width = 0, weight = 1.35f) else values
        fun metric(title: Int, amount: String) {
            val main = title == R.string.stats_total
            val column = if (showDays) figures.put(stack(), if (main) 0 else 6)
                else figures.put(stack(), width = 0, weight = 1f)
            column.label(getString(title), 13, color = R.color.muted)
            column.label(amount, if (main && showDays) 26 else 19,
                color = if (main) R.color.brand else R.color.ink, bold = true)
        }
        fun formatted(amount: Long?) = when {
            amount == null -> "—"
            byOpens -> number.format(amount)
            else -> durationLabel(amount)
        }
        metric(R.string.stats_total, formatted(value))
        if (range.period == Period.DAY) {
            if (byOpens) metric(R.string.stats_time, if (total.local)
                durationLabel(total.millis - total.importedMillis) else "—")
            else metric(R.string.stats_opens, if (total.local) number.format(total.opens) else "—")
        } else metric(R.string.stats_daily_average, when {
            value == null || days == 0 -> "—"
            byOpens -> number.format(value.toDouble() / days)
            else -> durationLabel(value / days)
        })

        if (showDays) values.activeDays(if (byOpens) report.localActiveDays else report.activeDays, days)
        val heading = when {
            range.period == Period.DAY -> R.string.stats_last_week
            report.unit == Period.DAY -> R.string.stats_by_day
            report.unit == Period.MONTH -> R.string.stats_by_month
            else -> R.string.stats_by_year
        }
        val series = report.bars.map { it.value(byOpens) }
        val max = formatted(series.filterNotNull().maxOrNull())
        val caption = card.put(stack(row = true), 14)
        caption.put(stack(), width = 0, weight = 1f).label(getString(heading), 14, bold = true)
        caption.label(getString(R.string.stats_peak, max), 13, color = R.color.muted)
        val labels = report.dates.map { day ->
            when (report.unit) {
                Period.YEAR -> day.year.toString()
                Period.MONTH -> day.month.getDisplayName(TextStyle.SHORT_STANDALONE, locale).trimEnd('.')
                else -> if (report.dates.size <= 7)
                    day.dayOfWeek.getDisplayName(TextStyle.SHORT_STANDALONE, locale).trimEnd('.')
                else day.dayOfMonth.toString()
            }
        }
        val initial = selectedBar.takeIf { it in labels.indices }
            ?: series.indexOfLast { it != null }.takeIf { it >= 0 } ?: labels.lastIndex
        val detail = stack(row = true).apply {
            rounded(R.color.tint, 18)
            pad(8)
        }
        lateinit var chart: UsageChart
        var index = initial
        lateinit var previous: View
        lateinit var next: View
        val summary = stack().apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        val dateLabel = summary.label("", 14, color = R.color.muted).apply { gravity = Gravity.CENTER }
        val amount = summary.label("", 17, color = R.color.brand, bold = true).apply { gravity = Gravity.CENTER }
        val origin = summary.label("", 13, color = R.color.muted).apply { gravity = Gravity.CENTER }
        fun select(i: Int) {
            index = i
            chart.select(i)
            val day = report.dates[i]
            val label = when (report.unit) {
                Period.YEAR -> day.year.toString()
                Period.MONTH -> date(day, "MMMy")
                else -> date(day, "EEEdMMM")
            }
            val sum = report.bars[i]
            val detailValue = when {
                series[i] == null -> getString(R.string.stats_source_missing)
                byOpens -> resources.getQuantityString(R.plurals.home_opens, sum.opens, sum.opens)
                else -> durationLabel(sum.millis)
            }
            dateLabel.text = label
            amount.text = detailValue
            val info = if (report.hasImports && series[i] != null) source(sum) else ""
            origin.text = info
            origin.visibility = if (info.isEmpty()) View.GONE else View.VISIBLE
            summary.contentDescription = listOf(getString(R.string.stats_detail), label, detailValue, info)
                .filter { it.isNotEmpty() }.joinToString(", ")
            previous.isEnabled = i > 0
            next.isEnabled = i < labels.lastIndex
            previous.alpha = if (previous.isEnabled) 1f else .4f
            next.alpha = if (next.isEnabled) 1f else .4f
        }
        fun pick(i: Int) {
            selectedBar = i
            select(i)
        }
        previous = detail.arrow(true, R.string.stats_prev_bar) { pick(index - 1) }
        detail.put(summary, width = 0, weight = 1f)
        next = detail.arrow(false, R.string.stats_next_bar) { pick(index + 1) }
        val imported = if (byOpens || !report.hasImports) null else report.bars.map { it.importedMillis }
        chart = card.put(UsageChart(activity, series, labels, initial, imported, ::pick),
            top = 6, height = dp(170))
        card.put(detail, 10)
        select(initial)
        if (report.hasImports) {
            val note = if (byOpens) R.string.stats_source_opens else R.string.stats_source_time
            card.label(getString(note), 13, 12, R.color.muted)
        }
    }
}
