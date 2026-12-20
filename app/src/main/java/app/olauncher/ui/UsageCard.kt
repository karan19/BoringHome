package app.olauncher.ui

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.olauncher.data.*

internal class UsageCard(private val card: LinearLayout, private val onAnalyze: () -> Unit, private val onReview: () -> Unit) {
    private val ctx = card.context
    private var showAll = false
    private var report: Report? = null
    private val preferences = ctx.getSharedPreferences("boring_trial", Context.MODE_PRIVATE)
    private var collapsed = preferences.getBoolean("usage_collapsed", false)
    private fun dp(n: Int) = (n * ctx.resources.displayMetrics.density).toInt()
    private fun group(parent: LinearLayout, vertical: Boolean = false) = LinearLayout(ctx).apply {
        if (vertical) orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        parent.addView(this, LinearLayout.LayoutParams(-1, -2))
    }
    private fun label(parent: LinearLayout, value: String, size: Int = 14, bright: Boolean = false, stretch: Boolean = false) =
        TextView(ctx).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(if (bright) Color.WHITE else Color.LTGRAY)
            setPadding(0, dp(6), 0, dp(6))
            parent.addView(this, if (stretch) LinearLayout.LayoutParams(0,-2,1f) else LinearLayout.LayoutParams(-2,-2))
        }
    private val body: LinearLayout
    init {
        val header = group(card).apply { minimumHeight = dp(52) }
        label(header, "Usage history", 19, true, stretch = true)
        val indicator = label(header, "", 24, true)
        body = group(card,true)
        fun updateSection() {
            indicator.text = if (collapsed) "+" else "−"
            header.contentDescription = if (collapsed) "Expand usage history" else "Collapse usage history"
            body.visibility = if (collapsed) View.GONE else View.VISIBLE
            render()
        }
        header.setOnClickListener {
            collapsed = !collapsed
            preferences.edit().putBoolean("usage_collapsed", collapsed).apply()
            updateSection()
        }
        updateSection()
    }

    data class Identity(val name: String, val icon: Drawable?)
    data class Report(val today: DailyUsage, val apps: Map<String, Identity>)

    companion object {
        fun read(context: Context): Report? {
            val today = UsageHistory.load(context)?.firstOrNull() ?: return null
            val pm = context.packageManager
            val apps = today.foregroundMillis.keys.associateWith { pkg ->
                if (pkg == OTHER) Identity("Unassigned", null)
                else try {
                    val info = pm.getApplicationInfo(pkg, 0)
                    Identity(info.loadLabel(pm).toString(), info.loadIcon(pm))
                } catch (_: PackageManager.NameNotFoundException) { Identity(pkg, null) }
            }
            return Report(today, apps)
        }
    }

    private var failed = false

    fun unavailable() {
        failed = true
        render()
    }

    fun show(data: Report) {
        failed = false
        report = data
        render()
    }

    private fun render() {
        body.removeAllViews()
        if (collapsed) return
        if (failed) { label(body, "Usage unavailable"); return }
        val data = report ?: run { label(body, "Reading usage…"); return }
        val packages = data.today.ranked().filterNot { it == OTHER || it == "android" || it == "com.android.systemui" }
        if (packages.isEmpty()) label(body, "No app use today")
        for (pkg in if (showAll) packages else packages.take(5)) {
            val app = data.apps.getValue(pkg)
            val row = group(body).apply { minimumHeight = dp(38) }
            row.addView(ImageView(ctx).apply {
                setImageDrawable(app.icon ?: ctx.packageManager.defaultActivityIcon)
            }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(10) })
            label(row, app.name, 15, true, stretch = true).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, 0, dp(8), 0)
            }
            label(row, usageDuration(data.today.foregroundMillis.getValue(pkg)), 14)
        }
        if (packages.size > 5) {
            label(group(body), if (showAll) "Show less" else "Show all ${packages.size} apps", 15, true, true).apply {
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                setOnClickListener { showAll = !showAll; render() }
            }
        }
        val footer = group(body)
        fun action(name: String, click: () -> Unit) {
            label(footer, name, 14, stretch = true).apply {
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                setOnClickListener { click() }
            }
        }
        action("Daily review", onReview)
        action("Behavior analysis", onAnalyze)
    }
}
