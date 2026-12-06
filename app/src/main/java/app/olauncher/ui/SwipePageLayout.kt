package app.olauncher.ui

import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.LinearLayout
import kotlin.math.abs

/** Let children own taps and vertical scrolling. Claim deliberate page swipes only. */
internal class SwipePageLayout(context: Context) : LinearLayout(context) {
    var canSwipe: (right: Boolean) -> Boolean = { false }
    var changePage: (right: Boolean) -> Unit = {}

    fun showHomePhoto(home: Boolean) {
        if (home && PhotoRotation.hasPhotos(context)) background = null
        else setBackgroundColor(android.graphics.Color.BLACK)
    }

    private var startX = 0f
    private var startY = 0f
    private var horizontal = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val threshold = 56 * resources.displayMetrics.density

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.x
                startY = event.y
                horizontal = false
            }
            MotionEvent.ACTION_MOVE -> {
                val travel = event.x - startX
                horizontal = canSwipe(travel > 0) && abs(travel) > slop && abs(travel) > 2 * abs(event.y - startY)
                if (horizontal) return true
            }
        }
        return super.onInterceptTouchEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!canSwipe(true) && !canSwipe(false)) return super.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            val travel = event.x - startX
            if (canSwipe(travel > 0) && abs(travel) >= threshold && abs(travel) > 2 * abs(event.y - startY)) changePage(travel > 0)
            else if (!horizontal) performClick()
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()
}
