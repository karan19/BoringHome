package app.olauncher.ui

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.os.Bundle
import android.os.Process
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import app.olauncher.R
import app.olauncher.data.TrialApps

/** Hosts the chosen providers' RemoteViews. Counter data and actions stay owned by NexusNote. */
class NexusCountersWidget(private val fragment: Fragment, private val changed: () -> Unit) {
    private val context = fragment.requireContext()
    // RemoteViews require framework widgets. The activity inflater substitutes AppCompat classes.
    private val widgetContext = context.applicationContext
    private val prefs = context.getSharedPreferences("boring_trial", 0)
    private val manager = AppWidgetManager.getInstance(context)
    private val host = object : AppWidgetHost(widgetContext, HOST_ID) {
        fun releaseViews() = clearViews()
    }
    var error: Int? = null
        private set

    private val bindRequest = fragment.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) configureOrFinish() else cancelPending()
    }
    private val configureRequest = fragment.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) finishPending() else cancelPending()
    }

    private fun isCounters(info: AppWidgetProviderInfo?): Boolean =
        info?.provider?.packageName == TrialApps.NEXUS_NOTE &&
            info.provider.className.endsWith(".counterswidget.CountersWidget")

    private fun isTodos(info: AppWidgetProviderInfo?) =
        info?.provider?.packageName == TrialApps.NEXUS_NOTE &&
            info.provider.className.endsWith(".counterswidget.TodosWidget")

    fun todosProvider() = manager.getInstalledProvidersForProfile(Process.myUserHandle()).firstOrNull(::isTodos)
    val todosId get() = additionalIds.firstOrNull { isTodos(manager.getAppWidgetInfo(it)) }

    // Use an existing host grant only. Otherwise the page offers Android's normal consent flow.
    fun connectTodosIfAllowed() {
        if (prefs.getBoolean("todos_removed", false) || pendingId != AppWidgetManager.INVALID_APPWIDGET_ID || todosId != null) return
        val provider = todosProvider() ?: return
        if (provider.configure != null) return
        val id = runCatching { host.allocateAppWidgetId() }.getOrNull() ?: return
        val saved = runCatching {
            manager.bindAppWidgetIdIfAllowed(id, provider.profile, provider.provider, null) &&
                prefs.edit().putStringSet("widget_instances", (additionalIds + id).map { it.toString() }.toSet()).commit()
        }.getOrDefault(false)
        if (!saved) runCatching { host.deleteAppWidgetId(id) }
    }

    private fun provider(): AppWidgetProviderInfo? =
        manager.getInstalledProvidersForProfile(Process.myUserHandle()).firstOrNull { isCounters(it) }

    private val currentId get() = prefs.getInt("counters_widget", AppWidgetManager.INVALID_APPWIDGET_ID)
    private val pendingId get() = prefs.getInt("counters_widget_pending", AppWidgetManager.INVALID_APPWIDGET_ID)
    val hasWidget get() = currentId != AppWidgetManager.INVALID_APPWIDGET_ID

    fun start() {
        try { host.startListening() }
        catch (_: Exception) { error = R.string.trial_widget_error }
    }

    fun stop() { host.stopListening() }
    fun clearViews() { host.releaseViews() }

    val additionalIds get() = prefs.getStringSet("widget_instances", emptySet()).orEmpty()
        .mapNotNull { it.toIntOrNull() }.sorted()
    fun availableProviders() = manager.getInstalledProvidersForProfile(Process.myUserHandle())
        .filter { it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 }
        .sortedBy { it.loadLabel(context.packageManager).toString() }
    fun providerLabel(id: Int) = manager.getAppWidgetInfo(id)?.loadLabel(context.packageManager)?.toString()

    private fun matchesPending(info: AppWidgetProviderInfo?): Boolean {
        val expected = prefs.getString("pending_provider", null)
        return if (expected == null) isCounters(info) else info?.provider?.flattenToString() == expected
    }

    fun add(info: AppWidgetProviderInfo? = provider()) {
        error = null
        try {
            if (info == null) { error = R.string.trial_widget_missing; changed(); return }
            cancelPending(notify = false)
            val id = host.allocateAppWidgetId()
            if (!prefs.edit().putInt("counters_widget_pending", id)
                    .putString("pending_provider", info.provider.flattenToString()).commit()) {
                host.deleteAppWidgetId(id)
                error = R.string.trial_save_failed
                changed()
                return
            }
            val options = Bundle().apply { putInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN) }
            if (manager.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, options)) configureOrFinish()
            else bindRequest.launch(Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile)
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_OPTIONS, options)
            })
        } catch (_: Exception) {
            cancelPending(notify = false)
            error = R.string.trial_widget_error
            changed()
        }
    }

    private fun configureOrFinish() {
        try {
            val id = pendingId
            if (id == AppWidgetManager.INVALID_APPWIDGET_ID) { cancelPending(); return }
            val info = manager.getAppWidgetInfo(id)
            if (!matchesPending(info)) { cancelPending(); return }
            if (info.configure == null) finishPending()
            else configureRequest.launch(Intent(context, WidgetConfigurationActivity::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            })
        } catch (_: Exception) {
            cancelPending(notify = false)
            error = R.string.trial_widget_error
            changed()
        }
    }

    private fun finishPending() {
        val id = pendingId
        val info = if (id == AppWidgetManager.INVALID_APPWIDGET_ID) null else manager.getAppWidgetInfo(id)
        if (info == null || !matchesPending(info)) {
            cancelPending()
            return
        }
        val edit = prefs.edit().remove("counters_widget_pending").remove("pending_provider")
        if (isTodos(info)) edit.remove("todos_removed")
        if (isCounters(info) && !hasWidget) edit.putInt("counters_widget", id)
        else edit.putStringSet("widget_instances", (additionalIds + id).map { it.toString() }.toSet())
        if (!edit.commit()) {
            cancelPending(notify = false)
            error = R.string.trial_save_failed
        }
        changed()
    }

    private fun cancelPending(notify: Boolean = true) {
        val id = pendingId
        if (id != AppWidgetManager.INVALID_APPWIDGET_ID) runCatching { host.deleteAppWidgetId(id) }
        prefs.edit().remove("counters_widget_pending").remove("pending_provider").commit()
        if (notify) changed()
    }

    fun remove(id: Int = currentId) {
        // Removing a host instance never resets or deletes any NexusNote counters.
        val edit = prefs.edit()
        if (id == todosId) edit.putBoolean("todos_removed", true)
        if (id == currentId) edit.remove("counters_widget")
        else edit.putStringSet("widget_instances", additionalIds.filter { it != id }.map { it.toString() }.toSet())
        if (!edit.commit()) {
            error = R.string.trial_save_failed
            changed()
            return
        }
        if (id != AppWidgetManager.INVALID_APPWIDGET_ID) runCatching { host.deleteAppWidgetId(id) }
        error = null
        changed()
    }

    fun createView(id: Int = currentId): View? {
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return null
        return try {
            val info = manager.getAppWidgetInfo(id)
            if (info == null || (id == currentId && !isCounters(info))) { error = R.string.trial_widget_missing; return null }
            host.createView(widgetContext, id, info).apply {
                addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                    if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                        val density = resources.displayMetrics.density
                        val width = ((right - left) / density).toInt()
                        val height = ((bottom - top) / density).toInt()
                        @Suppress("DEPRECATION")
                        updateAppWidgetSize(null, width, height, width, height)
                    }
                }
            }
        } catch (_: Exception) { error = R.string.trial_widget_error; null }
    }

    companion object {
        const val HOST_ID = 4101
    }
}
