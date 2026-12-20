package app.olauncher.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.olauncher.data.StreakRange
import app.olauncher.data.UnlockEvent
import app.olauncher.data.timelineMinutes
import java.util.Date

internal class UnlockTimelineCard(private val card: LinearLayout) {
    private val ctx = card.context
    private val green = Color.rgb(112, 225, 151)
    private var expanded = false
    private val clock = DateFormat.getTimeFormat(ctx)
    private val timeWidth = (0..23).maxOf { hour ->
        val date = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, hour)
            set(java.util.Calendar.MINUTE, 58)
        }
        text("", 14).paint.measureText(clock.format(date.time))
    }.coerceAtLeast(text("Streak 20",14).paint.measureText("Streak 20")).toInt() + dp(8)

    private fun dp(n: Int) = (n * ctx.resources.displayMetrics.density).toInt()
    private fun text(title: String, size: Int, color: Int = Color.WHITE) = TextView(ctx).apply {
        text = title
        textSize = size.toFloat()
        setTextColor(color)
        gravity = Gravity.CENTER_VERTICAL
    }
    private data class Item(val name: String, val icon: Drawable?)
    private data class Entry(val at: Long, val items: List<Item>, val number: Int? = null) { val streak get() = number != null }

    private val prefs = ctx.getSharedPreferences("boring_trial",0)
    private val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    init {
        val header = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
        }
        header.addView(text("Today’s timeline",19), LinearLayout.LayoutParams(0,-2,1f))
        val indicator = text("",24,Color.LTGRAY)
        header.addView(indicator)
        card.addView(header,-1,-2)
        card.addView(body,-1,-2)
        fun collapse(hidden: Boolean) {
            body.visibility = if (hidden) View.GONE else View.VISIBLE
            indicator.text = if (hidden) "+" else "−"
            header.contentDescription = if (hidden) "Expand today’s timeline" else "Collapse today’s timeline"
        }
        collapse(prefs.getBoolean("timeline_collapsed",false))
        header.setOnClickListener {
            val hidden = body.visibility == View.VISIBLE
            collapse(hidden)
            prefs.edit().putBoolean("timeline_collapsed",hidden).apply()
        }
        status("Reading today’s activity…")
    }

    private fun status(message: String) {
        body.removeAllViews()
        body.addView(text(message, 15, Color.LTGRAY).apply { minimumHeight = dp(48) })
    }

    fun unavailable() = status("Timeline unavailable")

    fun show(unlocks: List<UnlockEvent>, completions: List<StreakRange>, apps: Map<String, UsageCard.Identity>) {
        val entries = unlocks.map { unlock ->
            val items = unlock.appMillis.map { (pkg, duration) ->
                val app = apps[pkg]
                Item("${app?.name ?: pkg} (${timelineMinutes(duration)})", app?.icon)
            }
            Entry(unlock.at, items)
        } + completions.sortedBy { it.end }.mapIndexed { i, range ->
            Entry(range.end, listOf(Item(range.label(clock), null)), i + 1)
        }
        render(entries.sortedByDescending { it.at }, unlocks.size, completions.size)
    }

    private fun render(entries: List<Entry>, unlocks: Int, streaks: Int) {
        body.removeAllViews()
        body.addView(text("Nonessential unlocks  $unlocks     ·     Streaks  $streaks", 14, Color.LTGRAY).apply {
            setPadding(0, 0, 0, dp(10))
        })
        val visible = if (expanded) entries else entries.take(5)
        for ((index, entry) in visible.withIndex()) {
            val time = entry.number?.let { "Streak $it" } ?: clock.format(Date(entry.at))
            val row = LinearLayout(ctx).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(46)
                val names = entry.items.joinToString { it.name }
                contentDescription = if (entry.streak) "$time, $names" else "$time, unlock, $names"
            }
            row.addView(text(time, 14, if (entry.streak) green else Color.LTGRAY), timeWidth, -2)
            row.addView(object : View(ctx) {
                val ink = Paint(Paint.ANTI_ALIAS_FLAG)
                override fun onDraw(canvas: Canvas) {
                    val x = width / 2f
                    val y = height / 2f
                    ink.color = Color.DKGRAY
                    ink.strokeWidth = dp(1).toFloat()
                    if (index > 0) canvas.drawLine(x, 0f, x, y - dp(7), ink)
                    if (index < visible.lastIndex) canvas.drawLine(x, y + dp(7), x, height.toFloat(), ink)
                    ink.color = if (entry.streak) green else Color.WHITE
                    if (entry.streak) canvas.drawRect(x-dp(5), y-dp(5), x+dp(5), y+dp(5), ink)
                    else canvas.drawCircle(x, y, dp(3).toFloat(), ink)
                }
            }, dp(32), -1)
            val stack = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            for (item in entry.items) {
                val line = LinearLayout(ctx).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(38)
                }
                if (item.icon != null) line.addView(ImageView(ctx).apply {
                    setImageDrawable(item.icon.constantState?.newDrawable(resources) ?: item.icon)
                }, LinearLayout.LayoutParams(dp(23), dp(23)).apply { marginEnd = dp(10) })
                line.addView(text(item.name, 16, if (entry.streak) green else Color.WHITE),
                    LinearLayout.LayoutParams(0, -2, 1f))
                stack.addView(line, -1, -2)
            }
            row.addView(stack, LinearLayout.LayoutParams(0, -2, 1f))
            body.addView(row, -1, -2)
        }
        if (entries.size > 5) body.addView(text(if (expanded) "Show less" else "Show all ${entries.size}", 15).apply {
            minimumHeight = dp(48)
            gravity = Gravity.CENTER
            setOnClickListener {
                expanded = !expanded
                render(entries, unlocks, streaks)
            }
        }, -1, -2)
    }
}
