package app.olauncher.ui

import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.Typeface
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.telecom.TelecomManager
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import app.olauncher.BuildConfig
import app.olauncher.management.ManagedNavigation
import app.olauncher.R
import app.olauncher.data.PlayStorePackage
import app.olauncher.data.TrialApps
import app.olauncher.data.FocusStore
import app.olauncher.data.TrackingStatus
import app.olauncher.data.DailyUsage
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.Collator

/** Trial UI inside Olauncher. Usage Access reads screen/lock events for phone-away tracking. */
class TrialHomeFragment : BaseFragment() {
    private enum class Page { HOME, TOOLS, ALL_APPS, CONTROLS, INSTALL_RULES, PICK_INSTALL_APP, WIDGETS }
    private var secondaryExpanded = false
    private var page = Page.HOME
    private lateinit var root: SwipePageLayout
    private lateinit var list: LinearLayout
    private var dialog: android.app.Dialog? = null
    private lateinit var counters: NexusCountersWidget
    private val settings by lazy { requireContext().getSharedPreferences("boring_trial", 0) }
    private val schedule by lazy { ScheduledAccess(requireContext(), settings) }
    private var pendingLaunch: kotlinx.coroutines.Job? = null
    private val launcher by lazy { requireContext().getSystemService(LauncherApps::class.java) }
    private val focus by lazy { FocusStore(requireContext().applicationContext) }
    private val reconcileAfterResume = Runnable {
        if (isResumed && focus.monitoringEnabled && dialog?.isShowing != true) {
            if (page == Page.WIDGETS) render() else focusAction { focus.current() }
        }
    }
    private var apps = emptyList<LauncherActivityInfo>()
    private val phonePackage get() = requireContext().getSystemService(TelecomManager::class.java)?.defaultDialerPackage

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        app.olauncher.management.BoringDeviceAdmin.ensureManagedHome(requireContext())
        counters = NexusCountersWidget(this) { if (view != null) navigate(Page.WIDGETS) }
    }

    override fun onStart() {
        super.onStart()
        counters.start()
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        root = SwipePageLayout(requireContext()).apply {
            canSwipe = { right -> page == Page.HOME || (page == Page.WIDGETS && right) }
            changePage = { right ->
                if (!right) navigate(Page.WIDGETS)
                else if (page == Page.WIDGETS) navigate(Page.HOME)
            }
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        return root
    }

    override fun onResume() {
        super.onResume()
        focus.deferUntilEventsSettle()
        reloadApps()
        render()
        scheduleReconciliation()
        ViewCompat.requestApplyInsets(root)
    }

    override fun onStop() {
        pendingLaunch?.cancel()
        root.removeCallbacks(reconcileAfterResume)
        counters.stop()
        dialog?.dismiss()
        dialog = null
        page = Page.HOME
        super.onStop()
    }

    override fun onDestroyView() {
        root.removeCallbacks(reconcileAfterResume)
        counters.clearViews()
        super.onDestroyView()
    }

    fun backToEssentials(): Boolean {
        if (dialog?.isShowing == true) { dialog?.dismiss(); return true }
        if (page == Page.HOME) return false
        page = when (page) {
            Page.PICK_INSTALL_APP -> Page.INSTALL_RULES
            Page.INSTALL_RULES -> Page.CONTROLS
            else -> Page.HOME
        }
        render()
        return true
    }

    fun showEssentials() {
        pendingLaunch?.cancel()
        dialog?.dismiss()
        page = Page.HOME
        if (view != null) {
            focus.deferUntilEventsSettle()
            render()
            scheduleReconciliation()
        }
    }

    private fun scheduleReconciliation() {
        root.removeCallbacks(reconcileAfterResume)
        if (focus.monitoringEnabled && focus.status == TrackingStatus.READY) root.postDelayed(reconcileAfterResume, 1_500)
    }

    private fun reloadApps() {
        val collator = Collator.getInstance()
        apps = launcher.getActivityList(null, Process.myUserHandle())
            .filter { it.applicationInfo.packageName != requireContext().packageName }
            .distinctBy { it.applicationInfo.packageName }
            .sortedWith { a, b -> collator.compare(a.label.toString(), b.label.toString()) }
    }

    private fun render(): ScrollView {
        focusAction { focus.current() }
        root.showHomePhoto(page == Page.HOME)
        root.removeAllViews()
        counters.clearViews()
        val essentialsPage = page == Page.HOME || page == Page.WIDGETS
        val edge = resources.getDimensionPixelSize(R.dimen.essentials_edge_inset)
        val header = when (page) {
            Page.HOME, Page.WIDGETS -> R.string.trial_essentials
            Page.TOOLS -> R.string.trial_tools
            Page.ALL_APPS -> R.string.trial_all_apps
            Page.PICK_INSTALL_APP -> R.string.install_add_app
            Page.INSTALL_RULES -> restrictionsLabel
            Page.CONTROLS -> R.string.trial_controls
        }
        val heading = text(root, getString(header), if (essentialsPage) 29 else 15,
            if (essentialsPage) Color.WHITE else Color.LTGRAY)
        ViewCompat.setAccessibilityHeading(heading, true)
        if (essentialsPage) {
            if (page == Page.HOME) heading.gravity = Gravity.CENTER_HORIZONTAL
            heading.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            heading.layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(edge, edge, edge, 0)
            }
            heading.setPadding(0, 0, 0, dp(16))
        } else heading.setPadding(dp(16), dp(12), dp(16), dp(8))
        val scroll = ScrollView(requireContext()).apply {
            isFillViewport = true
            scrollBarStyle = View.SCROLLBARS_INSIDE_OVERLAY
        }
        list = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            val inset = if (essentialsPage) edge else dp(12)
            setPadding(inset, 0, inset, 0)
        }
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        when (page) {
            Page.WIDGETS -> widgets()
            Page.HOME -> home(scroll)
            Page.TOOLS -> tools()
            Page.ALL_APPS -> allApps()
            Page.PICK_INSTALL_APP -> pickInstallApp()
            Page.INSTALL_RULES -> installRules()
            Page.CONTROLS -> controls()
        }
        return scroll
    }

    private fun home(scroll: ScrollView) {
        val firstPage = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        list.addView(firstPage)
        scroll.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val viewport = bottom - top - scroll.paddingTop - scroll.paddingBottom
            if (firstPage.minimumHeight != viewport) firstPage.minimumHeight = viewport
        }
        firstPage.addView(android.widget.Space(requireContext()), LinearLayout.LayoutParams(1, 0, 1f))
        slots(firstPage, scroll, "essential", 8)
        firstPage.addView(android.widget.Space(requireContext()), LinearLayout.LayoutParams(1, 0, 1f))

        val secondary = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (secondaryExpanded) View.VISIBLE else View.GONE
        }
        list.addView(secondary)
        fun stateLabel() = getString(if (secondaryExpanded) R.string.trial_expanded else R.string.trial_collapsed)
        lateinit var toggle: TextView
        toggle = action(firstPage, getString(R.string.trial_other_apps), 20) {
            secondaryExpanded = !secondaryExpanded
            ViewCompat.setStateDescription(toggle, stateLabel())
            secondary.visibility = if (secondaryExpanded) View.VISIBLE else View.GONE
            if (secondaryExpanded) scroll.post { scroll.smoothScrollBy(0, dp(64)) }
        }
        centerHomeRow(toggle)
        ViewCompat.setStateDescription(toggle, stateLabel())
        centerHomeRow(action(secondary, getString(R.string.trial_app_name), 20) { navigate(Page.CONTROLS) })
        slots(secondary, scroll, "secondary", 4)
    }

    private fun centerHomeRow(row: TextView) {
        row.gravity = Gravity.CENTER
        row.minHeight = dp(48)
        row.setPadding(dp(12), dp(6), dp(12), dp(6))
        row.setShadowLayer(dp(3).toFloat(), 0f, 1f, Color.BLACK)
    }

    private fun slots(parent: LinearLayout, scroll: ScrollView, group: String, count: Int) {
        val keys = List(count) { "slot_${group}_$it" }
        val reorder = HomeReorder(scroll, count) { from, to ->
            val values = keys.map { settings.getString(it, null) }.moved(from, to)
            val edit = settings.edit()
            keys.forEachIndexed { index, key -> edit.putString(key, values[index]) }
            edit.apply()
            val offset = scroll.scrollY
            val updated = render()
            updated.post { updated.scrollTo(0, offset) }
        }
        keys.forEachIndexed { index, key -> slot(parent, key, index, reorder) }
    }

    private fun slot(parent: LinearLayout, key: String, index: Int, reorder: HomeReorder) {
        val pkg = settings.getString(key, null)
        val selected = apps.firstOrNull { it.applicationInfo.packageName == pkg }
        fun choose() {
            val labels = apps.map { it.label.toString() }.toTypedArray()
            dialog = AlertDialog.Builder(requireContext())
                .setTitle(getString(R.string.trial_slot, index + 1))
                .setItems(labels) { _, choice ->
                    settings.edit().putString(key, apps[choice].applicationInfo.packageName).apply()
                    render()
                }
                .setNeutralButton(R.string.trial_clear_slot) { _, _ ->
                    settings.edit().remove(key).apply()
                    render()
                }
                .setNegativeButton(android.R.string.cancel, null).show()
        }
        val label = selected?.label?.toString() ?: "＋"
        action(parent, label, 20) { if (selected == null) choose() else launch(selected) }
            .apply {
                centerHomeRow(this)
                if (selected == null) contentDescription = getString(R.string.trial_slot, index + 1)
                reorder.bind(this, selected != null, ::choose)
            }
    }

    private fun widgets() {
        val nexus = apps.firstOrNull { it.applicationInfo.packageName == TrialApps.NEXUS_NOTE }
        if (nexus != null || counters.hasWidget) {
            sourceHeading(getString(R.string.trial_nexus_source))
            val widget = counters.createView()
            if (widget != null) list.addView(widget, LinearLayout.LayoutParams(-1, dp(216)))
            else if (!counters.hasWidget) action(list, getString(R.string.trial_widget_add), 17) { counters.add() }
            counters.error?.let { text(list, getString(it), 14, Color.LTGRAY) }
        }
        sourceHeading(getString(R.string.trial_app_name))
        val usage = widgetCard()
        text(usage, getString(R.string.trial_today), 15, Color.LTGRAY)
        val totals = LinearLayout(requireContext()).apply {
            gravity = Gravity.CENTER_VERTICAL
            usage.addView(this)
        }
        val unlocks = todayMetric(totals, R.string.trial_unlock_metric)
        totals.addView(View(requireContext()).apply { setBackgroundColor(Color.DKGRAY) },
            LinearLayout.LayoutParams(dp(1), dp(46)))
        val screen = todayMetric(totals, R.string.trial_screen_time)
        val card = widgetCard()
        val goalHeader = LinearLayout(requireContext()).apply {
            gravity = Gravity.CENTER_VERTICAL
            card.addView(this)
        }
        text(goalHeader, getString(R.string.trial_set_goal), 16, Color.LTGRAY).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            ViewCompat.setAccessibilityHeading(this, true)
        }
        val addGoal = android.widget.ImageButton(requireContext()).apply {
            setImageResource(R.drawable.ic_add_time_goal)
            contentDescription = getString(R.string.trial_add_time_goal)
            val style = android.util.TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, style, true)
            setBackgroundResource(style.resourceId)
            setOnClickListener { chooseGoal() }
        }
        goalHeader.addView(addGoal, LinearLayout.LayoutParams(dp(48), dp(48)))
        val values = mutableMapOf<String, GoalViews>()
        for (app in apps) {
            val pkg = app.applicationInfo.packageName
            val target = goalMinutes(pkg)
            if (target <= 0) continue
            if (values.isNotEmpty()) divider(card)
            values[pkg] = goalRow(card, app, target)
        }
        if (focus.status == TrackingStatus.READY) {
            val context = requireContext().applicationContext
            viewLifecycleOwner.lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) {
                    try { DailyUsage.read(context, values.keys) } catch (_: SecurityException) { null }
                }
                if (usage.parent !== list || page != Page.WIDGETS) return@launch
                if (result == null) {
                    text(usage, getString(R.string.trial_tracking_unavailable), 14, Color.LTGRAY)
                } else {
                    unlocks.text = result.unlocks.toString()
                    screen.text = getString(R.string.trial_minutes_value, result.screenMinutes)
                    for ((pkg, row) in values) {
                        val remaining = (row.bar.max - result.minutes.getValue(pkg)).coerceIn(0, row.bar.max)
                        row.label.text = if (remaining == 0) getString(R.string.trial_goal_met)
                            else getString(R.string.trial_goal_to_reach, remaining)
                        row.bar.progress = remaining
                        row.bar.visibility = View.VISIBLE
                    }
                }
            }
        } else action(usage, getString(R.string.trial_tracking_enable), 16) { trackingSetup() }
    }

    private fun sourceHeading(label: String) {
        text(list, label, 23, Color.WHITE).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(16), if (list.childCount == 1) dp(12) else dp(20), dp(16), dp(12))
            ViewCompat.setAccessibilityHeading(this, true)
        }
    }

    private fun widgetCard(): LinearLayout = LinearLayout(requireContext()).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(Color.BLACK)
            setStroke(dp(1), Color.rgb(100, 100, 102))
            cornerRadius = dp(12).toFloat()
        }
        setPadding(dp(16), dp(5), dp(16), dp(5))
        list.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })
    }

    private fun divider(parent: LinearLayout) {
        parent.addView(View(requireContext()).apply { setBackgroundColor(Color.DKGRAY) },
            LinearLayout.LayoutParams(-1, 1))
    }

    private fun todayMetric(parent: LinearLayout, label: Int): TextView {
        val column = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(12))
            parent.addView(this, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val value = text(column, "—", 29, Color.WHITE).apply {
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 0)
        }
        text(column, getString(label), 15, Color.LTGRAY).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(3), 0, 0)
        }
        return value
    }

    private data class GoalViews(val label: TextView, val bar: ProgressBar)

    private fun goalRow(parent: LinearLayout, app: LauncherActivityInfo, target: Int): GoalViews {
        val item = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            isFocusable = true
            setOnClickListener { editGoal(app) }
            setPadding(0, dp(8), 0, dp(14))
            val style = android.util.TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, style, true)
            setBackgroundResource(style.resourceId)
            parent.addView(this)
        }
        val row = LinearLayout(requireContext()).apply {
            gravity = Gravity.CENTER_VERTICAL
            item.addView(this)
        }
        text(row, app.label.toString(), 22, Color.WHITE).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val label = text(row, "—", 14, Color.LTGRAY).apply {
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val bar = ProgressBar(requireContext(), null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = target
            progressTintList = ColorStateList.valueOf(Color.WHITE)
            progressBackgroundTintList = ColorStateList.valueOf(Color.DKGRAY)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = View.INVISIBLE
            item.addView(this, LinearLayout.LayoutParams(-1, dp(10)))
        }
        return GoalViews(label, bar)
    }

    private fun goalMinutes(pkg: String): Int {
        val initial = when (pkg) {
            TrialApps.NEXUS_NOTE -> 180
            TrialApps.WHATSAPP -> 30
            else -> 0
        }
        return settings.getInt("daily_goal_" + pkg, initial)
    }

    private fun chooseGoal() {
        dialog = AlertDialog.Builder(requireContext()).setTitle(R.string.trial_set_goal)
            .setItems(apps.map { it.label }.toTypedArray()) { _, index -> editGoal(apps[index]) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun editGoal(app: LauncherActivityInfo) {
        val pkg = app.applicationInfo.packageName
        val original = goalMinutes(pkg)
        val content = layoutInflater.inflate(R.layout.dialog_time_goal, null)
        content.background = GradientDrawable().apply {
            setColor(Color.rgb(24, 24, 26))
            cornerRadius = dp(20).toFloat()
        }
        content.findViewById<TextView>(R.id.goalAppName).text = app.label
        val minutes = content.findViewById<EditText>(R.id.goalNumber).apply {
            // Preserve the displayed value on upgrade, even for an older four-digit goal.
            setText(original.takeIf { it > 0 }?.toString().orEmpty())
            filters = arrayOf(android.text.InputFilter.LengthFilter(3))
            hint = "0"
        }
        val editor = AlertDialog.Builder(requireContext()).setView(content).create()
        fun finish(value: Int) {
            settings.edit().putInt("daily_goal_" + pkg, value).apply()
            editor.dismiss()
            render()
        }
        content.findViewById<View>(R.id.cancelTimeGoal).setOnClickListener { editor.dismiss() }
        content.findViewById<View>(R.id.removeTimeGoal).apply {
            visibility = if (original > 0) View.VISIBLE else View.GONE
            setOnClickListener { finish(0) }
        }
        val save = content.findViewById<View>(R.id.saveTimeGoal)
        save.setOnClickListener {
            val value = minutes.text.toString().toIntOrNull()
            if (value != null && (value in 1..999 || (value == original && original > 999))) finish(value)
            else {
                minutes.requestFocus()
                minutes.error = getString(R.string.trial_goal_range)
            }
        }
        minutes.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) save.performClick() else false
        }
        dialog = editor
        editor.show()
        editor.window?.setBackgroundDrawableResource(android.R.color.transparent)
    }

    private fun trackingSetup() {
        val builder = AlertDialog.Builder(requireContext()).setTitle(R.string.trial_tracking_setup)
        if (focus.status == TrackingStatus.UNSUPPORTED) {
            dialog = builder.setMessage(R.string.trial_tracking_unsupported).setPositiveButton(android.R.string.ok, null).show()
        } else {
            dialog = builder.setMessage(R.string.trial_tracking_permission_note)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.trial_tracking_open_settings) { _, _ ->
                    open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, android.net.Uri.parse("package:" + requireContext().packageName)))
                }.show()
        }
    }

    private fun focusAction(action: () -> Unit) {
        try { action() }
        catch (_: Exception) { Toast.makeText(requireContext(), R.string.trial_focus_save_failed, Toast.LENGTH_LONG).show() }
    }

    private fun tools() {
        val installed = apps.map { it.applicationInfo.packageName }.toSet()
        val selected = settings.getStringSet("tools", null) ?: TrialApps.initialTools(installed)
        val packages = TrialApps.availableTools(selected, installed, phonePackage)
        val tools = apps.filter { it.applicationInfo.packageName in packages }
        if (tools.isEmpty()) text(list, getString(R.string.trial_no_tools), 17, Color.LTGRAY)
        tools.forEach { app -> action(list, app.label.toString(), 23) { launch(app) } }
        action(list, getString(R.string.trial_choose_tools), 17) { chooseTools() }
        action(list, getString(R.string.trial_all_apps), 17) { gated { navigate(Page.ALL_APPS) } }
    }

    private fun allApps() {
        text(list, getString(R.string.trial_all_apps_note), 15, Color.LTGRAY)
        val search = EditText(requireContext()).apply {
            hint = getString(R.string.trial_search)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            setSingleLine(true)
            minimumHeight = dp(56)
        }
        list.addView(search)
        val results = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        list.addView(results)
        fun update(query: String) {
            results.removeAllViews()
            val matches = apps.filter { it.label.toString().contains(query.trim(), ignoreCase = true) }
            if (matches.isEmpty()) text(results, getString(R.string.trial_no_matches), 17, Color.LTGRAY)
            matches.forEach { app -> action(results, app.label.toString(), 21) { launch(app) } }
        }
        search.doAfterTextChanged { update(it?.toString().orEmpty()) }
        update("")
        // Opening the list does not summon the keyboard or auto-launch a search result.
        list.isFocusableInTouchMode = true
        list.requestFocus()
    }

    private fun chooseTools() {
        val candidates = apps.filter { it.applicationInfo.packageName !in TrialApps.essentials && it.applicationInfo.packageName != phonePackage }
        val installed = apps.map { it.applicationInfo.packageName }.toSet()
        val selected = settings.getStringSet("tools", null) ?: TrialApps.initialTools(installed)
        val checked = candidates.map { it.applicationInfo.packageName in selected }.toBooleanArray()
        dialog = AlertDialog.Builder(requireContext())
            .setTitle(R.string.trial_choose_tools)
            .setMultiChoiceItems(candidates.map { it.label.toString() }.toTypedArray(), checked) { _, index, value -> checked[index] = value }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.trial_save) { _, _ ->
                val choices = candidates.filterIndexed { index, _ -> checked[index] }.map { it.applicationInfo.packageName }.toSet()
                if (settings.edit().putStringSet("tools", choices).commit()) render()
                else Toast.makeText(requireContext(), R.string.trial_save_failed, Toast.LENGTH_LONG).show()
            }.show()
    }

    private val managed get() = requireContext().getSystemService(android.app.admin.DevicePolicyManager::class.java)
        .isDeviceOwnerApp(requireContext().packageName)

    private val localManaged get() = managed && !app.olauncher.management.ApprovalClient(requireContext()).configured
    private val restrictionsLabel get() = if (localManaged) R.string.managed_blocked_apps else R.string.app_install_restrictions
    private fun listedPackages(): Set<String> = if (localManaged)
        app.olauncher.management.ManagedLease(requireContext()).tracked().toSet()
    else settings.getStringSet(INSTALL_DRAFTS, emptySet()).orEmpty()

    private fun controls() {
        action(list, getString(restrictionsLabel), 21) { navigate(Page.INSTALL_RULES) }
        if (localManaged && android.os.Build.VERSION.SDK_INT >= 28) {
            val navigation = ManagedNavigation(requireContext())
            if (navigation.available) {
                action(list, getString(R.string.clear_all_apps), 21) {
                    val targets = apps.map { it.applicationInfo.packageName }.toSet() - setOfNotNull(phonePackage)
                    if (navigation.closeAppTasks(targets)) navigate(Page.HOME)
                    else Toast.makeText(requireContext(), R.string.clear_apps_failed, Toast.LENGTH_LONG).show()
                }
            }
        }
        action(list, "Scheduled access", 21) { schedule.configure { dialog = it; it.show() } }
        action(list, getString(R.string.trial_tools), 21) { navigate(Page.TOOLS) }
        if (managed && !localManaged) action(list, getString(R.string.managed_app_requests), 21) {
            open(Intent(requireContext(), app.olauncher.management.RequestsActivity::class.java))
        }
        text(list, getString(if (managed) R.string.managed_home_status else R.string.trial_status), 17, Color.LTGRAY)
        val monitoring = focus.monitoringEnabled
        action(list, getString(if (monitoring) R.string.trial_pause_away else R.string.trial_resume_away), 21) {
            focusAction {
                focus.setMonitoring(!monitoring)
                render()
                if (!monitoring && focus.status != TrackingStatus.READY) trackingSetup()
            }
        }
        if (focus.status != TrackingStatus.READY)
            action(list, getString(R.string.trial_tracking_enable), 21) { trackingSetup() }
        if (counters.hasWidget) action(list, getString(R.string.trial_widget_remove), 21) {
            dialog = AlertDialog.Builder(requireContext()).setTitle(R.string.trial_widget_remove)
                .setMessage(R.string.trial_widget_remove_note)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.trial_widget_remove_confirm) { _, _ -> counters.remove() }.show()
        } else action(list, getString(R.string.trial_widget_add), 21) { counters.add() }
        counters.error?.let { text(list, getString(it), 14, Color.LTGRAY) }
        action(list, getString(R.string.trial_switch_home), 21) { open(Intent(Settings.ACTION_HOME_SETTINGS)) }
        action(list, getString(R.string.trial_quiet_settings), 21) { quietSettings() }
        action(list, getString(R.string.trial_about), 21) {
            val about = AlertDialog.Builder(requireContext()).setTitle(R.string.trial_app_name)
                .setMessage(getString(R.string.trial_about_text, BuildConfig.VERSION_NAME))
                .setNeutralButton(R.string.trial_source) { _, _ ->
                    open(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(getString(R.string.trial_source_url))))
                }
                .setPositiveButton(android.R.string.ok, null)
            if (managed) {
                about.setNegativeButton(R.string.manager_recovery) { _, _ ->
                    dialog = app.olauncher.management.ManagerRecovery(requireContext()).prompt()
                }
            }
            dialog = about.show()
        }
    }

    private fun installRules() {
        if (managed && !localManaged) {
            val client = app.olauncher.management.ApprovalClient(requireContext())
            val portal = client.managerRulesPage
            text(list, getString(if (portal == null) R.string.install_enrollment_needed else R.string.install_manager_note), 17, Color.LTGRAY)
            if (portal != null) action(list, getString(R.string.install_manager_rules), 21) {
                open(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(portal)))
            }
            return
        }
        text(list, getString(if (localManaged) R.string.local_policy_note else R.string.install_trial_note), 17, Color.LTGRAY)
        action(list, getString(R.string.install_add_app), 21) { navigate(Page.PICK_INSTALL_APP) }
        val saved = listedPackages()
        val names = installAppNames()
        saved.sortedBy { names[it] ?: it }.forEach { pkg ->
            val name = names[pkg] ?: pkg
            action(list, name, 18) {
                dialog = AlertDialog.Builder(requireContext()).setTitle(name)
                    .setMessage(R.string.install_remove_prompt)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.install_remove) { _, _ -> changeRule(pkg, false) }.show()
            }
        }
    }

    private fun changeRule(pkg: String, block: Boolean) {
        if (localManaged) {
            val title = getString(if (block) R.string.block_named_app else R.string.allow_named_app, installAppNames()[pkg] ?: pkg)
            dialog = app.olauncher.management.ManagerRecovery(requireContext()).authorizeChange(title) {
                if (!localManaged) return@authorizeChange
                val rules = app.olauncher.management.ManagedLease(requireContext())
                val ok = try { if (block) rules.blockUse(pkg) else rules.releaseRule(pkg) }
                    catch (_: SecurityException) { false }
                ManagedNavigation.refreshAfterChange(requireContext())
                navigate(Page.INSTALL_RULES)
                if (!ok) Toast.makeText(requireContext(), R.string.local_policy_failed, Toast.LENGTH_LONG).show()
            }
            return
        }
        if (managed) return
        val packages = if (block) listedPackages() + pkg else listedPackages() - pkg
        if (settings.edit().putStringSet(INSTALL_DRAFTS, packages).commit()) navigate(Page.INSTALL_RULES)
        else Toast.makeText(requireContext(), R.string.trial_save_failed, Toast.LENGTH_LONG).show()
    }

    private fun installAppNames() = PlayStorePackage.suggestions +
        apps.filter { it.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM == 0 }
            .associate { it.applicationInfo.packageName to it.label.toString() }

    private fun protectedInstallApp(pkg: String) = pkg in TrialApps.essentials ||
        pkg == requireContext().packageName || pkg == phonePackage || pkg == "com.android.vending"

    private fun pickInstallApp() {
        val names = installAppNames()
        val saved = listedPackages()
        val choices = names.entries.filter { !protectedInstallApp(it.key) && it.key !in saved }
            .sortedWith(compareBy({ it.key !in PlayStorePackage.suggestions }, { it.value.lowercase() }, { it.key }))
        val duplicateNames = choices.groupingBy { it.value }.eachCount()
        val search = EditText(requireContext()).apply {
            hint = getString(R.string.install_search_apps)
            setSingleLine(true)
        }
        list.isFocusableInTouchMode = true
        list.addView(search)
        val results = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        list.addView(results)
        action(list, getString(R.string.install_enter_link), 17) { addInstallDraft() }
        fun filter(query: String) {
            results.removeAllViews()
            val matches = choices.filter { it.value.contains(query.trim(), ignoreCase = true) }
            if (matches.isEmpty()) text(results, getString(R.string.trial_no_matches), 17, Color.LTGRAY)
            for ((pkg, name) in matches) {
                val label = if (duplicateNames[name] == 1) name else "$name ($pkg)"
                action(results, label, 20) {
                    requireContext().getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                        .hideSoftInputFromWindow(search.windowToken, 0)
                    changeRule(pkg, true)
                }
            }
        }
        search.doAfterTextChanged { filter(it.toString()) }
        filter("")
        list.requestFocus()
    }

    private fun addInstallDraft() {
        val input = EditText(requireContext()).apply {
            hint = getString(R.string.install_package_hint)
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        val editor = AlertDialog.Builder(requireContext()).setTitle(R.string.install_add_app)
            .setMessage(R.string.install_package_help).setView(input)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.trial_save, null).show()
        dialog = editor
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val pkg = PlayStorePackage.parse(input.text.toString())
            val saved = listedPackages()
            when {
                pkg == null -> input.error = getString(R.string.install_invalid)
                protectedInstallApp(pkg) -> input.error = getString(R.string.install_essential)
                pkg in saved -> input.error = getString(R.string.install_duplicate)
                else -> {
                    editor.dismiss()
                    changeRule(pkg, true)
                }
            }
        }
    }

    private companion object { const val INSTALL_DRAFTS = "install_rule_drafts" }

    private fun quietSettings() {
        dialog = AlertDialog.Builder(requireContext()).setTitle(R.string.trial_quiet_settings)
            .setMessage(R.string.trial_quiet_note)
            .setPositiveButton("WhatsApp") { _, _ -> appNotifications(TrialApps.WHATSAPP) }
            .setNeutralButton("NexusNote") { _, _ -> appNotifications(TrialApps.NEXUS_NOTE) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun appNotifications(pkg: String) {
        if (apps.none { it.applicationInfo.packageName == pkg }) {
            Toast.makeText(requireContext(), R.string.trial_not_installed, Toast.LENGTH_LONG).show()
            return
        }
        open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg))
    }

    private fun missingApp(pkg: String, name: String) {
        dialog = AlertDialog.Builder(requireContext()).setTitle(getString(R.string.trial_install_app, name))
            .setMessage(R.string.trial_install_note)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.trial_open_store) { _, _ ->
                open(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=$pkg")).setPackage("com.android.vending"))
            }.show()
    }

    private fun launch(app: LauncherActivityInfo) {
        val pkg = app.applicationInfo.packageName
        if (pkg in TrialApps.essentials || pkg == phonePackage) openApp(app)
        else gated { openApp(app) }
    }

    private fun gated(proceed: () -> Unit) {
        pendingLaunch?.cancel()
        pendingLaunch = viewLifecycleOwner.lifecycleScope.launch {
            val rule = withContext(Dispatchers.IO) { schedule.current() }
            if (!isResumed) return@launch
            if (rule == app.olauncher.data.Friction.NONE) { proceed(); return@launch }
            fun countdownText(seconds: Int) =
                resources.getQuantityString(R.plurals.decision_seconds, seconds, seconds)
            val prompt = AlertDialog.Builder(requireContext())
                .setTitle("What did you come for?")
                .setMessage(countdownText(rule.waitSeconds))
                .setPositiveButton("Choose purpose") { _, _ ->
                    dialog = AlertDialog.Builder(requireContext()).setTitle("Choose purpose")
                        .setItems(arrayOf("Look something up", "Finish a task", "Something else")) { _, _ ->
                            if (rule == app.olauncher.data.Friction.EVENING) {
                                dialog = AlertDialog.Builder(requireContext()).setTitle("Continue this evening?")
                                    .setNegativeButton(android.R.string.cancel, null)
                                    .setPositiveButton("Continue") { _, _ -> proceed() }.show()
                            } else proceed()
                        }.setNegativeButton(android.R.string.cancel, null).show()
                }.setNegativeButton(android.R.string.cancel, null).show()
            dialog = prompt
            val confirm = prompt.getButton(AlertDialog.BUTTON_POSITIVE)
            confirm.isEnabled = false
            val countdown = coroutineContext[kotlinx.coroutines.Job]
            prompt.setOnDismissListener { countdown?.cancel() }
            val deadline = SystemClock.elapsedRealtime() + rule.waitSeconds * 1000L
            while (prompt.isShowing) {
                val remaining = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                val seconds = ((remaining + 999L) / 1000L).toInt()
                prompt.setMessage(countdownText(seconds))
                if (seconds == 0) {
                    confirm.isEnabled = true
                    break
                }
                // Align to the next second even if the UI thread missed a tick.
                kotlinx.coroutines.delay(remaining - (seconds - 1) * 1000L)
            }
        }
    }

    private fun openApp(app: LauncherActivityInfo) {
        try { launcher.startMainActivity(app.componentName, Process.myUserHandle(), null, null) }
        catch (_: Exception) { Toast.makeText(requireContext(), R.string.trial_open_failed, Toast.LENGTH_LONG).show() }
    }

    private fun open(intent: Intent) {
        try { startActivity(intent) }
        catch (_: Exception) { Toast.makeText(requireContext(), R.string.trial_open_failed, Toast.LENGTH_LONG).show() }
    }

    private fun navigate(next: Page) { page = next; render() }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun text(parent: LinearLayout, label: String, size: Int, color: Int): TextView = TextView(requireContext()).apply {
        text = label
        textSize = size.toFloat()
        setTextColor(color)
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        setPadding(0, dp(8), 0, dp(8))
        parent.addView(this, LinearLayout.LayoutParams(-1, -2))
    }

    private fun action(parent: LinearLayout, label: String, size: Int = 29, click: () -> Unit): TextView {
        return text(parent, label, size, Color.WHITE).apply {
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(64)
            setPadding(dp(8), dp(12), dp(8), dp(12))
            isClickable = true
            isFocusable = true
            val typed = android.util.TypedValue()
            requireContext().theme.resolveAttribute(android.R.attr.selectableItemBackground, typed, true)
            setBackgroundResource(typed.resourceId)
            setOnClickListener { click() }
        }
    }
}
