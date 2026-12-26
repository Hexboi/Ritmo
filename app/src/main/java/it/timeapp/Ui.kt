package it.timeapp

import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.roundToInt

fun Context.dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

fun View.pad(x: Int, y: Int = x) = setPadding(context.dp(x), context.dp(y), context.dp(x), context.dp(y))

fun View.rounded(color: Int, radius: Int = 20, touch: Boolean = false) {
    val shape = GradientDrawable().apply {
        cornerRadius = context.dp(radius).toFloat()
        setColor(context.paletteColor(color))
    }
    background = if (touch) RippleDrawable(ColorStateList.valueOf(0x22888888), shape, null) else shape
}

fun Context.stack(row: Boolean = false) = LinearLayout(this).apply {
    orientation = if (row) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
    if (row) gravity = Gravity.CENTER_VERTICAL
}

fun <T: View> LinearLayout.put(child: T, top: Int = 0, width: Int = MATCH_PARENT,
                             height: Int = WRAP_CONTENT, weight: Float = 0f, left: Int = 0): T {
    addView(child, LinearLayout.LayoutParams(width, height, weight).apply {
        topMargin = context.dp(top)
        marginStart = context.dp(left)
    })
    return child
}

fun LinearLayout.panel(color: Int = R.color.panel, top: Int = 12, click: (() -> Unit)? = null) =
    put(context.stack().apply {
        rounded(color, touch = click != null)
        pad(16)
        if (click != null) {
            isFocusable = true
            setOnClickListener { click() }
        }
    }, top)

fun LinearLayout.label(value: String, size: Int = 15, top: Int = 0, color: Int = R.color.ink,
                       bold: Boolean = false) = put(TextView(context).apply {
    text = value
    textSize = size.toFloat()
    setTextColor(context.paletteColor(color))
    if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
    setLineSpacing(0f, 1.08f)
}, top, width = if (orientation == LinearLayout.HORIZONTAL) WRAP_CONTENT else MATCH_PARENT)

fun Context.action(title: String, primary: Boolean = false, tap: () -> Unit) =
    Button(this).apply {
        text = title
        textSize = 15f
        isAllCaps = false
        isSingleLine = false
        minWidth = 0
        minimumWidth = 0
        minimumHeight = dp(48)
        stateListAnimator = null
        backgroundTintList = null
        rounded(if (primary) R.color.brand else R.color.tint, 24, true)
        setTextColor(paletteColor(if (primary) R.color.on_brand else R.color.brand))
        pad(12, 9)
        setOnClickListener { tap() }
    }

internal fun ImageView.displayIcon(icon: Drawable?) {
    // Adaptive icons allocate a bitmap at their drawing bounds. Let the square
    // view set those bounds instead of scaling a potentially huge bitmap.
    if (icon != null) {
        val fit = if (Build.VERSION.SDK_INT >= 26 && icon is AdaptiveIconDrawable) ImageView.ScaleType.FIT_XY else ImageView.ScaleType.FIT_CENTER
        if (scaleType != fit) {
            setImageDrawable(null)
            scaleType = fit
        }
    }
    setImageDrawable(icon)
}

internal fun Button.expandIcon(gap: Int) {
    val icon = context.getDrawable(R.drawable.ic_expand)?.mutate()
    icon?.setTint(currentTextColor)
    setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, icon, null)
    compoundDrawablePadding = context.dp(gap)
}

internal fun Button.startIcon(icon: Int, centered: Boolean = false) {
    val image = requireNotNull(context.getDrawable(icon)).mutate()
    image.setTint(currentTextColor)
    setCompoundDrawablesRelativeWithIntrinsicBounds(image, null, null, null)
    compoundDrawablePadding = context.dp(6)
    if (centered) addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        // TextView centres its text but anchors a compound drawable to the padding.
        val inset = if (lineCount == 1) layout.getLineLeft(0).roundToInt().coerceAtLeast(0) else 0
        image.setBounds(inset, 0, inset + image.intrinsicWidth, image.intrinsicHeight)
    }
}

internal fun LinearLayout.arrow(back: Boolean, id: Int, available: Boolean = true,
                                tap: () -> Unit): ImageButton {
    val size = context.dp(48)
    return put(ImageButton(context).apply {
        setImageResource(R.drawable.ic_chevron)
        setColorFilter(context.paletteColor(R.color.brand))
        scaleType = ImageView.ScaleType.CENTER
        scaleX = if (back) -1f else 1f
        backgroundTintList = null
        rounded(R.color.panel, 24, true)
        pad(0)
        contentDescription = context.getString(id)
        isEnabled = available
        alpha = if (available) 1f else .4f
        setOnClickListener { tap() }
    }, width = size, height = size)
}

internal fun MainActivity.pageHeader(body: LinearLayout, title: String): LinearLayout {
    val row = body.put(stack(row = true))
    row.arrow(true, R.string.stats_back) { navigateBack() }
    row.put(stack(), width = 0, weight = 1f, left = 10)
        .label(title, 23, bold = true).apply {
            if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        }
    return row
}

internal fun LinearLayout.chevron(color: Int = R.color.brand) = put(ImageView(context).apply {
    setImageResource(R.drawable.ic_chevron)
    setColorFilter(context.paletteColor(color))
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
}, width = context.dp(18), height = context.dp(18), left = 4)

internal fun LinearLayout.badge(icon: Int, size: Int = 40) = put(ImageView(context).apply {
    setImageResource(icon)
    setColorFilter(context.paletteColor(R.color.brand))
    rounded(R.color.tint, size / 3)
    pad(size / 5)
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
}, width = context.dp(size), height = context.dp(size))

