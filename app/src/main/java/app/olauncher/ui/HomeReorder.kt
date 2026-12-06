package app.olauncher.ui

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import app.olauncher.R
import kotlin.math.abs

internal fun <T> List<T>.moved(from: Int, to: Int): List<T> =
    toMutableList().apply { add(to, removeAt(from)) }

/** Each section owns its movable rows. Headers and launcher controls never become targets. */
internal class HomeReorder(
    private val scroll: ScrollView,
    private val count: Int,
    private val move: (Int, Int) -> Unit
) {
    private val rows = mutableListOf<TextView>()
    private val slop = ViewConfiguration.get(scroll.context).scaledTouchSlop
    private val density = scroll.resources.displayMetrics.density
    private val location = IntArray(2)
    private var held: TextView? = null
    private var downY = 0f
    private var fingerY = 0f
    private var startScroll = 0
    private var dragging = false
    private var target = 0

    private val autoScroll = object : Runnable {
        override fun run() {
            if (held == null || !dragging || !scroll.isAttachedToWindow) return
            scroll.getLocationOnScreen(location)
            val y = fingerY - location[1]
            val edge = 48 * density
            val direction = when {
                y < edge -> -1
                y > scroll.height - edge -> 1
                else -> return
            }
            if (scroll.canScrollVertically(direction)) {
                scroll.scrollBy(0, direction * (8 * density).toInt())
                preview()
                scroll.postOnAnimation(this)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun bind(row: TextView, occupied: Boolean, choose: () -> Unit) {
        val index = rows.size
        rows.add(row)
        if (!occupied) return
        if (index > 0) ViewCompat.addAccessibilityAction(row, row.context.getString(R.string.home_move_up)) { _, _ ->
            move(index, index - 1)
            true
        }
        if (index < count - 1) ViewCompat.addAccessibilityAction(row, row.context.getString(R.string.home_move_down)) { _, _ ->
            move(index, index + 1)
            true
        }
        row.setOnLongClickListener {
            if (!row.isPressed || !row.isInTouchMode) {
                choose()
            } else {
                held = row
                target = index
                startScroll = scroll.scrollY
                row.parent.requestDisallowInterceptTouchEvent(true)
                row.translationZ = 8 * density
                row.setTextColor(0xff000000.toInt())
                row.setBackgroundColor(0xffffffff.toInt())
            }
            true
        }
        val background = row.background
        val colors = row.textColors
        row.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) downY = event.rawY
            if (held !== row) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    fingerY = event.rawY
                    if (abs(fingerY - downY) > slop) dragging = true
                    if (dragging) {
                        preview()
                        scroll.removeCallbacks(autoScroll)
                        scroll.postOnAnimation(autoScroll)
                    }
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> {
                    scroll.removeCallbacks(autoScroll)
                    row.parent.requestDisallowInterceptTouchEvent(false)
                    row.translationZ = 0f
                    row.background = background
                    row.setTextColor(colors)
                    rows.forEach { it.animate().cancel(); it.translationY = 0f }
                    held = null
                    val moved = dragging
                    dragging = false
                    if (event.actionMasked == MotionEvent.ACTION_UP && row.isAttachedToWindow) {
                        if (!moved) choose() else if (index != target) move(index, target)
                    }
                }
            }
            // Let TextView finish its long press and clear the pressed state.
            false
        }
    }

    private fun preview() {
        val row = held ?: return
        val source = rows.indexOf(row)
        val dy = fingerY - downY + scroll.scrollY - startScroll
        row.translationY = dy.coerceIn((rows.first().top - row.top).toFloat(),
            (rows.last().bottom - row.bottom).toFloat())
        val center = row.top + row.translationY + row.height / 2f
        val next = rows.indices.minByOrNull { abs(rows[it].top + rows[it].height / 2f - center) } ?: return
        if (next == target) return
        target = next
        rows.forEachIndexed { i, other ->
            if (i != source) {
                val shift = when {
                    i > source && i <= target -> -row.height
                    i < source && i >= target -> row.height
                    else -> 0
                }
                other.animate().translationY(shift.toFloat()).setDuration(110).start()
            }
        }
    }
}
