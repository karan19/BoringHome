package app.olauncher.ui

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.olauncher.data.*
import java.text.SimpleDateFormat
import java.util.Locale

internal class UsageCard(private val card: LinearLayout, initial: Int, private val onAnalyze: (UsageDigest) -> Unit, private val onReview: () -> Unit, onPeriod: (Int) -> Unit) {
    private val ctx = card.context
    private val date = SimpleDateFormat("MMM d", Locale.getDefault())
    private var period = initial
    private var report: Report? = null
    private val preferences = ctx.getSharedPreferences("boring_trial", Context.MODE_PRIVATE)
    private var collapsed = preferences.getBoolean("usage_collapsed", true)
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
    private val tabs = mutableMapOf<Int, TextView>()
    private val body: LinearLayout
    init {
        val header = group(card).apply { minimumHeight = dp(52) }
        label(header, "Usage history", 19, true, stretch = true)
        val indicator = label(header, "", 24, true)
        val bar = group(card)
        for ((number, title) in listOf(0 to "Today",1 to "Yesterday",7 to "7 days",30 to "30 days")) {
            tabs[number] = label(bar,title,13,stretch = true).apply {
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                setOnClickListener {
                    period = number
                    onPeriod(number)
                    render()
                }
            }
        }
        body = group(card,true)
        fun updateSection() {
            indicator.text = if (collapsed) "+" else "−"
            header.contentDescription = if (collapsed) "Expand usage history" else "Collapse usage history"
            bar.visibility = if (collapsed) View.GONE else View.VISIBLE
            body.visibility = bar.visibility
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
    data class Report(val days: List<DailyUsage>, val apps: Map<String,Identity>,
        val broader: Pair<Long,Map<String,Long>>?, val legacy: List<DailyUsage>)

    companion object {
        fun read(context: Context): Report? {
            val days = UsageHistory.load(context) ?: return null
            val now = System.currentTimeMillis()
            val broader = runCatching { UsageHistory.broaderTotals(context, dayStarts(now,30).last(), now) }.getOrNull()
            val pm = context.packageManager
            val legacy = UsageHistory.legacyDays(context,days.first().start)
            val packages = (days + legacy).flatMap { it.foregroundMillis.keys }.toSet() + broader?.second.orEmpty().keys
            val apps = packages.associateWith { pkg ->
                if (pkg == OTHER) Identity("Unassigned", null)
                else try {
                    val info = pm.getApplicationInfo(pkg, 0)
                    Identity(info.loadLabel(pm).toString(), info.loadIcon(pm))
                } catch (_: PackageManager.NameNotFoundException) { Identity(pkg, null) }
            }
            return Report(days, apps, broader, legacy)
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
        tabs.forEach { (n,tab) ->
            tab.isSelected = n == period
            tab.setTextColor(if (tab.isSelected) Color.BLACK else Color.LTGRAY)
            tab.background = if (tab.isSelected) GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(9).toFloat()
            } else null
        }
        label(group(body), "Daily review", 17, true, stretch = true).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setOnClickListener { onReview() }
        }
        if (failed) { label(body, "Usage unavailable"); return }
        val data = report ?: run { label(body,"Reading usage…"); return }
        val days = selectDays(data.days,period)
        if (days.isNotEmpty()) {
            label(group(body), "Analyze on device", 16, true, stretch = true).apply {
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                setOnClickListener { onAnalyze(UsageDigest(days, period)) }
            }
        }
        val old = if (period == 0) emptyList() else selectDays(listOf(data.days.first()) + data.legacy,period)
        if (days.isEmpty()) label(body,"No scored records for this period.")
        else {
            val total = combineDays(days)
            val range = if (days.size == 1) date.format(days.first().start)
                else date.format(days.last().start) + " – " + date.format(days.first().start)
            val coverage = if (period > 1) "  ·  ${days.size} of $period days" else ""
            label(body, range + coverage + if (total.partial) "  ·  Partial data" else "")
            label(body, "Nonessential · ${usageDuration(total.screenMillis)} · ${total.unlocks} unlocks", 16, true)
            label(body, "All use · ${usageDuration(total.rawMillis)} · ${total.rawUnlocks} unlocks", 14)
            rows(total.foregroundMillis,total.firstAfterUnlock,data)
        }
        if (old.isNotEmpty()) {
            val raw = combineDays(old)
            label(body,"Earlier records · All use only · ${old.size} days",15,true)
            label(body,"${usageDuration(raw.rawMillis)} · ${raw.rawUnlocks} unlocks")
            rows(raw.foregroundMillis,emptyMap(),data)
        }
        val extra = data.broader
        if (period == 30 && extra != null && (days.isEmpty() || extra.first < days.last().start)) {
            label(body,"Android estimates since ${date.format(extra.first)}",17,true)
            rows(extra.second,emptyMap(),data)
        }
    }

    private fun rows(times: Map<String,Long>, first: Map<String,Int>, data: Report) {
        for ((pkg,time) in times.entries.sortedByDescending { it.value }) {
            if (time <= 0) continue
            val app = data.apps.getValue(pkg)
            val line = group(body).apply { minimumHeight = dp(54) }
            line.addView(ImageView(ctx).apply { setImageDrawable(app.icon ?: ctx.packageManager.defaultActivityIcon) },
                LinearLayout.LayoutParams(dp(30),dp(30)).apply { marginEnd = dp(12) })
            val count = first[pkg] ?: 0
            label(line, if (count > 0) "× $count" else "", 15, stretch = true)
            label(line, usageDuration(time), 16, true)
            val details = "${app.name}, ${usageDuration(time)}, first nonessential app after $count unlocks"
            line.contentDescription = details
            line.setOnLongClickListener {
                android.widget.Toast.makeText(ctx, details, android.widget.Toast.LENGTH_SHORT).show()
                true
            }
        }
    }
}
