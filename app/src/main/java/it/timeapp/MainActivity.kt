package it.timeapp

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import java.time.LocalDate
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

class MainActivity : Activity() {
    lateinit var config: Config
        private set
    private lateinit var root: FrameLayout
    private var onHome = true
    private var inSettings = false
    internal var aboutSection: AboutSection? = null
    private var updateStatus: (() -> Unit)? = null
    internal var focusUpdate: (() -> Unit)? = null
    private var controls: ControlsPage? = null
    private val connectionChanged: () -> Unit = {
        if (config.focus.timer?.let { it.elapsedEnd <= SystemClock.elapsedRealtime() } == true)
            config = config.copy(focus = config.focus.copy(timer = null))
        updateStatus?.invoke()
        focusUpdate?.invoke()
    }
    internal var statistics: StatisticsPage? = null
        private set
    internal val historyImport = HistoryImport(this)
    private val worker = ThreadPoolExecutor(0, 1, 5, TimeUnit.SECONDS, LinkedBlockingQueue())
    private val iconViews = Collections.synchronizedMap(WeakHashMap<ImageView, String>())
    @Volatile private var icons: LruCache<String, Drawable.ConstantState>? = null

    override fun attachBaseContext(base: Context) = super.attachBaseContext(base.withPreferences())

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        applyAppearance()
        root = FrameLayout(this)
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val screen = root.getChildAt(0) ?: return@addOnLayoutChangeListener
            val params = screen.layoutParams
            val width = contentWidth()
            if (params.width != width) {
                params.width = width
                screen.layoutParams = params
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT
            ) { navigateBack() }
        }
        if (Build.VERSION.SDK_INT >= 30) {
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT < 35) window.setDecorFitsSystemWindows(false)
            root.setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or
                    WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }
        setContentView(root)
        config = Store.config(this)
        historyImport.waiting = state?.getBoolean("usageAccess") == true
        val savedAbout = state?.getString("about")
        if (historyImport.waiting) openStatistics()
        else if (state?.getBoolean("controls") == true) openControls(state.getString("checking"))
        else if (savedAbout != null) aboutPage(AboutSection.entries.firstOrNull { it.name == savedAbout }
            ?: AboutSection.OVERVIEW)
        else if (state?.getBoolean("settings") == true) preferencesPage()
        else if (state?.containsKey("focusPlan") == true) openFocus(state.getBoolean("focusPlan"))
        else if (intent?.action == "android.app.action.AUTOMATIC_ZEN_RULE") openFocus()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        focusPlanTab?.let { outState.putBoolean("focusPlan", it) }
        aboutSection?.let { outState.putString("about", it.name) }
        outState.putBoolean("settings", inSettings)
        outState.putBoolean("controls", controls != null)
        outState.putString("checking", controls?.checking?.name)
        outState.putBoolean("usageAccess", historyImport.waiting)
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        icons = LruCache(12)
        statistics?.onStart()
        // Home rebuilds on resume. Other screens keep their fields and scroll position.
        if (!onHome) iconViews.forEach { view, pkg -> loadIcon(view, pkg) }
        LimitService.connectionListeners.add(connectionChanged)
    }

    override fun onStop() {
        LimitService.connectionListeners.remove(connectionChanged)
        statistics?.onStop()
        if (statistics != null) iconViews.clear()
        icons?.evictAll()
        icons = null
        iconViews.forEach { view, _ -> view.setImageDrawable(null) }
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (Build.VERSION.SDK_INT < 24 || !isInMultiWindowMode) LimitService.controlsOpened()
        if (onHome) {
            config = Store.config(this)
            home()
        } else focusUpdate?.invoke()
        controls?.onReturn()
        historyImport.onReturn()
        if (!historyImport.busy) statistics?.refresh()
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    @Deprecated("Compatibilità con Android 6–12")
    override fun onBackPressed() = navigateBack()

    internal fun navigateBack() {
        when (aboutSection) {
            null -> if (onHome) finish() else home()
            AboutSection.OVERVIEW -> preferencesPage()
            else -> aboutPage()
        }
    }

    private fun contentWidth() = if (root.width - root.paddingLeft - root.paddingRight > dp(640))
        dp(640) else MATCH_PARENT

    fun page(home: Boolean = false, scroll: Boolean = true, settings: Boolean = false): LinearLayout {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(root.windowToken, 0)
        worker.queue.clear()
        iconViews.clear()
        onHome = home
        inSettings = settings
        aboutSection = null
        updateStatus = null
        focusUpdate = null
        focusPlanTab = null
        controls = null
        statistics = null
        val body = stack().apply { pad(18, 18) }
        val screen = if (scroll) ScrollView(this).apply { addView(body) } else body
        root.removeAllViews()
        val params = FrameLayout.LayoutParams(contentWidth(), MATCH_PARENT, Gravity.CENTER_HORIZONTAL)
        root.addView(screen, params)
        return body
    }

    fun openStatistics() {
        val screen = StatisticsPage(this, page())
        statistics = screen
        updateStatus = screen::refreshStatus
        screen.refresh()
    }

    fun openControls(checking: String? = null) {
        val screen = ControlsPage(this, page(), checking)
        controls = screen
        updateStatus = screen::refresh
        screen.refresh()
    }

    fun loadApps(page: View, show: (List<InstalledApp>) -> Unit) {
        worker.execute {
            val apps = selectableApps(this)
            runOnUiThread { if (!isDestroyed && page.isAttachedToWindow) show(apps) }
        }
    }

    fun releaseIcon(view: ImageView) {
        iconViews.remove(view)
        view.setImageDrawable(null)
    }

    fun showIcon(view: ImageView, pkg: String, cacheOnly: Boolean = false) {
        if (iconViews[view] == pkg) return
        if (cacheOnly && icons?.get(pkg) == null) return releaseIcon(view)
        iconViews[view] = pkg
        loadIcon(view, pkg)
    }

    private fun loadIcon(view: ImageView, pkg: String) {
        val cache = icons ?: return
        val cached = cache.get(pkg)
        view.displayIcon(cached?.newDrawable(resources))
        if (cached != null) return
        worker.execute {
            // A recycled row may have changed app while this request was queued.
            if (icons !== cache || iconViews[view] != pkg) return@execute
            val icon = appIconOrNull(pkg) ?: packageManager.defaultActivityIcon
            runOnUiThread {
                if (icons !== cache || iconViews[view] != pkg) return@runOnUiThread
                icon.constantState?.let { cache.put(pkg, it) }
                view.displayIcon(icon)
            }
        }
    }

    fun notice(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    fun removeButton(title: String, remove: () -> Unit) = action(getString(R.string.rule_remove)) {
        AlertDialog.Builder(this).setTitle(title)
            .setMessage(getString(R.string.home_remove_hint) + "\n\n" + getString(R.string.stats_remove_history))
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.rule_remove) { _, _ -> remove() }.showPanel(destructive = true)
    }.apply {
        setTextColor(paletteColor(R.color.warning))
        rounded(R.color.peach, 24, true)
    }

    internal var focusPlanTab: Boolean? = null

    fun save(nextConfig: Config) {
        val next = nextConfig.validGroups()
        if (next.focus != nextConfig.focus) notice(getString(R.string.focus_removed_group))
        val ask = !config.hasActiveLimits() && next.hasActiveLimits()
        val added = Store.save(this, next, config)
        config = next
        LimitService.refresh()
        home()
        historyImport.onAdded(added)
        if (ask && needsDisclosure()) requestAccess()
    }

    internal fun usagePermissions() {
        AlertDialog.Builder(this)
            .setTitle(R.string.setup_usage)
            .setMessage(R.string.usage_message)
            .setPositiveButton(R.string.access_open) { _, _ -> openControlSetting(ControlSetting.USAGE) }
            .setNegativeButton(R.string.action_cancel, null).showPanel()
    }

    internal fun privacyPolicy() {
        AlertDialog.Builder(this)
            .setTitle(R.string.privacy_title)
            .setMessage(R.string.privacy_message)
            .setPositiveButton(R.string.action_close, null).showPanel()
    }

    private fun needsDisclosure() = !Store.accessAccepted(this) || (!LimitService.bound && !enabledInSettings())

    internal fun permissions() {
        if (needsDisclosure()) requestAccess() else openControlSetting(ControlSetting.ACCESSIBILITY)
    }

    private fun requestAccess() {
        val extra = if (Build.VERSION.SDK_INT >= 33)
            "\n\n" + getString(R.string.access_restricted) else ""
        AlertDialog.Builder(this)
            .setTitle(R.string.access_title)
            .setMessage(getString(R.string.access_message) + extra + backgroundHint())
            .setPositiveButton(R.string.access_accept) { _, _ ->
                Store.acceptAccess(this)
                if (LimitService.bound) LimitService.refresh()
                else if (!enabledInSettings()) openControlSetting(ControlSetting.ACCESSIBILITY)
            }
            .setNegativeButton(R.string.action_cancel, null).showPanel()
    }

    internal fun enabledInSettings(): Boolean {
        val id = ComponentName(this, LimitService::class.java)
        return try {
            Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == id }
        } catch (_: SecurityException) {
            false
        }
    }

    fun home() {
        val page = page(home = true)
        val now = System.currentTimeMillis()
        val day = LocalDate.now().toEpochDay()
        val usage = Store.usage(this)
        val tracked = config.trackedApps()
        val today = usage.filter { (pkg, u) -> u.date == day && pkg in tracked }
        val elapsed = SystemClock.elapsedRealtime()

        with(page) {
            val hero = put(FrameLayout(context).apply {
                rounded(R.color.tint, 24)
                clipToOutline = true
                minimumHeight = dp(136)
            })
            hero.addView(QuietLake(context, banner = true), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            val titleRow = context.stack(row = true).apply { pad(16, 16) }
            val title = titleRow.put(context.stack(), width = 0, weight = .62f)
            titleRow.put(android.widget.Space(context), width = 0, height = 0, weight = .38f)
            title.label(getString(R.string.app_name).uppercase(), 12, color = R.color.brand, bold = true)
                .letterSpacing = .13f
            title.label(getString(R.string.home_title), 25, 4, bold = true).apply {
                if (Build.VERSION.SDK_INT >= 29) {
                    breakStrategy = android.graphics.text.LineBreaker.BREAK_STRATEGY_BALANCED
                }
                if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
            }
            hero.addView(titleRow, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER_VERTICAL))
            hero.addView(settingsButton(), FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.END)
                .apply { topMargin = dp(10); marginEnd = dp(10) })

            val menu = panel().apply { pad(0) }
            fun shortcut(tap: () -> Unit) = menu.put(context.stack(row = true)).apply {
                rounded(R.color.panel, 20, true)
                pad(14, 12)
                isFocusable = true
                setOnClickListener { tap() }
            }
            val card = shortcut(::openControls)
            val shield = card.badge(R.drawable.ic_controls)
            val controlText = card.put(context.stack(), width = 0, weight = 1f, left = 12)
            val heading = controlText.label("", 17, bold = true)
            val detail = controlText.label("", 14, 2, R.color.muted)
            card.chevron()
            fun refreshStatus() {
                val hasRules = config.hasActiveLimits()
                val connected = LimitService.connected
                val checkBattery = hasRules && connected && shouldCheckXiaomiBattery()
                val showAlert = hasRules && (!connected || checkBattery)
                shield.rounded(if (showAlert) R.color.peach else R.color.tint, 14)
                shield.setColorFilter(paletteColor(if (showAlert) R.color.warning else R.color.brand))
                val status = when {
                    !hasRules -> R.string.home_empty
                    checkBattery -> R.string.home_check_battery
                    connected -> R.string.home_active
                    LimitService.bound -> R.string.home_consent
                    enabledInSettings() -> R.string.home_waiting
                    else -> R.string.home_inactive
                }
                heading.setText(status)
                detail.setText(when (status) {
                    R.string.home_waiting -> R.string.home_limits_pending
                    R.string.home_check_battery -> R.string.home_xiaomi_limits
                    else -> R.string.setup_banner
                })
                heading.setTextColor(paletteColor(if (showAlert) R.color.warning else R.color.ink))
            }
            updateStatus = ::refreshStatus
            refreshStatus()
            menu.put(View(context), left = 66, height = dp(1)).setBackgroundColor(paletteColor(R.color.page))
            val stats = shortcut(::openStatistics)
            stats.badge(R.drawable.ic_stats)
            val summary = stats.put(context.stack(), width = 0, weight = 1f, left = 12)
            summary.label(getString(R.string.stats_open), 17, bold = true)
            if (today.isNotEmpty()) {
                val count = today.values.sumOf { it.opens }
                val opens = resources.getQuantityString(R.plurals.home_opens, count, count)
                val time = durationLabel(today.values.sumOf { it.millis })
                summary.label(getString(R.string.home_today, time, opens), 14, 2, R.color.muted)
            }
            stats.chevron()
            menu.put(View(context), left = 66, height = dp(1)).setBackgroundColor(paletteColor(R.color.page))
            val focusRow = shortcut { openFocus(planTab = config.focus.timer == null && config.focus.plan != null) }
            val focusIcon = focusRow.badge(R.drawable.ic_focus)
            val focusText = focusRow.put(context.stack(), width = 0, weight = 1f, left = 12)
            focusText.label(getString(R.string.focus_title), 17, bold = true)
            val status = focusText.label("", 14, 2, R.color.muted)
            focusRow.chevron()
            fun showFocus() {
                val focus = config.focus
                val state = focus.state(System.currentTimeMillis(), SystemClock.elapsedRealtime())
                val active = state.timer != null || state.plan != null
                val live = active && LimitService.connected
                focusIcon.rounded(if (live) R.color.brand else R.color.tint, 14)
                focusIcon.setColorFilter(paletteColor(if (live) R.color.on_brand else R.color.brand))
                status.text = when {
                    active && !live -> getString(R.string.home_limits_pending)
                    state.timerEnd != null -> focusUntil(state.timerEnd)
                    state.plan != null -> getString(R.string.focus_active)
                    focus.plan?.enabled == true -> getString(R.string.focus_planned)
                    else -> getString(R.string.focus_intro)
                }
            }
            focusUpdate = ::showFocus
            showFocus()

            section(R.string.home_apps, config.rules.isEmpty(), R.string.home_apps_hint,
                R.string.home_add, R.string.action_add) { picker() }
            for ((pkg, rule) in config.rules) {
                val u = today[pkg] ?: Usage()
                val block = if (!rule.enabled) null else {
                    // A preview can change both the app and all of its group counters.
                    Engine(config, usage.toMutableMap()).step(pkg, now, elapsed).block
                }
                panel(top = 8, click = { editRule(pkg) }).apply {
                    val row = put(context.stack(row = true))
                    showIcon(row.put(ImageView(context), width = dp(40), height = dp(40)), pkg)
                    val content = row.put(context.stack(), width = 0, weight = 1f, left = 12)
                    content.label(appName(pkg), 17, bold = true)
                    row.chevron()
                    ruleSummary(content, rule, u.millis, u.opens, block)
                }
            }
            section(R.string.home_groups, config.groups.isEmpty(), R.string.home_groups_hint,
                R.string.home_create_group, R.string.home_create_short) { picker(-1) }
            config.groups.forEachIndexed { index, group ->
                val rule = group.rule
                val ms = group.apps.sumOf { today[it]?.millis ?: 0L }
                val opens = group.opensToday(usage, day)
                val block = if (!rule.enabled || group.apps.isEmpty()) null else
                    Engine(Config(groups = listOf(group)), usage.toMutableMap())
                        .step(group.previewApp(usage), now, elapsed).block
                panel(top = 8, click = { picker(index) }).apply {
                    val row = put(context.stack(row = true))
                    row.badge(R.drawable.ic_group)
                    val content = row.put(context.stack(), width = 0, weight = 1f, left = 12)
                    content.label(group.name, 17, bold = true)
                    row.chevron()
                    ruleSummary(content, rule, ms, opens, block, group.apps.size)
                }
            }
            label(getString(R.string.home_footer), 13, 16, R.color.muted)
        }
    }

    private fun LinearLayout.section(title: Int, empty: Boolean, hint: Int, add: Int, short: Int,
                                     tap: () -> Unit) {
        val row = put(context.stack(row = true), if (empty) 22 else 14)
        row.put(context.stack(), width = 0, weight = 1f).label(getString(title), 20, bold = true)
        val button = action(getString(if (empty) add else short), primary = empty && title == R.string.home_apps,
            tap = tap).apply {
            startIcon(R.drawable.ic_plus)
            contentDescription = getString(add)
        }
        if (empty) {
            val card = panel(top = 10)
            card.label(getString(hint), color = R.color.muted)
            card.put(button, top = 12, width = WRAP_CONTENT)
        } else row.put(button, width = WRAP_CONTENT, left = 8)
    }

    private fun LinearLayout.ruleSummary(content: LinearLayout, rule: Rule, ms: Long, opens: Int,
                                         block: Block?, members: Int? = null) {
        val time = durationLabel(ms)
        val minutes = if (rule.daily > 0) getString(R.string.home_time_used, time, rule.daily) else time
        val opened = resources.getQuantityString(R.plurals.home_opens, opens, opens)
        val count = if (rule.opens > 0) getString(R.string.home_opens_limit, opened, rule.opens) else opened
        if (rule.enabled && rule.daily > 0 && rule.opens > 0) {
            val title = if (members == null) getString(R.string.stats_today)
                else resources.getQuantityString(R.plurals.selected_count, members, members)
            content.label(title, 14, 2, R.color.muted)
            val meters = put(context.stack(row = true), 10).apply {
                isBaselineAligned = false
                gravity = Gravity.BOTTOM
            }
            meters.put(context.stack(), width = 0, weight = 1f)
                .budget(minutes, ms / (rule.daily * 60_000.0))
            meters.put(context.stack(), width = 0, weight = 1f, left = 14)
                .budget(count, opens.toDouble() / rule.opens)
        } else {
            val summary = when {
                members == null -> getString(R.string.home_today, minutes, count)
                !rule.enabled -> resources.getQuantityString(R.plurals.selected_count, members, members)
                else -> resources.getQuantityString(R.plurals.home_group_today, members, members, "$minutes · $count")
            }
            content.label(summary, 14, 2, R.color.muted)
            if (rule.enabled && rule.daily > 0) progress(ms / (rule.daily * 60_000.0))
            if (rule.enabled && rule.opens > 0) progress(opens.toDouble() / rule.opens)
        }
        val hint = when {
            !rule.enabled -> getString(if (members == null) R.string.home_paused else R.string.group_paused)
            members != null && block?.reason == BlockReason.GROUP -> getString(R.string.home_time_up)
            block != null -> blockMessage(block)
            else -> listOfNotNull(
                if (members != null && rule.daily > 0) getString(R.string.home_time_left,
                    durationLabel(rule.daily * 60_000L - ms)) else null,
                if (rule.session > 0) getString(R.string.home_session, rule.session) else null,
                if (rule.schedules.isNotEmpty()) getString(R.string.schedule_title) else null
            ).joinToString(" · ")
        }
        if (hint.isNotEmpty()) label(hint, 14, 10, when {
            block != null -> R.color.warning
            rule.enabled -> R.color.brand
            else -> R.color.muted
        }, bold = true)
    }

    private fun LinearLayout.budget(text: String, fraction: Double) {
        label(text, 14, color = R.color.muted, bold = true)
        progress(fraction)
    }

    private fun LinearLayout.progress(fraction: Double) = shareBar(fraction, full = fraction >= 1)
}
