package it.timeapp

import android.app.AlertDialog
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AbsListView
import android.widget.AbsListView.OnScrollListener
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import java.util.UUID

// A null index selects an individual app, -1 creates a new group.
fun MainActivity.picker(groupIndex: Int? = null) {
    val group = groupIndex?.let { config.groups.getOrNull(it) }
    val selected = group?.apps?.toMutableSet() ?: linkedSetOf()
    val host = page(scroll = false)
    val screen = if (groupIndex == null) host else host.put(object : LinearLayout(this) {
        init { orientation = VERTICAL }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            // Collapse fixed controls before measuring the form so even Android 6 keeps the
            // focused field visible when the keyboard opens on a 320×480 dp screen.
            val height = MeasureSpec.getSize(heightMeasureSpec) + host.paddingTop + host.paddingBottom
            val typing = if (Build.VERSION.SDK_INT >= 30)
                rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
            else height < dp(resources.configuration.screenHeightDp - 80)
            val fixed = if (typing && height < dp(380)) View.GONE else View.VISIBLE
            for (i in 0 until childCount) {
                val child = getChildAt(i)
                if ((child.layoutParams as LinearLayout.LayoutParams).weight == 0f) child.visibility = fixed
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }, height = ViewGroup.LayoutParams.MATCH_PARENT)
    val body = if (groupIndex == null) screen else stack()
    fun selectedCount() = resources.getQuantityString(R.plurals.selected_count, selected.size, selected.size)
    var counter: TextView? = null
    lateinit var name: EditText
    lateinit var tabs: RadioGroup
    val limits = if (groupIndex != null) stack() else null
    if (groupIndex == null) {
        pageHeader(body, getString(R.string.picker_choose))
    } else {
        pageHeader(screen, getString(if (group == null) R.string.picker_new_group else R.string.picker_edit_group))
        val editor = ScrollView(this).apply {
            addView(limits)
            visibility = View.GONE
        }
        tabs = screen.put(choices(listOf(R.string.group_apps, R.string.group_limits), 0, R.color.panel) { tab ->
            getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(screen.windowToken, 0)
            body.visibility = if (tab == 0) View.VISIBLE else View.GONE
            editor.visibility = if (tab == 1) View.VISIBLE else View.GONE
        }, top = 10)
        // Keep both drafts alive when moving between members and limits.
        screen.put(body, height = 0, weight = 1f)
        screen.put(editor, height = 0, weight = 1f)
        val form = stack()
        body.put(object : ScrollView(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val space = MeasureSpec.getSize(heightMeasureSpec)
                val limit = (space - dp(140)).coerceAtLeast(dp(56))
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
            }
        }.apply { addView(form) })
        val card = form.panel()
        counter = card.sectionTitle(R.drawable.ic_group, selectedCount()).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        name = card.field(getString(R.string.picker_group), group?.name.orEmpty(),
            getString(R.string.picker_example), numeric = false)
        if (group == null || !group.rule.enabled) {
            card.label(getString(R.string.group_focus_hint), 14, 8, R.color.muted)
        }
    }
    val searchBar = body.put(stack(row = true), 12).apply { rounded(R.color.panel, 16) }
    val search = searchBar.put(EditText(this).apply {
        hint = getString(R.string.picker_search)
        background = null
        setTextColor(paletteColor(R.color.ink))
        setHintTextColor(paletteColor(R.color.muted))
        val icon = getDrawable(R.drawable.ic_picker_search)?.mutate()
        icon?.setTint(paletteColor(R.color.brand))
        setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
        compoundDrawablePadding = dp(10)
        pad(14, 8)
        setSingleLine()
        imeOptions = EditorInfo.IME_ACTION_DONE
        minHeight = dp(52)
        textSize = 16f
    }, width = 0, weight = 1f)
    val clear = searchBar.put(ImageButton(this).apply {
        setImageResource(R.drawable.ic_picker_clear)
        setColorFilter(paletteColor(R.color.muted))
        contentDescription = getString(R.string.picker_clear_search)
        rounded(R.color.panel, 24, true)
        pad(0)
        visibility = View.GONE
        setOnClickListener { search.text.clear() }
    }, width = dp(48), height = dp(48))
    val empty = body.label(getString(R.string.picker_loading), 15, 12, R.color.muted).apply {
        rounded(R.color.panel)
        pad(16, 20)
        gravity = Gravity.CENTER
        (layoutParams as LinearLayout.LayoutParams).apply { height = 0; weight = 1f }
    }
    val list = body.put(ListView(this).apply {
        divider = null
        dividerHeight = dp(8)
        emptyView = empty
    }, 12, height = 0, weight = 1f)
    var apps = emptyList<InstalledApp>()
    var shown = apps
    var scrollState = OnScrollListener.SCROLL_STATE_IDLE
    fun View.appIcon() = (this as ViewGroup).getChildAt(0) as ImageView
    val adapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int) = shown[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            val row = recycled as? LinearLayout ?: stack(row = true).apply {
                pad(14, 12)
                put(ImageView(context), width = dp(40), height = dp(40))
                put(stack(), width = 0, weight = 1f, left = 12).apply {
                    label("", 16, bold = true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
                    label("", 13, 2, R.color.muted).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
                }
                if (groupIndex == null) chevron()
                else put(ImageView(context).apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL }
                    setImageResource(R.drawable.ic_swatch_check)
                    setColorFilter(paletteColor(R.color.on_brand))
                }, width = dp(24), height = dp(24), left = 10)
            }
            val app = getItem(position)
            val checked = app.pkg in selected
            if (row.background == null || row.isActivated != checked) {
                row.isActivated = checked
                row.rounded(if (checked) R.color.tint else R.color.panel, 18, true)
                if (groupIndex != null) {
                    val mark = row.getChildAt(2) as ImageView
                    mark.imageAlpha = if (checked) 255 else 0
                    (mark.background as GradientDrawable).apply {
                        setColor(paletteColor(if (checked) R.color.brand else R.color.panel))
                        setStroke(dp(1), paletteColor(if (checked) R.color.brand else R.color.muted))
                    }
                }
            }
            showIcon(row.appIcon(), app.pkg, cacheOnly = scrollState != OnScrollListener.SCROLL_STATE_IDLE)
            val labels = row.getChildAt(1) as LinearLayout
            (labels.getChildAt(0) as TextView).text = app.name
            (labels.getChildAt(1) as TextView).text = app.pkg
            if (groupIndex != null) {
                row.contentDescription = getString(if (checked) R.string.picker_selected else R.string.picker_unselected, app.name)
            }
            return row
        }
    }
    fun filter() {
        val s = search.text.toString().trim()
        shown = if (s.isEmpty()) apps else apps.filter {
            it.name.contains(s, true) || it.pkg.contains(s, true)
        }
        adapter.notifyDataSetChanged()
    }
    list.adapter = adapter
    list.setRecyclerListener { releaseIcon(it.appIcon()) }
    list.setOnScrollListener(object : OnScrollListener, Runnable {
        private var firstRow = -1
        private var rowCount = 0

        override fun run() {
            if (!list.isAttachedToWindow) return
            for (i in 0 until list.childCount) {
                val app = shown.getOrNull(list.firstVisiblePosition + i) ?: continue
                showIcon(list.getChildAt(i).appIcon(), app.pkg)
            }
        }

        override fun onScroll(view: AbsListView, first: Int, visible: Int, total: Int) {
            if (scrollState != OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) return
            if (firstRow == first && rowCount == visible) return
            firstRow = first
            rowCount = visible
            // A second swipe can interrupt a fling. Only load rows that linger under the finger.
            view.removeCallbacks(this)
            view.postDelayed(this, 90)
        }

        override fun onScrollStateChanged(view: AbsListView, state: Int) {
            view.removeCallbacks(this)
            scrollState = state
            firstRow = -1
            when (state) {
                OnScrollListener.SCROLL_STATE_IDLE -> run()
                OnScrollListener.SCROLL_STATE_TOUCH_SCROLL ->
                    onScroll(view, view.firstVisiblePosition, view.childCount, view.count)
            }
        }
    })
    list.setOnItemClickListener { _, _, position, _ ->
        val pkg = shown[position].pkg
        if (groupIndex == null) {
            editRule(pkg)
        } else {
            if (!selected.add(pkg)) selected.remove(pkg)
            counter?.text = selectedCount()
            adapter.notifyDataSetChanged()
        }
    }
    search.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) {
            clear.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
            filter()
        }
    })
    loadApps(body) { installed ->
        val missing = selected.toMutableSet()
        if (missing.isNotEmpty()) installed.forEach { missing.remove(it.pkg) }
        apps = if (missing.isEmpty()) installed else
            missing.map { InstalledApp(it, getString(R.string.picker_unavailable)) } + installed
        empty.setText(R.string.empty_search)
        filter()
    }
    if (groupIndex == null || limits == null) return
    val readRule = ruleFields(limits, group?.rule ?: Rule())
    fun draft(): Group? {
        val title = name.text.toString().trim()
        val duplicate = config.groups.indices.any { it != groupIndex && config.groups[it].name.equals(title, true) }
        if (title.isBlank() || duplicate || selected.isEmpty()) {
            tabs.check(tabs.getChildAt(0).id)
            if (title.isBlank() || duplicate) {
                name.requestFocus()
                name.error = getString(if (duplicate) R.string.picker_name_used else R.string.picker_name_required)
            } else notice(getString(R.string.picker_min_apps))
            return null
        }
        val rule = readRule()
        if (rule == null) {
            tabs.check(tabs.getChildAt(1).id)
            return null
        }
        if (group != null) return group.copy(name = title, rule = rule, apps = selected.toSet())
        val id = if (config.groups.any { it.id == title }) UUID.randomUUID().toString() else title
        return Group(title, rule, selected.toSet(), id)
    }
    limits.put(action(getString(R.string.group_try)) {
        val next = draft() ?: return@action
        previewRule(Config(groups = listOf(next)))
    }, 16)
    val remove = group?.let {
        removeButton(getString(R.string.picker_remove_group, group.name)) {
            save(config.copy(groups = config.groups.filterIndexed { i, _ -> i != groupIndex }))
        }
    }
    val saveButton = action(getString(R.string.rule_save), true) {
        val next = draft() ?: return@action
        val groups = config.groups.toMutableList()
        if (groupIndex < 0) groups.add(next) else groups[groupIndex] = next
        val updated = config.copy(groups = groups)
        confirmRule(next.name, next.rule) {
            val kept = updated.trackedApps()
            if (group != null && group.apps.any { it !in kept }) {
                AlertDialog.Builder(this).setTitle(R.string.rule_save)
                    .setMessage(R.string.stats_remove_history)
                    .setNegativeButton(R.string.action_cancel, null)
                    .setPositiveButton(R.string.rule_save) { _, _ -> save(updated) }.showPanel()
            } else save(updated)
        }
    }
    screen.actionRow(saveButton, remove)
}
