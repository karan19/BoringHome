package app.olauncher.ui

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.ScrollView
import android.view.View
import androidx.core.view.ViewCompat
import app.olauncher.R
import kotlin.math.abs

internal fun <T> List<T>.moved(from: Int, to: Int): List<T> =
    toMutableList().apply { add(to, removeAt(from)) }

internal fun overflowSlot(slots: List<String?>, extra: String?): Int? {
    if (extra == null || extra in slots) return null
    return slots.indexOf(null).takeIf { it >= 0 }
}

internal fun shiftedIndex(index: Int, source: Int, target: Int) = when {
    index == source -> target
    index > source && index <= target -> index - 1
    index < source && index >= target -> index + 1
    else -> index
}

/** Each section owns its movable tiles. Headers and launcher controls never become targets. */
internal class HomeReorder(
    private val scroll: ScrollView,
    private val count: Int,
    private val canGroup: (Int, Int) -> Boolean = { _, _ -> false },
    private val group: (Int, Int) -> Unit = { _, _ -> },
    private val outside: ((Int, Float, Float) -> Boolean)? = null,
    private val endOutside: (Int?) -> Unit = {},
    private val move: (Int, Int) -> Unit
) {
    private val rows = mutableListOf<View>()
    private val slop = ViewConfiguration.get(scroll.context).scaledTouchSlop
    private val density = scroll.resources.displayMetrics.density
    private val location = IntArray(2)
    private var held: View? = null
    private var downX = 0f
    private var fingerX = 0f
    private var downY = 0f
    private var fingerY = 0f
    private var startScroll = 0
    private var dragging = false
    private var target = 0
    private var grouping = false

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
    fun bind(row: View, occupied: Boolean, choose: () -> Unit) {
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
        var pointerDown = false
        row.setOnLongClickListener {
            if (!row.isPressed || !pointerDown) {
                choose()
            } else {
                held = row
                target = index
                startScroll = scroll.scrollY
                row.parent.requestDisallowInterceptTouchEvent(true)
                grouping = false
                row.translationZ = 8 * density
                row.alpha = .68f
            }
            true
        }
        row.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                pointerDown = true
                downY = event.rawY
                downX = event.rawX
            }
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL ||
                event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) pointerDown = false
            if (held !== row) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    fingerX = event.rawX
                    fingerY = event.rawY
                    if (abs(fingerX - downX) > slop || abs(fingerY - downY) > slop) dragging = true
                    if (dragging) {
                        scroll.removeCallbacks(autoScroll)
                        if (outside?.invoke(index, fingerX, fingerY) != true) {
                            preview()
                            scroll.postOnAnimation(autoScroll)
                        }
                    }
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> {
                    val exiting = dragging && event.actionMasked == MotionEvent.ACTION_UP &&
                        outside?.invoke(index, event.rawX, event.rawY) == true
                    scroll.removeCallbacks(autoScroll)
                    row.parent.requestDisallowInterceptTouchEvent(false)
                    row.translationZ = 0f
                    row.alpha = 1f
                    rows.forEach { it.animate().cancel(); it.translationX = 0f; it.translationY = 0f; it.scaleX = 1f; it.scaleY = 1f }
                    held = null
                    val moved = dragging
                    dragging = false
                    if (exiting && row.isAttachedToWindow) endOutside(index)
                    else if (outside != null) endOutside(null)
                    if (!exiting && event.actionMasked == MotionEvent.ACTION_UP && row.isAttachedToWindow) {
                        if (!moved) choose()
                        else if (grouping) group(index, target)
                        else if (index != target) move(index, target)
                    }
                }
            }
            // Let View finish its long press and clear the pressed state.
            false
        }
    }

    private fun preview() {
        val row = held ?: return
        val source = rows.indexOf(row)
        val dy = fingerY - downY + scroll.scrollY - startScroll
        row.translationY = dy.coerceIn((rows.first().top - row.top).toFloat(),
            (rows.last().bottom - row.bottom).toFloat())
        row.translationX = (fingerX - downX).coerceIn(
            (rows.minOf { it.left } - row.left).toFloat(), (rows.maxOf { it.right } - row.right).toFloat())
        val cx = row.left + row.translationX + row.width / 2f
        val cy = row.top + row.translationY + row.height / 2f
        val next = rows.indices.minByOrNull {
            val dx = rows[it].left + rows[it].width / 2f - cx
            val dyToCell = rows[it].top + rows[it].height / 2f - cy
            dx * dx + dyToCell * dyToCell
        } ?: return
        val dest = rows[next]
        val centered = source != next && canGroup(source, next) &&
            abs(row.left + row.width / 2f + fingerX - downX - dest.left - dest.width / 2f) < dest.width * .29f &&
            abs(row.top + row.height / 2f + dy - dest.top - dest.height / 2f) < dest.height * .29f
        if (next == target && centered == grouping) return
        grouping = centered
        target = next
        rows.forEachIndexed { i, other ->
            if (i != source) {
                val cell = if (grouping) other else rows[shiftedIndex(i,source,target)]
                val scale = if (grouping && i == target) 1.22f else 1f
                other.animate().scaleX(scale).scaleY(scale).translationX((cell.left - other.left).toFloat())
                    .translationY((cell.top - other.top).toFloat()).setDuration(110).start()
            }
        }
    }
}
