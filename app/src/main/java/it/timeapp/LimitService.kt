package it.timeapp

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserManager
import android.telecom.TelecomManager
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import java.time.Instant
import java.time.ZoneId

class LimitService : AccessibilityService() {
    companion object {
        private const val SAVE_INTERVAL_MS = 60_000L
        private const val BOOT_UNLOCK_MS = 60_000L
        internal val connectionListeners = mutableSetOf<() -> Unit>()
        private var instance: LimitService? = null
            set(value) {
                if (field === value) return
                field = value
                connectionListeners.forEach { it() }
            }
        val bound: Boolean get() = instance != null
        val connected: Boolean get() = instance?.let { Store.accessAccepted(it) } == true
        fun refresh() {
            instance?.reload() ?: return
            connectionListeners.forEach { it() }
        }
        fun controlsOpened() { instance?.takeIf { it.foreground != null }?.change(null) }
        fun focusAlarm(context: Context) {
            val service = instance
            if (service != null && connected) service.focusChanged()
            else FocusSilence.sync(context, false)
        }
    }

    private val timer = Handler(Looper.getMainLooper())
    private val focusHandler = Handler(Looper.getMainLooper())
    private var focusEmergency: String? = null
    private var focusListening = false
    private var focusState: FocusState? = null
    private val power by lazy { getSystemService(POWER_SERVICE) as PowerManager }
    private val keyguard by lazy { getSystemService(KEYGUARD_SERVICE) as KeyguardManager }
    private lateinit var engine: Engine
    private var saved = emptyMap<String, Usage>()
    private val closedDays = mutableListOf<DailyUsage>()
    private var monitored = emptySet<String>()
    private var keyboard: String? = null
    private var launcher: String? = null
    private var foreground: String? = null
    private var lastWindowTime = 0L
    private var awaitingUnlock = false
    private var bootUnlockUntil = 0L
    private var dialogVisible = false
    private val overlay = BlockOverlay(this)
    private var pending: Block? = null
    private var listening = false

