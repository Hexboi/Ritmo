package it.timeapp

import android.accessibilityservice.AccessibilityService
import android.app.Dialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.graphics.text.LineBreaker
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ScrollView
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal class BlockOverlay(
    private val service: AccessibilityService,
    // If the package manager stalls, keep only the newest waiting prompt.
    private val icons: Executor = ThreadPoolExecutor(
        0, 1, 5, TimeUnit.SECONDS, LinkedBlockingQueue(1), ThreadPoolExecutor.DiscardOldestPolicy()
    )
) {
    private val main = Handler(Looper.getMainLooper())
    private var dialog: Dialog? = null
    val showing get() = dialog?.isShowing == true

    fun show(pkg: String, block: Block, rule: Rule?, onClose: () -> Unit, onEmergency: () -> Unit): Boolean {
        hide()
        // Keep the service's window token, but pick up preferences changed since it connected.
        val current = service.applicationContext.withPreferences()
        val base = ContextThemeWrapper(service, R.style.AppTheme).apply {
            applyOverrideConfiguration(Configuration().apply {
                if (Build.VERSION.SDK_INT >= 24) setLocales(current.resources.configuration.locales)
                else setLocale(current.appLocale)
                uiMode = current.resources.configuration.uiMode
            })
        }
        val prompt = Dialog(base, R.style.AppTheme)
        val ui = prompt.context.apply { applyPalette() }
        val window = prompt.window ?: return false
        window.setType(TYPE_ACCESSIBILITY_OVERLAY)
        window.setBackgroundDrawable(ColorDrawable(ui.paletteColor(R.color.page)))
        window.setWindowAnimations(0)
        window.setTitle(ui.getString(R.string.app_name))
        prompt.setCanceledOnTouchOutside(false)
        prompt.setOnCancelListener { if (dialog === prompt) onClose() }
        val icon = ImageView(ui)
        prompt.setContentView(ui.content(pkg, block, rule, icon,
            { if (dialog === prompt) onClose() },
            { if (dialog === prompt) onEmergency() }))
        window.setLayout(MATCH_PARENT, MATCH_PARENT)
        try {
            prompt.show()
        } catch (_: RuntimeException) {
            // The service may lose its window token during disconnection.
            return false
        }
        dialog = prompt
        // Never delay the blocking window while the package manager loads artwork.
        main.post {
            if (dialog !== prompt) return@post
            icons.execute {
                val image = current.appIconOrNull(pkg) ?: return@execute
                main.post update@{
                    if (dialog !== prompt) return@update
                    icon.clearColorFilter()
                    icon.pad(8)
                    icon.displayIcon(image)
                }
            }
        }
        return true
    }

    fun hide() {
        val previous = dialog ?: return
        dialog = null
        try {
            previous.dismiss()
        } catch (_: IllegalArgumentException) {
            // Android already detached the window.
        }
    }

    private fun Context.clockIcon() = ImageView(this).apply {
        setImageResource(R.drawable.ic_clock)
        setColorFilter(paletteColor(R.color.brand))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun Context.landscape(icon: ImageView) = FrameLayout(this).also { hero ->
        hero.addView(QuietLake(this), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT).apply {
            bottomMargin = dp(15)
        })
        val brand = stack(row = true)
        hero.addView(brand, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER_HORIZONTAL)
            .apply { topMargin = dp(18) })
        brand.put(clockIcon(), width = dp(32), height = dp(32))
        brand.label(getString(R.string.app_name).uppercase(), 13, color = R.color.brand,
            bold = true).letterSpacing = .16f
        hero.addView(icon.apply {
            rounded(R.color.panel, 24)
            setImageResource(R.drawable.ic_controls)
            setColorFilter(paletteColor(R.color.brand))
            pad(18)
            elevation = dp(3).toFloat()
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(dp(78), dp(78), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            .apply { bottomMargin = dp(6) })
    }

    private fun Context.content(pkg: String, block: Block, rule: Rule?, icon: ImageView,
                                onClose: () -> Unit, onEmergency: () -> Unit): View {
        val body = stack()
        body.put(landscape(icon), height = dp(206), weight = .58f)
        val info = body.put(stack()).apply { gravity = Gravity.CENTER_HORIZONTAL }
        info.label(appName(pkg), 30, 12, bold = true).apply {
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            letterSpacing = -.025f
            if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        }
        info.label(blockReason(block, rule), 17, 10, R.color.muted).apply {
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.16f)
            if (Build.VERSION.SDK_INT >= 29) breakStrategy = LineBreaker.BREAK_STRATEGY_BALANCED
        }
        retryLabel(block)?.let { text ->
            val retry = info.put(stack(row = true), top = 18, width = WRAP_CONTENT)
            retry.rounded(R.color.tint, 24)
            retry.pad(14, 7)
            retry.put(clockIcon(), width = dp(32), height = dp(32))
            retry.label(text, 16, color = R.color.brand, bold = true).gravity = Gravity.CENTER
        }
        body.put(View(this), height = dp(18), weight = .42f)
        val actions = body.put(stack())
        actions.actionRow(action(getString(R.string.overlay_close), true, onClose),
            action(getString(R.string.overlay_emergency), tap = onEmergency))
        val note = if (block.reason == BlockReason.FOCUS) R.string.focus_emergency_note else R.string.overlay_note
        actions.label(getString(note), 14, 14, R.color.muted).apply {
            gravity = Gravity.CENTER
            if (Build.VERSION.SDK_INT >= 29) breakStrategy = LineBreaker.BREAK_STRATEGY_BALANCED
        }
        fun margins(w: Int) {
            val side = maxOf(dp(20), (w - dp(440)) / 2)
            info.setPadding(side, 0, side, 0)
            actions.setPadding(side, 0, side, dp(30))
        }
        margins(resources.displayMetrics.widthPixels)
        return ScrollView(this).apply {
            isFillViewport = true
            fitsSystemWindows = true
            addView(body)
            addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
                if (right - left != oldRight - oldLeft) margins(right - left)
            }
        }
    }
}
