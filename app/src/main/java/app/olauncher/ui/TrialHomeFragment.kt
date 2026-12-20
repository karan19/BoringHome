package app.olauncher.ui

import android.content.Intent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.net.wifi.WifiManager
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Context
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.media.AudioManager
import androidx.core.content.ContextCompat
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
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
import android.widget.ImageView
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.doOnNextLayout
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import app.olauncher.BuildConfig
import app.olauncher.management.ManagedNavigation
import app.olauncher.management.RealityMonitor
import app.olauncher.management.AdaptivePause
import app.olauncher.management.MonkMode
import app.olauncher.management.ManagerRecovery
import app.olauncher.management.SharedViewLimit
import app.olauncher.management.MusicCounterService
import app.olauncher.data.MusicQuota
import app.olauncher.data.SharedQuota
import app.olauncher.R
import app.olauncher.data.PlayStorePackage
import app.olauncher.data.HomeFolder
import app.olauncher.data.HomeWebsite
import app.olauncher.data.TrialApps
import app.olauncher.data.FocusSession
import app.olauncher.data.FocusStore
import app.olauncher.data.TrackingStatus
import app.olauncher.data.scoreExemptions
import app.olauncher.data.UsageHistory
import app.olauncher.data.ReviewStore
import app.olauncher.data.ReflectionStore
import app.olauncher.data.ScreenTimeGoal
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.Collator