    // Only the service is available during Direct Boot. All user data stays credential-protected.
    private var waitingForStorage = false
    private val firstUnlock = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // These broadcasts are only hints. Recheck storage before touching preferences.
            if (!waitingForStorage) return
            connectWhenReady()
            // A late unlock hint may precede storage readiness even after the initial checks ended.
            if (waitingForStorage) retryStorageCheck()
        }
    }

    // USER_UNLOCKED can arrive several seconds after the first app window. For a short
    // period after binding or waking, recheck only UserManager, never preferences.
    private val storageCheck = object : Runnable {
        var remaining = 0

        override fun run() {
            if (!waitingForStorage) return
            connectWhenReady()
            remaining--
            if (waitingForStorage && remaining > 0) timer.postDelayed(this, 500)
        }
    }

    private fun retryStorageCheck() {
        timer.removeCallbacks(storageCheck)
        storageCheck.remaining = 60
        timer.postDelayed(storageCheck, 500)
    }

    private fun stopWaitingForStorage() {
        if (!waitingForStorage) return
        waitingForStorage = false
        timer.removeCallbacks(storageCheck)
        unregisterReceiver(firstUnlock)
    }

    override fun onServiceConnected() {
        if (Build.VERSION.SDK_INT >= 33) setCacheEnabled(false)
        if (instance !== this) instance?.disconnect()
        connectWhenReady()
    }

    private fun connectWhenReady() {
        if (Build.VERSION.SDK_INT >= 24) {
            val users = getSystemService(UserManager::class.java)
            if (users?.isUserUnlocked != true) {
                if (waitingForStorage) return
                val filter = IntentFilter(Intent.ACTION_USER_UNLOCKED).apply {
                    addAction(Intent.ACTION_USER_PRESENT)
                    addAction(Intent.ACTION_SCREEN_ON)
                }
                if (Build.VERSION.SDK_INT >= 33) {
                    registerReceiver(firstUnlock, filter, Context.RECEIVER_NOT_EXPORTED)
                } else registerReceiver(firstUnlock, filter)
                waitingForStorage = true
                // The user may have unlocked between our first check and registration.
                if (users?.isUserUnlocked != true) {
                    retryStorageCheck()
                    return
                }
            }
        }
        // A SIM or a starting System UI can report a secure keyguard without a device credential.
        if (Build.VERSION.SDK_INT >= 24 && !keyguard.isDeviceSecure) {
            bootUnlockUntil = when {
                waitingForStorage -> SystemClock.elapsedRealtime() + BOOT_UNLOCK_MS
                // A late bind may miss Direct Boot. Use the original boot clock, not a new minute.
                keyguard.isKeyguardLocked -> BOOT_UNLOCK_MS
                else -> 0L
            }
        }
        stopWaitingForStorage()
        reload()
        // Only publish an instance once it can safely answer consent and configuration queries.
        instance = this
    }

    private fun reload() {
        // Android can bind us from Settings before the in-app disclosure is accepted.
        if (!Store.accessAccepted(this)) {
            stopMonitoring()
            subscribe()
            return
        }
        Store.reconcileTimer(this)
        val config = Store.config(this)
        val focus = config.focus
        val launchable = if (focus.needsAllApps) launchablePackages() else emptySet()
        val targets = config.monitored() + focus.targets(launchable, config.groups)
        val starting = monitored.isEmpty() && targets.isNotEmpty()
        // Register before the package manager lookups. Window events run on this same
        // main thread and are checked against the final set of protected apps below.
        if (starting) subscribe(targets)
        // Resolve once on reload, never on a window transition. Ignore the system chooser.
        launcher = if (Build.VERSION.SDK_INT >= 31 && targets.isNotEmpty()) {
            defaultHomePackage()?.takeUnless { it == "android" || it.isBlank() }
        } else null
        // Include Home before the slower role lookups, so an early return can cancel the first entry.
        if (starting && launcher != null) subscribe(targets)
        if (monitored.isEmpty()) {
            engine = Engine(config, Store.usage(this)) { day ->
                if (day.pkg in engine.config.trackedApps()) closedDays.add(day)
            }
            saved = engine.usage.toMap()
        }
        val rulesChanged = engine.config != config
        val reset = config.resetGroupKeys(engine.config)
        engine.config = config
        if (rulesChanged) focusEmergency = null
        updateFocus()
        if (targets.isEmpty()) {
            keyboard = null
            monitored = emptySet()
        } else {
            keyboard = defaultKeyboardPackage()
            monitored = targets - protectedApps(this, keyboard)
        }
        foreground?.let { if (it !in monitored) change(null, save = false) }
        // A temporary protected role must not discard a group member's counters.
        engine.usage.keys.removeAll(reset)
        engine.usage.keys.retainAll(config.trackedApps() + config.groups.map { it.usageKey })
        persist()
        val listen = targets.isNotEmpty() || focus.configured
        if (listening != listen) {
            if (listening) unregisterReceiver(systemEvents) else {
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_USER_PRESENT)
                    addAction(Intent.ACTION_TIME_CHANGED)
                    addAction(Intent.ACTION_TIMEZONE_CHANGED)
                    addAction(Intent.ACTION_INPUT_METHOD_CHANGED)
                    addAction(TelecomManager.ACTION_DEFAULT_DIALER_CHANGED)
                    addAction(NotificationManager.ACTION_NOTIFICATION_POLICY_ACCESS_GRANTED_CHANGED)
                }
                if (Build.VERSION.SDK_INT >= 33) {
                    registerReceiver(systemEvents, filter, Context.RECEIVER_NOT_EXPORTED)
                } else registerReceiver(systemEvents, filter)
                // On Marshmallow and Android 16+, Home can resume the launcher behind
                // the prompt before it receives focus, without a launcher window event.
                if (Build.VERSION.SDK_INT == 23 || Build.VERSION.SDK_INT >= 36) listenForHome()
            }
            listening = listen
        }
        if (!starting || targets != monitored) subscribe()
        if (rulesChanged && !awaitingUnlock) foreground?.let { change(it) }
    }

    private val packageChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (instance === this@LimitService && focusListening) reload()
        }
    }

    private fun updateFocus() {
        val focus = engine.config.focus
        if (focus.configured != focusListening) {
            if (focus.configured) {
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_PACKAGE_ADDED)
                    addAction(Intent.ACTION_PACKAGE_REMOVED)
                    addAction(Intent.ACTION_PACKAGE_CHANGED)
                    addDataScheme("package")
                }
                if (Build.VERSION.SDK_INT >= 33) registerReceiver(packageChanges, filter, Context.RECEIVER_NOT_EXPORTED)
                else registerReceiver(packageChanges, filter)
            } else unregisterReceiver(packageChanges)
            focusListening = focus.configured
        }
        focusHandler.removeCallbacksAndMessages(null)
        val now = System.currentTimeMillis()
        val current = if (focus.configured) focus.state(now, SystemClock.elapsedRealtime()) else null
        if (focusState?.plan != current?.plan || focusState?.timer != current?.timer) focusEmergency = null
        focusState = current
        FocusSilence.sync(this, current?.silent == true)
        val edge = current?.nextChange
        FocusBoundaryReceiver.schedule(this, edge?.takeIf { focus.needsSilence && FocusSilence.granted(this) })
        if (edge != null) focusHandler.postDelayed({ focusChanged() }, (edge - now).coerceAtLeast(1L))
    }

    private fun focusChanged() {
        if (instance !== this || !focusListening) return
        val previous = focusState
        val pkg = foreground
        if (engine.config.focus.timer?.let { it.elapsedEnd <= SystemClock.elapsedRealtime() } == true) {
            reload()
        } else {
            updateFocus()
            if (previous != focusState && pkg != null && !awaitingUnlock) {
                change(if (unlocked()) pkg else null, clockPrompt = pending)
            }
        }
        connectionListeners.forEach { it() }
    }

    private fun subscribe(packages: Set<String> = monitored) {
        // Supply all dynamic settings from limits.xml without a synchronous read from Android.
        val info = AccessibilityServiceInfo()
        info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
        info.notificationTimeout = 0L
        info.eventTypes = if (packages.isEmpty()) 0 else AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        // Android 6–11 accumulates package filters and cannot clear them to observe exits.
        info.packageNames = if (Build.VERSION.SDK_INT >= 31 && foreground == null && packages.isNotEmpty()) {
            // A delayed entry and its Home exit can arrive in one batch. Android has
            // already filtered both by then, so subscribing to exits on entry is too late.
            (packages + listOfNotNull(launcher)).toTypedArray()
        } else null
        serviceInfo = info
    }

    @Suppress("DEPRECATION")
    private val legacyCloseDialogs = Intent.ACTION_CLOSE_SYSTEM_DIALOGS

    private fun listenForHome() {
        val filter = IntentFilter(legacyCloseDialogs)
        val senderPermission = android.Manifest.permission.BIND_ACCESSIBILITY_SERVICE
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(systemEvents, filter, senderPermission, null, Context.RECEIVER_NOT_EXPORTED)
        } else {
            // API 23 has no receiver flags. Restrict the sender with a signature permission.
            @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
            registerReceiver(systemEvents, filter, senderPermission, null)
        }
    }

    private val systemEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> change(null)
                legacyCloseDialogs -> if (pending != null && intent.getStringExtra("reason") == "homekey") {
                    change(null)
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    if (focusListening) focusChanged()
                    if (awaitingUnlock && unlocked()) change(foreground)
                }
                NotificationManager.ACTION_NOTIFICATION_POLICY_ACCESS_GRANTED_CHANGED ->
                    if (focusListening) updateFocus()
                Intent.ACTION_INPUT_METHOD_CHANGED, TelecomManager.ACTION_DEFAULT_DIALER_CHANGED -> reload()
                Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> {
                    if (focusListening) {
                        Store.reconcileTimer(this@LimitService)
                        updateFocus()
                        connectionListeners.forEach { it() }
                    }
                    foreground?.let { pkg ->
                    // Unlock evaluates the rule with the current time zone and wall clock.
                    if (awaitingUnlock) return@let
                    // A prompt without a deadline needs a choice, not a new session.
                    if (!unlocked()) change(null)
                    else if (pending == null || pending?.retryMillis != null || focusListening)
                        change(pkg, clockPrompt = pending)
                    }
                }
            }
        }
    }

    private val Block.retryMillis: Long?
        get() = retryAt?.takeIf { it.isAfter(now) }?.toInstant()?.toEpochMilli()

    private fun unlocked() = power.isInteractive && !keyguard.isKeyguardLocked

    private fun permissionPrompt(pkg: String, name: String): Boolean {
        if (pkg !in permissionControllers && pkg !in packageInstallers) return false
        // Android presents several permission dialogs as activities, distinct from Settings.
        return when (val screen = name.substringAfterLast('.')) {
            "GrantPermissionsActivity", "ReviewPermissionsActivity", "PermissionRationaleActivity",
            "ReviewOngoingUsageActivity", "ReviewAccessibilityServicesActivity", "RequestRoleActivity",
            "ConfirmationActivity" -> true
            else -> pkg in permissionControllers && (!screen.endsWith("Activity") || "Dialog" in screen)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (instance !== this || monitored.isEmpty() ||
            event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        // The overlay and HOME action belong to the phone. Ignore known external displays.
        if (Build.VERSION.SDK_INT >= 33 && event.displayId > Display.DEFAULT_DISPLAY) return
        // A pane appearing or disappearing within a window is not a switch between apps.
        if (event.contentChangeTypes != AccessibilityEvent.CONTENT_CHANGE_TYPE_UNDEFINED) return
        val pkg = event.packageName?.toString() ?: return
        // Our own dialog is a window, not a switch away from the limited app.
        if (pkg == packageName && overlay.showing) return
        val name = event.className?.toString().orEmpty()
        val activity = name.endsWith("Activity")
        if (name.endsWith("PopupWindow")) return
        // Launcher3 attaches its taskbar even after USER_PRESENT. Its partial frame
        // is not a Home transition. Dismissing an existing block here lets taps
        // reach the app until the next activity event. Real Home windows and
        // the system Home action still take their normal paths.
        if (!event.isFullScreen && name == "android.widget.FrameLayout" && pkg != "android") {
            val unlocking = awaitingUnlock && bootUnlockUntil > SystemClock.elapsedRealtime() &&
                keyguard.isKeyguardLocked
            val blocking = Build.VERSION.SDK_INT >= 36 && pending != null && !dialogVisible
            if (blocking && pkg == launcher) return
            if ((unlocking || blocking) && pkg == defaultHomePackage()) return
        }
        if ((pkg == keyboard || pkg == "com.android.systemui") && !activity) return
        // A delayed entry is still valid unless a newer window has already superseded it.
        // Keep delivery order for equal timestamps and ignore invalid clocks for ordering.
        val sent = event.eventTime
        if (sent > 0L && sent < lastWindowTime) return
        val dialog = permissionPrompt(pkg, name) || name.endsWith("Dialog") || (pkg == "android" && !activity)
        if (!dialog && sent in 1L..SystemClock.uptimeMillis()) lastWindowTime = sent
        val target = pkg.takeIf { it in monitored }
        if (target == foreground && !awaitingUnlock) {
            if (dialogVisible) {
                dialogVisible = false
                pending?.let { showBlock(pkg, it) }
            }
            return
        }
        if (dialog) {
            dialogVisible = foreground != null
            overlay.hide()
            return
        }

        if (target == null || !power.isInteractive) {
            change(null)
        } else if (keyguard.isKeyguardLocked) {
            // Some phones report the new window just before ACTION_USER_PRESENT.
            change(null, waitForUnlock = true)
            track(target)
            checkUnlock(maxOf(bootUnlockUntil, SystemClock.elapsedRealtime() + 5_000L))
        } else change(target)
    }

    // At boot without a PIN, the keyguard can disappear late with no USER_PRESENT.
    // Leaving the app or turning the screen off cancels the checks via change(null).
    private fun checkUnlock(until: Long) {
        timer.postDelayed({
            when {
                unlocked() -> change(foreground)
                SystemClock.elapsedRealtime() < until && power.isInteractive -> checkUnlock(until)
                else -> change(null)
            }
        }, 1_000)
    }

    private fun track(pkg: String?) {
        val changedMode = (foreground == null) != (pkg == null)
        if (foreground != pkg) {
            dialogVisible = false
            focusEmergency = null
        }
        foreground = pkg
        if (changedMode && Build.VERSION.SDK_INT >= 31) subscribe()
    }

    private fun change(
        pkg: String?, save: Boolean = true, emergency: Boolean = false, waitForUnlock: Boolean = false,
        clockPrompt: Block? = null
    ) {
        timer.removeCallbacksAndMessages(null)
        awaitingUnlock = waitForUnlock
        if (!waitForUnlock) bootUnlockUntil = 0L
        track(pkg)
        val continuing = engine.emergencyActive && pkg == engine.active
        val now = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        if (emergency && pending?.reason == BlockReason.FOCUS) focusEmergency = pkg
        val focusBlock = if (pkg != null && focusListening && focusEmergency != pkg) {
            val time = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
            engine.config.focus.state(now, elapsed).block(pkg, engine.config.groups, time)
        } else null
        val decision = if (focusBlock != null) {
            // End the billed session before showing Focus. Never collect usage just for Focus.
            engine.step(null, now, elapsed)
            Decision(block = focusBlock)
        } else engine.step(pkg, now, elapsed, emergency = emergency || continuing)
        if (save) persist()
        val block = decision.block
        // A clock sync can change the remaining delay without changing what the user sees.
        // Keep the original callbacks and their pending block when only the delay changed.
        if (clockPrompt != null && pkg != null && overlay.showing && block != null &&
            block.now.toLocalDate() == clockPrompt.now.toLocalDate() &&
            block.copy(now = clockPrompt.now) == clockPrompt) {
            block.retryMillis?.let { return scheduleRetry(pkg, clockPrompt, it) }
        }
        overlay.hide()
        pending = null
        if (pkg == null) return
        if (block != null) {
            pending = block
            // Run after queued exits and dialogs. A delayed callback can outlive
            // the brief time the OS lets a background service run after an event.
            timer.post { showBlock(pkg, block) }
        } else decision.delayMs?.let { delay ->
            // Persist long sessions even if Android later kills the process without onDestroy.
            // Reuse the active session timer and never postpone the actual deadline.
            timer.postDelayed({ change(if (unlocked()) foreground else null) },
                delay.coerceIn(1L, SAVE_INTERVAL_MS))
        }
    }

    private fun showBlock(pkg: String, block: Block) {
        if (pending !== block || foreground != pkg || dialogVisible || overlay.showing) return
        if (!unlocked()) return change(null)
        val rule = engine.config.rules[pkg]?.takeIf { it.enabled }
        val retry = block.retryMillis
        if (retry != null && retry <= System.currentTimeMillis()) return change(pkg)
        val shown = overlay.show(pkg, block, rule,
            onClose = { closeApp(block, rule) },
            onEmergency = {
                if (pending === block && !dialogVisible) {
                    if (unlocked()) change(pkg, emergency = true) else change(null)
                }
            })
        if (!shown) return closeApp(block, rule, fallback = true)
        // Waiting behind the prompt never consumes time. Recheck only at the next allowed instant.
        if (retry != null) scheduleRetry(pkg, block, retry)
    }

    private fun scheduleRetry(pkg: String, block: Block, retry: Long) {
        timer.removeCallbacksAndMessages(null)
        timer.postDelayed({
            if (pending === block && !dialogVisible) change(if (unlocked()) pkg else null)
        }, (retry - System.currentTimeMillis()).coerceAtLeast(1))
    }

    private fun closeApp(block: Block, rule: Rule?, fallback: Boolean = false) {
        if (pending !== block || dialogVisible) return
        if (!unlocked()) return change(null)
        val home = performGlobalAction(GLOBAL_ACTION_HOME)
        if (fallback || !home) {
            val ui = applicationContext.withPreferences()
            val reason = ui.blockMessage(block, rule)
            val message = if (home) reason else ui.getString(R.string.access_home_failed, reason)
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        }
        if (home || fallback) change(null)
        else if (!overlay.showing) foreground?.let { showBlock(it, block) }
    }

    private fun persist() {
        if (engine.usage == saved && closedDays.isEmpty()) return
        Store.saveUsage(this, engine.usage, closedDays)
        closedDays.clear()
        saved = engine.usage.toMap()
    }

    override fun onInterrupt() = Unit

    private fun disconnect() {
        stopWaitingForStorage()
        if (instance !== this) return
        instance = null
        stopMonitoring()
    }

    private fun stopMonitoring() {
        focusHandler.removeCallbacksAndMessages(null)
        if (focusListening) {
            unregisterReceiver(packageChanges)
            FocusBoundaryReceiver.schedule(this, null)
            FocusSilence.sync(this, false)
        }
        focusListening = false
        focusState = null
        focusEmergency = null
        overlay.hide()
        pending = null
        foreground = null
        lastWindowTime = 0L
        awaitingUnlock = false
        bootUnlockUntil = 0L
        dialogVisible = false
        timer.removeCallbacksAndMessages(null)
        if (listening) unregisterReceiver(systemEvents)
        listening = false
        if (monitored.isNotEmpty() && engine.active != null) {
            engine.step(null, System.currentTimeMillis(), SystemClock.elapsedRealtime())
            persist()
        }
        monitored = emptySet()
        keyboard = null
        launcher = null
    }

    override fun onUnbind(intent: Intent): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }
}
