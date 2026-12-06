package app.olauncher.ui

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle

/** Lets the system open the provider's configuration, including non-exported activities. */
class WidgetConfigurationActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        try {
            AppWidgetHost(this, NexusCountersWidget.HOST_ID)
                .startAppWidgetConfigureActivityForResult(this, id, 0, CONFIGURE, null)
        } catch (_: ActivityNotFoundException) {
            finish()
        } catch (_: SecurityException) {
            finish()
        }
    }

    @Deprecated("Android delivers the widget host result to this activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == CONFIGURE) {
            setResult(resultCode)
            finish()
        }
    }

    private companion object { const val CONFIGURE = 1 }
}