/** Trial UI inside Olauncher. Usage Access reads screen/lock events for phone-away tracking. */
class TrialHomeFragment : BaseFragment() {
    private enum class Page { HOME, TOOLS, ALL_APPS, CONTROLS, INSTALL_RULES, PICK_INSTALL_APP, WIDGETS, NEXUS }
    private var secondaryExpanded = false
    private var page = Page.HOME
    private lateinit var root: SwipePageLayout
    private lateinit var list: LinearLayout
    private var dialog: android.app.Dialog? = null
    private lateinit var counters: NexusCountersWidget
    private val settings by lazy { requireContext().getSharedPreferences("boring_trial", 0) }
    private val schedule by lazy { ScheduledAccess(requireContext(), settings) }
    private var usageRefresh: kotlinx.coroutines.Job? = null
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
        counters = NexusCountersWidget(this) { if (view != null) navigate(Page.NEXUS) }
    }

    override fun onStart() {
        super.onStart()
        counters.start()
        counters.connectTodosIfAllowed()
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        root = SwipePageLayout(requireContext()).apply {
            canSwipe = { right ->
                when (page) {
                    Page.HOME -> !right || counters.hasWidget ||
                        apps.any { it.applicationInfo.packageName == TrialApps.NEXUS_NOTE }
                    Page.NEXUS -> !right
                    Page.WIDGETS -> right
                    else -> false
                }
            }
            changePage = { right ->
                navigate(if (page != Page.HOME) Page.HOME else if (right) Page.NEXUS else Page.WIDGETS)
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

    private var dailyJob: kotlinx.coroutines.Job? = null

    override fun onPause() {
        dailyJob?.cancel()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        UsageHistory.schedule(requireContext().applicationContext)
        val reviews = ReviewStore(requireContext().applicationContext)
        val reflections = ReflectionStore(requireContext().applicationContext)
        val monk = MonkMode(requireContext().applicationContext)
        if (localManaged) monk.initializePersonalBuild()
        dailyJob = viewLifecycleOwner.lifecycleScope.launch {
            kotlinx.coroutines.delay(1200)
            while (isResumed) {
                monk.evaluate()
                reviews.refresh()
                reflections.refresh()
                kotlinx.coroutines.delay(30_000)
            }
        }
        app.olauncher.management.SharedViewLimit(requireContext()).reconcile()
        focus.deferUntilEventsSettle()
        reloadApps()
        render()
        scheduleReconciliation()
        ViewCompat.requestApplyInsets(root)
    }

    override fun onStop() {
        usageRefresh?.cancel()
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
        usageRefresh?.cancel()
        focusAction { focus.current() }
        root.removeAllViews()
        counters.clearViews()
        val essentialsPage = page == Page.HOME || page == Page.WIDGETS || page == Page.NEXUS
        val edge = resources.getDimensionPixelSize(R.dimen.essentials_edge_inset)
        val header = when (page) {
            Page.NEXUS -> R.string.trial_nexus_source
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
            Page.NEXUS -> nexusWidgets()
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
        if (!settings.getBoolean("nine_slot_grid",false)) {
            val order = List(9) { "slot_essential_$it" } + List(8) { "slot_secondary_$it" }
            val pkg = settings.getString("slot_essential_9",null)
            val destination = overflowSlot(order.map { settings.getString(it,null) },pkg)
            val edit = settings.edit()
            if (destination != null) edit.putString(order[destination],pkg).remove("slot_essential_9")
            edit.putBoolean("nine_slot_grid",true).apply()
        }
        val firstPage = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        list.addView(firstPage)
        scroll.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val viewport = bottom - top - scroll.paddingTop - scroll.paddingBottom
            if (firstPage.minimumHeight != viewport) firstPage.minimumHeight = viewport
        }
        firstPage.addView(android.widget.Space(requireContext()), LinearLayout.LayoutParams(1, 0, 1f))
        slots(firstPage, scroll, "essential", TrialApps.ESSENTIAL_SLOTS)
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
            if (secondaryExpanded) list.doOnNextLayout {
                if (secondaryExpanded) scroll.smoothScrollTo(0, list.height)
            }
        }
        centerHomeRow(toggle)
        ViewCompat.setStateDescription(toggle, stateLabel())
        slots(secondary, scroll, "secondary", 8)
    }

    private fun centerHomeRow(row: TextView) {
        row.gravity = Gravity.CENTER
        row.minHeight = dp(48)
        row.setPadding(dp(12), dp(6), dp(12), dp(6))
    }

    private fun refreshGrid(scroll: ScrollView = list.parent as ScrollView) {
        val offset = scroll.scrollY
        val updated = render()
        updated.doOnNextLayout { updated.scrollTo(0, offset) }
    }

    private fun slots(parent: LinearLayout, scroll: ScrollView, group: String, count: Int) {
        val keys = List(count) { "slot_${group}_$it" }
        fun value(i: Int) = settings.getString(keys[i], null)
        val reorder = HomeReorder(scroll, count, canGroup = { from,to ->
            HomeFolder.members(value(from)).size == 1 && HomeFolder.members(value(to)).isNotEmpty()
        }, group = { from,to ->
            val source = value(from)
            val dest = value(to)
            if (source != null && dest != null) {
                val folder = HomeFolder.combine(dest,source)
                if (folder == null) {
                    val reason = if (source in HomeFolder.members(dest)) "Already in this folder" else "Folder full"
                    Toast.makeText(requireContext(), reason, Toast.LENGTH_SHORT).show()
                } else {
                    settings.edit().remove(keys[from]).putString(keys[to], folder.encode()).apply()
                    refreshGrid(scroll)
                    if (HomeFolder.decode(dest) == null) openFolder(keys[to],folder)
                }
            }
        }) { from, to ->
            val values = keys.map { settings.getString(it, null) }.moved(from, to)
            val edit = settings.edit()
            keys.forEachIndexed { index, key -> edit.putString(key, values[index]) }
            edit.apply()
            refreshGrid(scroll)
        }
        val grid = GridLayout(requireContext()).apply {
            columnCount = 3
            rowCount = 3
            setPadding(dp(10),dp(8),dp(10),dp(8))
        }
        parent.addView(grid, LinearLayout.LayoutParams(-1,-2))
        if (group == "secondary") {
            gridTile(grid, getString(R.string.trial_app_name), requireContext().applicationInfo
                .loadIcon(requireContext().packageManager)) { navigate(Page.CONTROLS) }
        }
        keys.forEachIndexed { index, key -> slot(grid, key, index, reorder) }
    }

    private fun gridTile(grid: GridLayout, label: String, icon: android.graphics.drawable.Drawable?,
                         click: () -> Unit): View {
        val position = grid.childCount
        val layout = GridLayout.LayoutParams(
            GridLayout.spec(position / 3, GridLayout.CENTER),
            GridLayout.spec(position % 3, 1f)
        )
        layout.width = 0
        layout.height = dp(110)
        val tile = if (icon != null) {
            ImageView(requireContext()).apply {
                val inset = dp(28)
                setPadding(inset, inset, inset, inset)
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageDrawable(icon)
                colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
            }
        } else {
            TextView(requireContext()).apply {
                gravity = Gravity.CENTER
                text = "＋"
                textSize = 28f
                setTextColor(Color.LTGRAY)
            }
        }
        tile.apply {
            contentDescription = label
            isFocusable = true
            val style = android.util.TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, style, true)
            setBackgroundResource(style.resourceId)
            setOnClickListener { click() }
        }
        grid.addView(tile, layout)
        return tile
    }

    private fun slot(parent: GridLayout, key: String, index: Int, reorder: HomeReorder) {
        val pkg = settings.getString(key, null)
        val folder = HomeFolder.decode(pkg)
        if (folder != null) {
            val tile = gridTile(parent, "${folder.title} folder, ${folder.packages.size} apps",
                requireContext().folderIcon(folder, ::lookupApp)) { openFolder(key, folder) }
            reorder.bind(tile, true) { editFolder(key,folder,null) }
            return
        }
        val website = HomeWebsite.decode(pkg)
        val selected = lookupApp(pkg)
        fun choose() {
            val labels = apps.map { it.label.toString() }.toTypedArray()
            dialog = AlertDialog.Builder(requireContext())
                .setTitle(getString(R.string.trial_slot, index + 1))
                .setItems(labels) { _, choice ->
                    settings.edit().putString(key, apps[choice].applicationInfo.packageName).apply()
                    refreshGrid()
                }
                .setPositiveButton(if (website == null) "Add website" else "Edit website") { _, _ ->
                    editWebsite(key, pkg, website)
                }
                .setNeutralButton(R.string.trial_clear_slot) { _, _ ->
                    settings.edit().remove(key).apply()
                    refreshGrid()
                }
                .setNegativeButton(android.R.string.cancel, null).show()
        }
        val label = website?.let { "${it.title}, website" } ?: selected?.label?.toString()
            ?: if (pkg == null) getString(R.string.trial_slot, index + 1) else "Unavailable shortcut, slot ${index+1}"
        val installedIcon = website?.let { requireContext().trustedWebApps(it, apps).firstOrNull() }
            ?.let { runCatching { it.getBadgedIcon(resources.displayMetrics.densityDpi) }.getOrNull() }
        val icon = installedIcon ?: website?.let { websiteIcon(it.title) } ?: selected?.let { requireContext().homeIcon(it) }
            ?: if (pkg != null) ContextCompat.getDrawable(requireContext(), android.R.drawable.ic_dialog_alert) else null
        val tile = gridTile(parent,label,icon) {
            when {
                website != null -> launchWebsite(website)
                selected != null -> launch(selected)
                else -> choose()
            }
        }
        if (website != null && installedIcon == null && tile is ImageView) {
            val ctx = tile.context.applicationContext
            viewLifecycleOwner.lifecycleScope.launch {
                val bitmap = withContext(Dispatchers.IO) { SiteIcons.get(ctx,website.url) }
                if (bitmap != null && settings.getString(key,null) == pkg) tile.setImageBitmap(bitmap)
            }
        }
        reorder.bind(tile, pkg != null, ::choose)
    }

    private fun websiteIcon(title: String): android.graphics.drawable.Drawable {
        val size = dp(54)
        val bitmap = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = android.graphics.Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
            textSize = size * .47f
        }
        val mid = size / 2f
        canvas.drawRoundRect(0f, 0f, size.toFloat(), size.toFloat(), mid * .56f, mid * .56f, paint)
        paint.color = Color.BLACK
        canvas.drawText(title.take(2).uppercase(), mid, mid - (paint.ascent() + paint.descent()) / 2, paint)
        return android.graphics.drawable.BitmapDrawable(resources, bitmap)
    }

    private fun launchWebsite(website: HomeWebsite) {
        val chrome = lookupApp(HomeWebsite.CHROME)
        if (chrome == null) Toast.makeText(requireContext(), "Chrome unavailable", Toast.LENGTH_SHORT).show()
        else launch(chrome, website)
    }

    private fun editWebsite(key: String, original: String?, website: HomeWebsite?) {
        val ctx = requireContext()
        val name = EditText(ctx).apply {
            hint = "Name (optional)"
            setSingleLine()
            setText(website?.title)
        }
        val address = EditText(ctx).apply {
            hint = "Website address"
            setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setText(website?.url)
        }
        val chromeOnly = android.widget.CheckBox(ctx).apply {
            text = "Always open in Chrome"
            isChecked = website?.chromeOnly == true
        }
        val fields = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
            addView(name, -1, -2)
            addView(address, -1, -2)
            addView(chromeOnly, -1, -2)
        }
        val editor = AlertDialog.Builder(ctx).setTitle("Website shortcut").setView(fields)
            .setNeutralButton("Preview", null)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("Save", null).show()
        dialog = editor
        fun submit(save: Boolean) {
            val link = HomeWebsite.create(name.text.toString(), address.text.toString(), chromeOnly.isChecked)
            if (link == null) {
                address.error = "Enter a valid https:// or http:// address"
            } else if (!save) {
                editor.dismiss()
                launchWebsite(link)
            } else if (settings.getString(key, null) != original) {
                editor.dismiss()
                Toast.makeText(ctx, "Slot changed. Choose again.", Toast.LENGTH_SHORT).show()
            } else {
                settings.edit().putString(key,link.encode()).apply()
                editor.dismiss()
                refreshGrid()
            }
        }
        editor.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { submit(false) }
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { submit(true) }
    }

    private fun lookupApp(pkg: String?) = apps.firstOrNull { it.applicationInfo.packageName == pkg }

    private fun openFolder(key: String, folder: HomeFolder) {
        dialog = FolderPanel(root, folder, ::lookupApp, ::launch,
            { member -> editFolder(key,folder,member) },
            { updated -> saveFolder(key,updated) },
            { member -> moveOut(key, folder, member) }).also { it.show() }
    }

    private fun saveFolder(key: String, folder: HomeFolder) {
        settings.edit().putString(key,folder.encode()).apply()
        refreshGrid()
        openFolder(key,folder)
    }

    private fun siblingSlots(key: String): List<String> {
        val size = if (key.startsWith("slot_essential_")) TrialApps.ESSENTIAL_SLOTS else 8
        return (0 until size).map { key.substringBeforeLast('_') + "_" + it }.filterNot { it == key }
    }

    private fun moveOut(key: String, folder: HomeFolder, member: String) {
        val slots = siblingSlots(key)
        val free = slots.firstOrNull { settings.getString(it,null) == null }
        if (free != null) {
            settings.edit().putString(key,folder.without(member)).putString(free,member).apply()
            refreshGrid()
            return
        }
        val swaps = slots.mapNotNull { slot ->
            val pkg = settings.getString(slot,null) ?: return@mapNotNull null
            folder.exchange(member,pkg)?.let { Triple(slot,pkg,it) }
        }
        val builder = AlertDialog.Builder(requireContext()).setNegativeButton(android.R.string.cancel,null)
        if (swaps.isEmpty()) {
            builder.setMessage("This grid is full. Clear a shortcut in this grid first.")
        } else {
            builder.setTitle("Grid full · Swap with")
                .setItems(swaps.map { lookupApp(it.second)?.label ?: it.second }.toTypedArray()) { _, i ->
                    val (slot,_,updated) = swaps[i]
                    settings.edit().putString(key,updated.encode()).putString(slot,member).apply()
                    refreshGrid()
                }
        }
        dialog = builder.show()
    }

    private fun editFolder(key: String, folder: HomeFolder, member: String?) {
        val ctx = requireContext()
        if (member != null) {
            val free = siblingSlots(key).firstOrNull { settings.getString(it,null) == null }
            val builder = AlertDialog.Builder(ctx).setTitle(lookupApp(member)?.label ?: member)
                .setMessage(if (free == null) "Move out to choose a swap. Removing a shortcut keeps the app installed."
                    else "Move to a free slot or remove the shortcut. The app stays installed.")
                .setNegativeButton(android.R.string.cancel,null)
                .setNeutralButton("Remove shortcut") { _,_ ->
                    settings.edit().putString(key,folder.without(member)).apply()
                    refreshGrid()
                }
            builder.setPositiveButton("Move out") { _,_ -> moveOut(key,folder,member) }
            dialog = builder.show()
            return
        }
        val actions = mutableListOf("Rename folder", "Manage apps")
        if (folder.packages.size < HomeFolder.MAX) actions.add("Add app")
        dialog = AlertDialog.Builder(ctx).setTitle(folder.title)
            .setItems(actions.toTypedArray()) { _,i ->
                when (i) {
                    0 -> {
                        val name = EditText(ctx).apply {
                            setSingleLine()
                            filters = arrayOf(android.text.InputFilter.LengthFilter(30))
                            setText(folder.title)
                            selectAll()
                        }
                        dialog = AlertDialog.Builder(ctx).setTitle("Rename folder").setView(name)
                            .setNegativeButton(android.R.string.cancel,null)
                            .setPositiveButton(R.string.trial_save) { _,_ ->
                                saveFolder(key,folder.copy(customName = name.text.toString().trim()))
                            }.show()
                    }
                    1 -> {
                        val labels = folder.packages.map { lookupApp(it)?.label ?: it }
                        dialog = AlertDialog.Builder(ctx).setTitle("Manage apps")
                            .setItems(labels.toTypedArray()) { _,pos -> editFolder(key,folder,folder.packages[pos]) }
                            .setNegativeButton(android.R.string.cancel,null).show()
                    }
                    else -> {
                        val choices = apps.filterNot { it.applicationInfo.packageName in folder.packages }
                        dialog = AlertDialog.Builder(ctx).setTitle("Add app")
                            .setItems(choices.map { it.label }.toTypedArray()) { _,pos ->
                                val pkg = choices[pos].applicationInfo.packageName
                                saveFolder(key, folder.copy(packages = folder.packages + pkg))
                            }.setNegativeButton(android.R.string.cancel,null).show()
                    }
                }
            }.setNegativeButton(android.R.string.cancel,null).show()
    }

    private fun nexusWidgets() {
        val widget = counters.createView()
        if (widget != null) list.addView(widget, LinearLayout.LayoutParams(-1, dp(348)))
        else action(list, getString(R.string.trial_widget_add), 17) { counters.add() }

        val todos = counters.todosProvider()
        val id = counters.todosId
        when {
            id != null -> counters.createView(id)?.let {
                list.addView(it, LinearLayout.LayoutParams(-1, dp(344)).apply { topMargin = dp(10) })
            }
            todos != null -> action(list, getString(R.string.trial_todos_add), 17) { counters.add(todos) }
            else -> text(list, getString(R.string.trial_todos_missing), 16, Color.LTGRAY)
        }
        counters.error?.let { text(list, getString(it), 14, Color.LTGRAY) }
    }

    private fun widgets() {
        sourceHeading(getString(R.string.trial_app_name))
        val usage = widgetCard()
        text(usage, getString(R.string.today_goals, ScreenTimeGoal.UNLOCKS, ScreenTimeGoal.MINUTES), 15, Color.LTGRAY)
        val totals = LinearLayout(requireContext()).apply {
            gravity = Gravity.CENTER_VERTICAL
            usage.addView(this)
        }
        val unlocks = ScreenTimeView(requireContext())
        todayMetric(totals, R.string.trial_unlock_metric, unlocks)
        val screen = ScreenTimeView(requireContext())
        todayMetric(totals, R.string.trial_screen_time, screen)
        val streaks = todayMetric(totals, R.string.trial_streaks)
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
        remainingAllowances(card)
        if (focus.status == TrackingStatus.READY) {
            val context = requireContext().applicationContext
            val timeline = UnlockTimelineCard(widgetCard())
            val history = UsageCard(widgetCard(), ::analyzeUsage, ::showDailyReview)
            usageRefresh = viewLifecycleOwner.lifecycleScope.launch {
                do {
                    val result = withContext(Dispatchers.IO) {
                        try { UsageCard.read(context) } catch (_: RuntimeException) { null }
                    }
                    if (usage.parent !== list || page != Page.WIDGETS) return@launch
                    if (result == null) {
                        timeline.unavailable()
                        history.unavailable()
                        return@launch
                    } else {
                        history.show(result)
                        val current = result.today
                        unlocks.showUnlocks(current.unlocks)
                        screen.showMinutes(current.screenMinutes, current.screenMillis)
                        val completions = withContext(Dispatchers.IO) { focus.todayRanges(System.currentTimeMillis()) }
                        timeline.show(current.unlockEvents.filter { it.countedApp != null }, completions, result.apps)
                        val completed = completions.size
                        streaks.text = completed.toString()
                        streaks.contentDescription = getString(R.string.trial_streak_count, completed, FocusSession.GRID_MINUTES)
                        for ((pkg, row) in values) {
                            val remaining = (row.bar.max - current.minutes(pkg)).coerceIn(0, row.bar.max)
                            row.label.text = if (remaining == 0) getString(R.string.trial_goal_met)
                                else getString(R.string.trial_goal_to_reach, remaining)
                            row.bar.progress = remaining
                            row.bar.visibility = View.VISIBLE
                        }
                    }
                    kotlinx.coroutines.delay(60_000)
                } while (isResumed && usage.parent === list && page == Page.WIDGETS)
            }
        } else action(usage, getString(R.string.trial_tracking_enable), 16) { trackingSetup() }
    }

    private fun remainingAllowances(card: LinearLayout) {
        val ctx = requireContext()
        val quota = SharedViewLimit(ctx)
        divider(card)
        val row = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(8))
            card.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
        val counters = listOf(
            SharedViewLimit.PACKAGE to "Instagram",
            SharedViewLimit.YOUTUBE to "YouTube Shorts",
            SharedViewLimit.YOUTUBE to "YouTube",
            MusicQuota.PACKAGE to "YouTube Music"
        ).map { (pkg, name) ->
            val cell = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setOnClickListener { appControls() }
                row.addView(this, LinearLayout.LayoutParams(0, -2, 1f))
            }
            val video = name == "YouTube"
            val icon = try { ctx.packageManager.getApplicationIcon(pkg) }
                catch (_: android.content.pm.PackageManager.NameNotFoundException) { ctx.packageManager.defaultActivityIcon }
            cell.addView(android.widget.ImageView(ctx).apply {
                if (name == "YouTube Shorts") setImageResource(R.drawable.ic_short_video) else setImageDrawable(icon)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(34), dp(34)))
            val number = text(cell, "", 16, Color.WHITE).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, 0)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val refresh: () -> Unit = {
                val music = pkg == MusicQuota.PACKAGE
                val enabled = if (video) quota.videoEnabled() else if (music) quota.musicEnabled() else quota.enabled(pkg)
                val maximum = if (video) MusicQuota.VIDEOS else if (music) MusicQuota.LIMIT else quota.maximum(pkg)
                val used = if (video) quota.videoCount() else if (music) quota.musicCount() else quota.count(pkg)
                val left = (maximum - used).coerceAtLeast(0)
                val label = if (enabled) getString(R.string.allowance_left, left) else "—"
                if (number.text != label) {
                    number.text = label
                    cell.contentDescription = "$name, $label"
                }
            }
            refresh
        }
        val update = object : Runnable {
            override fun run() {
                if (!row.isAttachedToWindow) return
                counters.forEach { it() }
                row.postDelayed(this, 2000)
            }
        }
        row.post(update)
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

    private fun todayMetric(parent: LinearLayout, label: Int,
                            value: TextView = androidx.appcompat.widget.AppCompatTextView(requireContext())): TextView {
        if (parent.childCount > 0) {
            parent.addView(View(requireContext()).apply { setBackgroundColor(Color.DKGRAY) },
                LinearLayout.LayoutParams(dp(1), dp(46)))
        }
        val column = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(12))
            parent.addView(this, LinearLayout.LayoutParams(0, -2, if (label == R.string.trial_screen_time) 1.45f else 1f))
        }
        value.apply {
            text = "—"
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(0, dp(11), 0, 0)
            androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                this, 12, 27, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
            column.addView(this, LinearLayout.LayoutParams(-1, dp(49)))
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

    private fun editViewLimit(pkg: String, label: String, current: Int) {
        val ctx = requireContext()
        val input = EditText(ctx).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            gravity = Gravity.CENTER
            setSingleLine()
            setText(current.toString())
            selectAll()
        }
        val editor = AlertDialog.Builder(ctx).setTitle(getString(R.string.reel_edit_title, label)).setView(input)
            .setMessage(R.string.reel_range).setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, null).show()
        dialog = editor
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val value = input.text.toString().toIntOrNull()
            if (value == null || value !in SharedQuota.validLimits) {
                input.error = getString(R.string.reel_range)
                return@setOnClickListener
            }
            editor.dismiss()
            if (value == current) {
                appControls()
                return@setOnClickListener
            }
            dialog = ManagerRecovery(ctx).authorizeChange(getString(R.string.reel_confirm, label, value)) {
                if (!localManaged || !SharedViewLimit(ctx).changeMaximum(pkg, value))
                    Toast.makeText(ctx, R.string.reel_failed, Toast.LENGTH_LONG).show()
                appControls()
            }
        }
    }

    private fun appControls() {
        val ctx = requireContext()
        val quota = SharedViewLimit(ctx)
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(16), dp(24), dp(16))
            setBackgroundColor(Color.BLACK)
        }
        val status = when {
            !managed -> R.string.reel_trial
            !ReelCounterService.enabled(ctx) -> R.string.reel_disabled
            !ReelCounterService.connected -> R.string.reel_disconnected
            else -> R.string.reel_enabled
        }
        text(body, getString(status), 15, Color.LTGRAY)
        if (localManaged) action(body, getString(R.string.reset_today), 17) {
            dialog?.dismiss()
            dialog = ManagerRecovery(ctx).authorizeChange(getString(R.string.confirm_reset_today)) {
                if (!localManaged || !quota.resetToday()) {
                    Toast.makeText(ctx, R.string.reset_failed, Toast.LENGTH_LONG).show()
                } else {
                    navigate(Page.WIDGETS)
                }
            }
        }
        val permanent = if (managed) listedPackages() else emptySet()
        for ((pkg, labelId) in listOf(SharedViewLimit.PACKAGE to R.string.reel_title,
                SharedViewLimit.YOUTUBE to R.string.shorts_title)) {
            val label = getString(labelId)
            text(body, label, 20, Color.WHITE)
            text(body, getString(R.string.reel_count, quota.count(pkg), quota.maximum(pkg)), 28, Color.WHITE)
            val active = quota.enabled(pkg)
            if (!active) text(body, getString(R.string.limit_off), 15, Color.LTGRAY)
            if (managed && quota.exhausted(pkg))
                text(body, getString(R.string.reel_limit), 15, Color.LTGRAY)
            if (pkg in permanent)
                text(body, getString(R.string.reel_permanent), 15, Color.LTGRAY)
            if (localManaged) action(body, getString(R.string.reel_edit), 17) {
                dialog?.dismiss()
                editViewLimit(pkg, label, quota.maximum(pkg))
            }
            if (localManaged) {
                val button = getString(if (active) R.string.disable_limit else R.string.enable_limit)
                action(body, button, 17) {
                    dialog?.dismiss()
                    dialog = ManagerRecovery(ctx).authorizeChange(getString(R.string.toggle_limit, button, label)) {
                        if (!localManaged || !quota.setEnabled(pkg, !active))
                            Toast.makeText(ctx, R.string.reel_failed, Toast.LENGTH_LONG).show()
                        appControls()
                    }
                }
            }
        }
        if (localManaged) action(body, getString(R.string.reset_counts), 17) {
            dialog?.dismiss()
            dialog = ManagerRecovery(ctx).authorizeChange(getString(R.string.confirm_counts)) {
                if (!localManaged || !quota.resetCounts())
                    Toast.makeText(ctx, R.string.reset_failed, Toast.LENGTH_LONG).show()
                appControls()
            }
        }
        text(body, getString(R.string.reel_info), 15, Color.LTGRAY)
        if (localManaged) for (video in listOf(true, false)) {
            divider(body)
            val title = getString(if (video) R.string.video_label else R.string.music_label)
            text(body, title, 20, Color.WHITE)
            text(body, getString(R.string.reel_count, if (video) quota.videoCount() else quota.musicCount(), if (video) MusicQuota.VIDEOS else MusicQuota.LIMIT), 28, Color.WHITE)
            val enabled = if (video) quota.videoEnabled() else quota.musicEnabled()
            if ((if (video) SharedViewLimit.YOUTUBE else MusicQuota.PACKAGE) in permanent) text(body, getString(R.string.reel_permanent), 15, Color.LTGRAY)
            if (enabled && (if (video) quota.videoBlocked() else quota.musicBlocked())) text(body, getString(R.string.reel_limit), 15, Color.LTGRAY)
            text(body, getString(if (video) R.string.video_explain else R.string.music_explain), 15, Color.LTGRAY)
            if (!MusicCounterService.connected) {
                if (enabled) text(body, getString(R.string.music_disconnected), 15, Color.LTGRAY)
                action(body, getString(R.string.music_access), 17) {
                    dialog?.dismiss()
                    open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }
            }
            if (MusicCounterService.connected || enabled) {
                val button = getString(if (enabled) R.string.disable_limit else R.string.enable_limit)
                action(body, button, 17) {
                    dialog?.dismiss()
                    dialog = ManagerRecovery(ctx).authorizeChange(getString(R.string.toggle_limit, button, title)) {
                        if (!localManaged || !quota.setPlaybackEnabled(video, !enabled))
                            Toast.makeText(ctx, R.string.reel_failed, Toast.LENGTH_LONG).show()
                        appControls()
                    }
                }
                action(body, getString(if (video) R.string.video_reset else R.string.music_reset), 17) {
                    dialog?.dismiss()
                    dialog = ManagerRecovery(ctx).authorizeChange(getString(if (video) R.string.video_confirm else R.string.music_confirm)) {
                        if (!localManaged || !quota.resetPlayback(video))
                            Toast.makeText(ctx, R.string.reset_failed, Toast.LENGTH_LONG).show()
                        appControls()
                    }
                }
            }
        }
        dialog = AlertDialog.Builder(ctx).setTitle(R.string.app_controls).setView(ScrollView(ctx).apply { addView(body) })
            .setPositiveButton(R.string.reel_settings) { _, _ ->
                if (localManaged && ReelCounterService.enabled(ctx)) {
                    dialog = ManagerRecovery(ctx).authorizeChange(getString(R.string.reel_settings)) {
                        open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }
                } else open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun monkSettings() {
        val ctx = requireContext()
        val monk = MonkMode(ctx.applicationContext)
        val now = System.currentTimeMillis()
        val windows = monk.windows(now)
        val format = android.text.format.DateFormat.getTimeFormat(ctx)
        fun time(at: Long) = (if (at >= app.olauncher.data.SharedQuota.midnight()) "tomorrow " else "") +
            format.format(java.util.Date(at))
        val state = when {
            !monk.enabled -> "Off"
            !monk.canExpire -> "Needs Alarms & reminders access"
            else -> monk.lastStatus
        }
        val schedule = windows.entries.joinToString("\n") { (app, plan) ->
            val timing = if (plan.active(now)) "until ${time(plan.end)}" else "${time(plan.start)} – ${time(plan.end)}"
            "${app.label} · $timing"
        }
        fun authorize(title: String, action: () -> Unit) {
            dialog = ManagerRecovery(ctx).authorizeChange(title) {
                action()
                monkSettings()
            }
        }
        val rules = monk.rules()
        val live = if (rules == null) "" else buildString {
            append("Live limits · continuous use or repeat opens")
            for ((app,rule) in rules.apps) {
                append("\n${app.label} · ${rule.session} min or ${rule.opens} opens in ${rule.window} min → pause ${rule.pause} min")
            }
            append("\nCombined · ${rules.total} min today → pause all ${rules.groupPause} min")
        }
        val change = if (monk.enabled) "Turn off" else "Turn on"
        val builder = AlertDialog.Builder(ctx).setTitle("Monk mode")
            .setMessage(listOf(state, schedule, live,
                "Nano uses today’s app order and visit times on Home. Only Instagram, YouTube and YouTube Music can be paused. Daily and permanent blocks still apply.").filter { it.isNotEmpty() }.joinToString("\n\n"))
            .setPositiveButton("Done", null)
            .setNegativeButton(change) { _, _ ->
                authorize("$change Monk mode") { monk.configure(!monk.enabled) }
            }
        if (windows.isNotEmpty() || rules != null) builder.setNeutralButton("End all") { _, _ ->
            authorize("Cancel Monk pauses and schedules for 30 minutes?") {
                monk.clear(true)
                app.olauncher.management.SharedViewLimit(ctx).reconcile()
            }
        } else if (!monk.canExpire && Build.VERSION.SDK_INT >= 31) {
            builder.setNeutralButton("Alarms") { _, _ ->
                open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, android.net.Uri.parse("package:" + ctx.packageName)))
            }
        }
        dialog = builder.show()
    }

    private fun adaptiveSettings() {
        val pause = AdaptivePause(requireContext())
        val active = pause.active
        val state = if (active != null) {
            val until = android.text.format.DateFormat.getTimeFormat(requireContext()).format(java.util.Date(pause.until))
            "${active.label} paused until $until"
        } else if (!pause.enabled) "Off" else if (!pause.canExpire) "Needs Alarms & reminders access" else "On · No active pause"
        fun authorize(title: String, enabled: Boolean) {
            dialog = ManagerRecovery(requireContext()).authorizeChange(title) {
                pause.stop(enabled)
                adaptiveSettings()
            }
        }
        val change = if (pause.enabled) "Turn off" else "Turn on"
        val builder = AlertDialog.Builder(requireContext()).setTitle("Adaptive restrictions")
            .setMessage("$state\n\nOpening Daily review can pause one app for 15, 30 or 45 minutes. Only Instagram, YouTube and YouTube Music are eligible. Existing blocks and daily limits still apply.")
            .setPositiveButton("Done",null)
            .setNegativeButton(change) { _, _ -> authorize("$change adaptive restrictions",!pause.enabled) }
        if (active != null) builder.setNeutralButton("End pause") { _, _ -> authorize("End this pause",true) }
        if (active == null && !pause.canExpire && Build.VERSION.SDK_INT >= 31)
            builder.setNeutralButton("Alarms") { _, _ ->
                open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, android.net.Uri.parse("package:" + requireContext().packageName)))
            }
        dialog = builder.show()
    }

    private fun controls() {
        if (localManaged) {
            val monk = MonkMode(requireContext())
            action(list, "Monk mode", 21) { monkSettings() }
            if (!monk.enabled || AdaptivePause(requireContext()).active != null)
                action(list,"Adaptive restrictions",21) { adaptiveSettings() }
        }
        action(list, getString(R.string.app_controls), 21) { appControls() }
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
        soundControls()
        if (localManaged && android.os.Build.VERSION.SDK_INT >= 28) realityControls()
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
        counters.todosId?.let { id ->
            action(list, getString(R.string.trial_todos_remove), 21) { counters.remove(id) }
        } ?: counters.todosProvider()?.let { provider ->
            action(list, getString(R.string.trial_todos_add), 21) { counters.add(provider) }
        }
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

    private fun showEffectiveness() {
        val history = app.olauncher.data.RealityHistory(requireContext())
        history.settle()
        val body = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(12), dp(24), dp(12))
            setBackgroundColor(Color.BLACK)
        }
        text(body, getString(R.string.reality_explanation), 14, Color.LTGRAY)
        resources.getStringArray(R.array.reality_comments).map { it to history.stats(it) }
            .sortedWith(compareByDescending<Pair<String, app.olauncher.data.CommentStats>> { it.second.candidate }
                .thenByDescending { it.second.shown > 0 }.thenByDescending { it.second.weight })
            .forEach { (message, stats) ->
                text(body, message, 17, Color.WHITE).setPadding(0, dp(20), 0, 0)
                val rate = if (stats.attempts == 0) "—" else "${100 * stats.worked / stats.attempts}%"
                text(body, getString(R.string.reality_results, stats.shown, stats.worked, rate,
                    stats.short, stats.continued, stats.full), 13, Color.LTGRAY)
                if (stats.candidate) text(body, getString(R.string.reality_candidate), 13, 0xffffcc80.toInt())
            }
        dialog = AlertDialog.Builder(requireContext()).setTitle(R.string.reality_effectiveness)
            .setView(ScrollView(requireContext()).apply { addView(body) })
            .setPositiveButton(android.R.string.ok, null).show()
    }

    private fun realityControls() {
        val enabled = settings.getBoolean(RealityMonitor.ENABLED, true)
        val access = app.olauncher.data.PhoneInactivity(requireContext()).access() == TrackingStatus.READY
        val label = when {
            !enabled -> R.string.reality_off
            !access -> R.string.reality_access
            else -> R.string.reality_on
        }
        action(list, getString(label), 21) {
            val change = if (enabled) R.string.reality_disable else R.string.reality_enable
            val builder = AlertDialog.Builder(requireContext()).setTitle(R.string.reality_title)
                .setView(LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(22), dp(12), dp(22), 0)
                    setBackgroundColor(Color.BLACK)
                    text(this, getString(R.string.reality_info), 16, Color.LTGRAY)
                    action(this, getString(R.string.reality_effectiveness), 19) {
                        dialog?.dismiss()
                        showEffectiveness()
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton(R.string.reality_preview) { _, _ ->
                    open(RealityActivity.intent(requireContext()))
                }
            if (!access && enabled) builder.setPositiveButton(R.string.reality_usage) { _, _ ->
                open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            } else builder.setPositiveButton(change) { _, _ ->
                dialog = ManagerRecovery(requireContext()).authorizeChange(
                    getString(change) + " " + getString(R.string.reality_title)
                ) {
                    settings.edit().putBoolean(RealityMonitor.ENABLED, !enabled).apply()
                    render()
                }
            }
            dialog = builder.show()
        }
        if (enabled && !RealityActivity.canLock(requireContext())) {
            action(list, getString(R.string.reality_allow_lock), 21) {
                val admin = android.content.ComponentName(requireContext(),
                    app.olauncher.management.BoringDeviceAdmin::class.java)
                open(Intent(android.app.admin.DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                    .putExtra(android.app.admin.DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin)
                    .putExtra(android.app.admin.DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                        getString(R.string.reality_lock_reason)))
            }
        }
    }

    private fun soundControls() {
        val audio = requireContext().getSystemService(AudioManager::class.java)
        fun label() = getString(if (audio.ringerMode == AudioManager.RINGER_MODE_SILENT)
            R.string.silent_mode_on else R.string.silent_mode_off)
        val row = action(list, label(), 21) {
            val current = audio.ringerMode
            val target = if (current == AudioManager.RINGER_MODE_SILENT) {
                settings.getInt("before_silent", AudioManager.RINGER_MODE_NORMAL)
            } else {
                settings.edit().putInt("before_silent", current).apply()
                AudioManager.RINGER_MODE_SILENT
            }
            try {
                audio.ringerMode = target
                if (audio.ringerMode != target) soundPermission()
            } catch (_: SecurityException) {
                soundPermission()
            }
        }
        val listener = object : View.OnAttachStateChangeListener {
            private val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (row.isAttachedToWindow) row.text = label()
                }
            }
            override fun onViewAttachedToWindow(v: View) {
                row.text = label()
                ContextCompat.registerReceiver(v.context, receiver, IntentFilter(AudioManager.RINGER_MODE_CHANGED_ACTION),
                    ContextCompat.RECEIVER_NOT_EXPORTED)
            }
            override fun onViewDetachedFromWindow(v: View) {
                v.context.unregisterReceiver(receiver)
            }
        }
        row.addOnAttachStateChangeListener(listener)
        if (row.isAttachedToWindow) listener.onViewAttachedToWindow(row)
        rotationControl()
        connectionControls()
        action(list, getString(R.string.ringtone_settings), 21) { open(Intent(Settings.ACTION_SOUND_SETTINGS)) }
    }

    private val rotationPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        page = Page.CONTROLS
        if (isResumed && view != null) render()
    }

    private fun rotationControl() {
        val ctx = requireContext()
        val resolver = ctx.contentResolver
        val key = Settings.System.ACCELEROMETER_ROTATION
        fun enabled() = Settings.System.getInt(resolver, key, 0) == 1
        fun label() = ctx.getString(if (enabled()) R.string.rotation_on else R.string.rotation_off)
        fun failed() = Toast.makeText(ctx, R.string.rotation_failed, Toast.LENGTH_LONG).show()
        val row = action(list, label(), 21) {
            if (!Settings.System.canWrite(ctx)) {
                dialog = AlertDialog.Builder(ctx)
                    .setTitle(R.string.rotation_permission_title)
                    .setMessage(R.string.rotation_permission_note)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.silent_permission_open) { _, _ ->
                        val access = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                            android.net.Uri.fromParts("package", ctx.packageName, null))
                        runCatching { rotationPermission.launch(access) }.onFailure { failed() }
                    }.show()
            } else {
                val target = !enabled()
                val changed = runCatching {
                    Settings.System.putInt(resolver, key, if (target) 1 else 0) && enabled() == target
                }.getOrDefault(false)
                if (!changed) failed()
            }
        }
        val observer = object : android.database.ContentObserver(android.os.Handler(ctx.mainLooper)) {
            override fun onChange(selfChange: Boolean) {
                if (row.isAttachedToWindow) row.text = label()
            }
        }
        val listener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                resolver.registerContentObserver(Settings.System.getUriFor(key), false, observer)
                row.text = label()
            }
            override fun onViewDetachedFromWindow(v: View) {
                resolver.unregisterContentObserver(observer)
            }
        }
        row.addOnAttachStateChangeListener(listener)
        if (row.isAttachedToWindow) listener.onViewAttachedToWindow(row)
    }

    private val bluetoothPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (view != null && page == Page.CONTROLS) {
            if (granted) render() else open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        }
    }

    private fun canAccessBluetooth() = Build.VERSION.SDK_INT < 31 ||
        ContextCompat.checkSelfPermission(requireContext(), android.Manifest.permission.BLUETOOTH_CONNECT) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    @Suppress("DEPRECATION")
    @android.annotation.SuppressLint("MissingPermission")
    private fun connectionControls() {
        val ctx = requireContext()
        val wifi = ctx.applicationContext.getSystemService(WifiManager::class.java)
        val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter
        fun devices() = open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        val wifiRow = action(list, getString(R.string.wifi_settings), 21) {
            val changed = try {
                managed && wifi != null && wifi.setWifiEnabled(!wifi.isWifiEnabled)
            } catch (_: SecurityException) { false }
            if (!changed) open(Intent(Settings.ACTION_WIFI_SETTINGS))
        }
        val line = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            list.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
        val bluetoothRow = action(line, getString(R.string.bluetooth_devices), 21) {
            if (!managed || adapter == null) devices()
            else if (Build.VERSION.SDK_INT >= 31 && !canAccessBluetooth()) {
                bluetoothPermission.launch(android.Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                val changed = try {
                    if (adapter.isEnabled) adapter.disable() else adapter.enable()
                } catch (_: SecurityException) { false }
                if (!changed) devices()
            }
        }
        bluetoothRow.layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        line.addView(android.widget.ImageButton(ctx).apply {
            setImageResource(R.drawable.ic_bluetooth_settings)
            contentDescription = getString(R.string.bluetooth_devices)
            val typed = android.util.TypedValue()
            ctx.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, typed, true)
            setBackgroundResource(typed.resourceId)
            setOnClickListener { devices() }
        }, LinearLayout.LayoutParams(dp(52), dp(52)))

        fun updateState() {
            val wifiLabel = when (wifi?.wifiState) {
                WifiManager.WIFI_STATE_ENABLED -> R.string.wifi_on
                WifiManager.WIFI_STATE_DISABLED -> R.string.wifi_off
                WifiManager.WIFI_STATE_ENABLING, WifiManager.WIFI_STATE_DISABLING -> R.string.wifi_changing
                else -> R.string.wifi_settings
            }
            wifiRow.setText(wifiLabel)
            wifiRow.isEnabled = wifiLabel != R.string.wifi_changing
            val label = when {
                adapter == null -> R.string.bluetooth_devices
                !canAccessBluetooth() -> if (managed) R.string.bluetooth_access else R.string.bluetooth_devices
                else -> when (adapter.state) {
                    BluetoothAdapter.STATE_ON -> R.string.bluetooth_on
                    BluetoothAdapter.STATE_OFF -> R.string.bluetooth_off
                    else -> R.string.bluetooth_changing
                }
            }
            bluetoothRow.setText(label)
            bluetoothRow.isEnabled = label != R.string.bluetooth_changing
        }

        val listener = object : View.OnAttachStateChangeListener {
            private val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (line.isAttachedToWindow) updateState()
                }
            }
            override fun onViewAttachedToWindow(v: View) {
                // Bluetooth broadcasts can originate outside the system UID. Read state from the
                // managers directly and never take a toggle action from a broadcast.
                ContextCompat.registerReceiver(ctx, receiver, IntentFilter(WifiManager.WIFI_STATE_CHANGED_ACTION).apply {
                    addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                }, ContextCompat.RECEIVER_EXPORTED)
                updateState()
            }
            override fun onViewDetachedFromWindow(v: View) {
                ctx.unregisterReceiver(receiver)
            }
        }
        line.addOnAttachStateChangeListener(listener)
        if (line.isAttachedToWindow) listener.onViewAttachedToWindow(line)
    }

    private fun soundPermission() {
        dialog = AlertDialog.Builder(requireContext())
            .setTitle(R.string.silent_permission_title)
            .setMessage(R.string.silent_permission_note)
            .setPositiveButton(R.string.silent_permission_open) { _, _ ->
                open(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            }
            .setNeutralButton(R.string.sound_settings) { _, _ -> open(Intent(Settings.ACTION_SOUND_SETTINGS)) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun showDailyReview() {
        val store = ReviewStore(requireContext().applicationContext)
        val markdown = ReviewMarkdown(requireContext())
        var source = store.read()
        val builder = AlertDialog.Builder(requireContext())
        val message = ReviewText(builder.context).apply {
            textSize = 16f
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(dp(24),dp(12),dp(24),dp(12))
            text = markdown.render(reviewMarkup(source))
        }
        val content = ScrollView(builder.context).apply {
            addView(message, ViewGroup.LayoutParams(-1, -2))
        }
        val panel = builder.setTitle("Daily review")
            .setView(content)
            .setNegativeButton("30 days") { _, _ ->
                dialog = AlertDialog.Builder(requireContext())
                    .setTitle("Last 30 days")
                    .setMessage(markdown.render(reviewMarkup(store.history())))
                    .setPositiveButton("Done", null).show()
            }
            .setPositiveButton("Done", null).show()
        dialog = panel
        fun update(raw: String) {
            if (source == raw || !panel.isShowing) return
            source = raw
            message.text = markdown.render(reviewMarkup(raw))
        }
        val stop = store.observe(::update)
        message.onVisible = {
            if (panel.isShowing && isResumed && !store.hasStarted()) store.displayed(source)
        }
        message.invalidate()
        val refresh = viewLifecycleOwner.lifecycleScope.launch {
            while (panel.isShowing) {
                kotlinx.coroutines.delay(5000L)
                update(store.read())
            }
        }
        panel.setOnDismissListener {
            message.onVisible = null
            refresh.cancel()
            stop()
        }
    }

    private fun analyzeUsage() {
        val store = ReflectionStore(requireContext().applicationContext)
        val markdown = ReviewMarkdown(requireContext())
        val builder = AlertDialog.Builder(requireContext())
        val themed = builder.context
        val content = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24),dp(12),dp(24),dp(8))
        }
        val prose = TextView(themed).apply {
            textSize = 18f
            setLineSpacing(dp(4).toFloat(),1f)
            text = "Preparing today’s reflection…"
        }
        val math = TextView(themed).apply { textSize = 15f; alpha = 0.85f }
        val toggle = android.widget.Button(themed,null,android.R.attr.borderlessButtonStyle).apply {
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setOnClickListener {
                math.visibility = if (math.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                text = if (math.visibility == View.VISIBLE) "Hide time projection" else "Show time projection"
            }
        }
        content.addView(prose)
        content.addView(toggle)
        content.addView(math)
        val scroll = ScrollView(themed).apply { addView(content) }
        val panel = builder
            .setTitle("Behavior analysis")
            .setView(scroll)
            .setPositiveButton("Done", null)
            .setNegativeButton("Monk mode") { _, _ -> monkSettings() }
            .setNeutralButton("New perspective", null)
            .show()
        dialog = panel
        val next = panel.getButton(AlertDialog.BUTTON_NEUTRAL)
        var analysis: kotlinx.coroutines.Job? = null
        fun runAnalysis(fresh: Boolean, fetch: Boolean) {
            next.isEnabled = false
            next.text = if (fetch) "Downloading…" else "Thinking…"
            analysis = viewLifecycleOwner.lifecycleScope.launch {
                val result = store.read(fresh,fetch)
                if (!panel.isShowing) return@launch
                val text = listOfNotNull(result.item?.summary(),result.message).joinToString("\n\n")
                prose.text = text
                math.visibility = View.GONE
                math.text = markdown.render(result.item?.projection.orEmpty())
                toggle.visibility = if (math.text.isEmpty()) View.GONE else View.VISIBLE
                toggle.text = "Show time projection"
                scroll.scrollTo(0,0)
                next.text = when {
                    result.download -> "Download Nano"
                    result.item == null -> "Try again"
                    else -> "New perspective"
                }
                next.isEnabled = true
                next.setOnClickListener { runAnalysis(result.item != null,result.download) }
            }
        }
        panel.setOnDismissListener { analysis?.cancel() }
        runAnalysis(false,false)
    }

    private fun quietSettings() {
        dialog = AlertDialog.Builder(requireContext()).setTitle(R.string.trial_quiet_settings)
            .setMessage(R.string.trial_quiet_note)
            .setPositiveButton("WhatsApp") { _, _ ->
                dialog = AlertDialog.Builder(requireContext())
                    .setTitle("WhatsApp quick reply")
                    .setMessage("Allow message notifications. For privacy, hide lock screen content until authenticated. Expand a WhatsApp notification and use Reply instead of tapping the conversation. Samsung controls the unlock method.")
                    .setPositiveButton("Notifications") { _, _ -> appNotifications(TrialApps.WHATSAPP) }
                    .setNeutralButton("Lock screen") { _, _ -> open(Intent("android.settings.LOCK_SCREEN_SETTINGS")) }
                    .setNegativeButton(android.R.string.cancel, null).show()
            }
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

    private fun launch(app: LauncherActivityInfo, website: HomeWebsite? = null) {
        val pkg = app.applicationInfo.packageName
        if (pkg in TrialApps.essentials || pkg == phonePackage) openApp(app, website)
        else gated { openApp(app, website) }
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

    private var pendingStreakApp: Pair<LauncherActivityInfo, HomeWebsite?>? = null
    private val streakDecision = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val pending = pendingStreakApp
        pendingStreakApp = null
        if (result.resultCode == android.app.Activity.RESULT_OK && pending != null) {
            val screen = app.olauncher.data.PhoneInactivity(requireContext())
            if (screen.interactive && !screen.locked) startApp(pending.first, pending.second)
        }
    }

    private fun openApp(app: LauncherActivityInfo, website: HomeWebsite?) {
        val ctx = requireContext()
        if (managed && app.applicationInfo.packageName !in scoreExemptions(ctx)) {
            val earned = runCatching { focus.warningForLaunch() }.getOrNull()
            if (earned != null && ctx.getSystemService(android.media.AudioManager::class.java).mode == android.media.AudioManager.MODE_NORMAL) {
                pendingStreakApp = app to website
                streakDecision.launch(StreakActivity.intent(ctx, earned))
                return
            }
        }
        startApp(app, website)
    }

    private fun startApp(app: LauncherActivityInfo, website: HomeWebsite?) {
        try {
            // A launch can race the install broadcast. Rebuild from the saved rules, never
            // grant a one-off exception to the tapped package.
            val context = requireContext()
            val policy = context.getSystemService(android.app.admin.DevicePolicyManager::class.java)
            if (policy.isDeviceOwnerApp(context.packageName) && !policy.isLockTaskPermitted(app.componentName.packageName)) {
                ManagedNavigation.refreshAfterChange(context)
            }
            if (website == null) {
                launcher.startMainActivity(app.componentName, Process.myUserHandle(), null, null)
            } else {
                check(app.componentName.packageName == HomeWebsite.CHROME)
                context.openWebsite(website)
            }
        }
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