internal fun LinearLayout.sectionTitle(icon: Int, title: String): TextView {
    val row = put(context.stack(row = true))
    row.badge(icon, 36)
    return row.put(context.stack(), width = 0, weight = 1f, left = 10)
        .label(title, 18, bold = true).apply {
            if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        }
}

internal fun MainActivity.panelDialog(body: LinearLayout, title: String, titleSize: Int = 21): AlertDialog {
    body.pad(20)
    body.label(title, titleSize, bold = true).apply {
        if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
    }
    val scroll = ScrollView(this).apply {
        rounded(R.color.panel, 24)
        clipToOutline = true
        addView(body)
    }
    return AlertDialog.Builder(this).setView(scroll).create().apply {
        window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    }
}

internal fun AlertDialog.Builder.showPanel(destructive: Boolean = false): AlertDialog = create().apply {
    val surface = GradientDrawable().apply {
        setColor(context.paletteColor(R.color.panel))
        cornerRadius = context.dp(24).toFloat()
    }
    window?.setBackgroundDrawable(InsetDrawable(surface, context.dp(12)))
    show()
    for (id in listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL)) {
        getButton(id)?.apply {
            isAllCaps = false
            minimumHeight = context.dp(48)
            val warning = destructive && id == AlertDialog.BUTTON_POSITIVE
            setTextColor(context.paletteColor(if (warning) R.color.warning else R.color.brand))
        }
    }
}

internal fun LinearLayout.shareBar(fraction: Double, full: Boolean = false) {
    val height = context.dp(5)
    val rail = put(context.stack(row = true), top = 8, height = height)
    rail.rounded(if (full) R.color.peach else R.color.tint)
    rail.weightSum = 1f
    rail.put(View(context), width = 0, height = height, weight = fraction.coerceIn(0.0, 1.0).toFloat())
        .rounded(if (full) R.color.warning else R.color.brand)
}

fun LinearLayout.actionRow(first: Button, second: Button?) {
    val row = put(context.stack(row = true), 10)
    row.isBaselineAligned = false
    first.pad(6, 9)
    row.put(first, width = 0, height = MATCH_PARENT, weight = 1f)
    if (second != null) {
        second.pad(6, 9)
        row.put(second, width = 0, height = MATCH_PARENT, weight = 1f, left = 8)
    }
}

fun LinearLayout.field(title: String, initial: String, example: String,
                       numeric: Boolean = true, top: Int = 8, inline: Boolean = false): EditText {
    val compact = inline && resources.configuration.fontScale <= 1.25f
    val row = if (compact) put(context.stack(row = true), top) else this
    val caption = if (compact) row.put(context.stack(), width = 0, weight = 1f)
        .label(title, 15) else label(title, 14, top, R.color.muted, true)
    return row.put(EditText(context).apply {
        id = View.generateViewId()
        caption.labelFor = id
        inputType = if (numeric) InputType.TYPE_CLASS_NUMBER else
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        hint = example
        filters = arrayOf(InputFilter.LengthFilter(if (numeric) 7 else 40))
        setText(initial)
        textSize = 17f
        setTextColor(context.paletteColor(R.color.ink))
        setHintTextColor(context.paletteColor(R.color.muted))
        setSingleLine()
        minimumHeight = context.dp(48)
        if (compact) gravity = Gravity.CENTER
        fun surface(focused: Boolean) = GradientDrawable().apply {
            setColor(context.paletteColor(R.color.page))
            cornerRadius = context.dp(14).toFloat()
            if (focused) setStroke(context.dp(2), context.paletteColor(R.color.brand))
        }
        backgroundTintList = null
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), surface(true))
            addState(intArrayOf(), surface(false))
        }
        pad(if (compact) 6 else 12, 8)
    }, top = if (compact) 0 else 5, width = if (compact) context.dp(108) else MATCH_PARENT,
        left = if (compact) 10 else 0)
}

fun Context.choices(labels: List<Int>, selected: Int, surface: Int, onChoice: (Int) -> Unit): RadioGroup {
    val group = RadioGroup(this).apply {
        orientation = RadioGroup.HORIZONTAL
        rounded(surface, 17)
        pad(3)
        isBaselineAligned = false
    }
    labels.forEachIndexed { index, label ->
        val option = RadioButton(this).apply {
            id = View.generateViewId()
            buttonDrawable = null
            backgroundTintList = null
            gravity = Gravity.CENTER
            minWidth = 0
            minHeight = dp(48)
            pad(2, 8)
            textSize = 14f
            setText(label)
            fun paint(checked: Boolean) {
                rounded(if (checked) R.color.brand else surface, 14, true)
                setTextColor(paletteColor(if (checked) R.color.on_brand else R.color.ink))
                setTypeface(Typeface.DEFAULT, if (checked) Typeface.BOLD else Typeface.NORMAL)
            }
            isChecked = index == selected
            paint(isChecked)
            setOnCheckedChangeListener { _, checked -> paint(checked) }
        }
        group.addView(option, RadioGroup.LayoutParams(0, MATCH_PARENT, 1f))
    }
    group.setOnCheckedChangeListener { _, id ->
        val index = group.indexOfChild(group.findViewById(id))
        if (index >= 0) onChoice(index)
    }
    return group
}

fun Context.durationLabel(ms: Long): String {
    val minutes = ms / 60_000
    return when {
        ms in 1 until 60_000L -> getString(R.string.duration_short)
        minutes < 60 -> getString(R.string.duration_minutes, minutes)
        minutes % 60 == 0L -> getString(R.string.duration_hours, minutes / 60)
        else -> getString(R.string.duration_both, minutes / 60, minutes % 60)
    }
}
