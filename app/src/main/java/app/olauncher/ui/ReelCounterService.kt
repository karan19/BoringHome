package app.olauncher.ui

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.graphics.Color
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import app.olauncher.R
import app.olauncher.data.ReelTracker
import app.olauncher.data.FeedTracker
import app.olauncher.data.FeedRow
import app.olauncher.data.activePost
import app.olauncher.management.SharedViewLimit
import android.os.SystemClock
import android.widget.Toast

/** Counts Instagram and YouTube Shorts using layout metadata only. */
class ReelCounterService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private val tracker = ReelTracker()
    private val shorts = FeedTracker()
    private val windows by lazy { getSystemService(WindowManager::class.java) }
    private var countView: TextView? = null
    private var shortsVisible = false
    private val feed = FeedTracker()
    private val limit by lazy { SharedViewLimit(this) }
    private var feedVisible = false
    private var watchingFeed = false
    private var watchingReels = false
    private var page: Int? = null
    private var moving = false
    private var missed = 0
    private var queued = false
    private val refresh = Runnable { queued = false; inspect() }
    private fun activeRoot(): AccessibilityNodeInfo? {
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
            !getSystemService(PowerManager::class.java).isInteractive) return null
        return rootInActiveWindow?.takeIf { it.packageName?.toString() in SharedViewLimit.apps }
    }

    private val token = Any()

    override fun onServiceConnected() {
        boundToken = token
        current = this
        limit.reconcile()
        queued = handler.postDelayed(refresh, 200)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.packageName?.toString() == SharedViewLimit.YOUTUBE) {
            if (!queued) queued = handler.postDelayed(refresh, 80)
            return
        }
        if (event.packageName?.toString() != INSTAGRAM) return
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED ||
            event.eventType == AccessibilityEvent.TYPE_VIEW_SELECTED) {
            val source = event.source
            val id = source?.viewIdResourceName.orEmpty().substringAfterLast('/')
            val bounds = Rect()
            source?.getBoundsInScreen(bounds)
            val fullPage = bounds.height() > resources.displayMetrics.heightPixels * .6 &&
                bounds.width() > resources.displayMetrics.widthPixels * .8
            val pager = id in pagers || (fullPage && id.isEmpty() &&
                source?.parent?.viewIdResourceName?.substringAfterLast('/') in pagers)
            if (pager) {
                page = event.fromIndex.takeIf { it >= 0 && it == event.toIndex }
                moving = true
                handler.removeCallbacks(refresh)
                queued = false
            }
        }
        if (!queued) queued = handler.postDelayed(refresh, if (moving) 180 else 100)
    }

    private fun inspect() {
        val root = activeRoot()
        if (root == null) { hide(interrupted = true); return }
        val pkg = root.packageName.toString()
        if (!limit.enabled(pkg) && !(pkg == SharedViewLimit.YOUTUBE && limit.videoEnabled())) {
            hide()
            return
        }
        if (limit.exhausted(pkg)) {
            limit.reconcile()
            exitApp(pkg)
            return
        }
        if (pkg == SharedViewLimit.YOUTUBE) {
            inspectYouTube(root)
            return
        }
        if (shortsVisible) hide(interrupted = true)
        fun visible(id: String) = root.findAccessibilityNodeInfosByViewId("$INSTAGRAM:id/$id")
            .firstOrNull { it.isVisibleToUser }
        val pager = pagers.firstNotNullOfOrNull(::visible)
        val viewed = if (pager != null) {
            watchingReels = true
            feedVisible = false
            watchingFeed = false
            feed.leave()
            val marker = controls.firstNotNullOfOrNull(::visible)
            tracker.visible(page, marker?.hashCode(), moving)
        } else {
            val card = feedCard(root)
            if (card == null && !watchingFeed) {
                if ((watchingReels || feedVisible) && missed++ == 0) queued = handler.postDelayed(refresh, 220)
                else hide(interrupted = true)
                return
            }
            watchingReels = false
            tracker.leave()
            feedVisible = true
            val settled = feed.observe(card, SystemClock.uptimeMillis())
            queued = handler.postDelayed(refresh, if (feed.pending) 260 else 320)
            settled
        }
        missed = 0
        if (viewed && limit.record(INSTAGRAM)) {
            exitApp(INSTAGRAM)
            return
        }
        showCount(INSTAGRAM)
        // Events are filtered to these two apps. Check for leaving Reels even
        // when the next foreground app sends us no accessibility events.
        if (watchingReels && !queued) queued = handler.postDelayed(refresh, 400)
        moving = false
        page = null
    }

    private fun inspectYouTube(root: AccessibilityNodeInfo) {
        if (watchingReels || feedVisible) hide(interrupted = true)
        fun nodes(name: String) = root.findAccessibilityNodeInfosByViewId("${SharedViewLimit.YOUTUBE}:id/$name")
        val bounds = Rect()
        val viewer = nodes("reel_recycler").firstOrNull { it.isVisibleToUser }
        viewer?.getBoundsInScreen(bounds)
        if (viewer == null || bounds.isEmpty) {
            hide(interrupted = true)
            return
        }
        val now = SystemClock.uptimeMillis()
        val centre = bounds.centerY()
        // Off-screen preloaded pages must never spend another view.
        val page = nodes("reel_player_page_container").firstOrNull {
            val rect = Rect()
            it.getBoundsInScreen(rect)
            it.isVisibleToUser && rect.contains(bounds.centerX(), centre) && rect.height() >= bounds.height() * .7
        }
        shortsVisible = true
        if (!limit.enabled(SharedViewLimit.YOUTUBE)) {
            queued = handler.postDelayed(refresh, 300)
            return
        }
        if (shorts.observe(page?.hashCode(), now) && limit.record(SharedViewLimit.YOUTUBE)) {
            exitApp(SharedViewLimit.YOUTUBE)
            return
        }
        showCount(SharedViewLimit.YOUTUBE)
        queued = handler.postDelayed(refresh, if (shorts.pending) 260 else 180)
    }

    // sticky_header_list wraps the entire timeline. Its inner list owns the actual
    // posts. A carousel is one row even when its active slide changes.
    private fun feedCard(root: AccessibilityNodeInfo): Int? {
        watchingFeed = false
        val list = root.findAccessibilityNodeInfosByViewId("android:id/list").firstOrNull {
            it.isVisibleToUser && it.parent?.viewIdResourceName == "$INSTAGRAM:id/refreshable_container" &&
                it.parent?.parent?.viewIdResourceName == "$INSTAGRAM:id/sticky_header_list"
        } ?: return null
        watchingFeed = true
        val viewport = Rect()
        list.getBoundsInScreen(viewport)
        val cards = mutableListOf<FeedRow>()
        for (i in 0 until list.childCount) {
            val row = list.getChild(i) ?: continue
            val rect = Rect()
            row.getBoundsInScreen(rect)
            if (!row.isVisibleToUser || !rect.intersect(viewport) ||
                rect.width() < viewport.width() * .65 || rect.height() < viewport.height() * .18) continue
            if (!hasMedia(row, 0)) continue
            cards.add(FeedRow(row.hashCode(), rect.top, rect.bottom))
        }
        return activePost(cards, viewport.centerY())
    }

    private fun hasMedia(node: AccessibilityNodeInfo, depth: Int): Boolean {
        val name = node.viewIdResourceName?.substringAfterLast('/')
        if (name in feedMedia) return true
        if (depth >= 4 || name == "reels_tray_container" || name == "row_feed_view_group_buttons") return false
        for (i in 0 until minOf(node.childCount, 12)) {
            val child = node.getChild(i) ?: continue
            if (hasMedia(child, depth + 1)) return true
        }
        return false
    }

    private fun showCount(pkg: String) {
        val label = getString(R.string.reel_count, limit.count(pkg), limit.maximum(pkg))
        countView?.let {
            if (it.text != label) it.text = label
            return
        }
        val density = resources.displayMetrics.density
        val view = TextView(this).apply {
            text = label
            textSize = 16f
            setTextColor(Color.WHITE)
            setShadowLayer(3 * density, 0f, density, Color.BLACK)
            setPadding((5 * density).toInt(), 0, (5 * density).toInt(), (4 * density).toInt())
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (52 * density).toInt()
            title = "Boring Home view count"
        }
        try {
            windows.addView(view, params)
            countView = view
        } catch (_: WindowManager.BadTokenException) {
            // Retry on the next inspection without interrupting enforcement.
        }
    }

    private fun exitApp(pkg: String) {
        hide()
        performGlobalAction(GLOBAL_ACTION_HOME)
        val message = if (pkg == INSTAGRAM) R.string.instagram_closed else R.string.youtube_closed
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun hide(interrupted: Boolean = false) {
        handler.removeCallbacksAndMessages(null)
        watchingReels = false
        countView?.let { windows.removeView(it) }
        countView = null
        shortsVisible = false
        if (interrupted) shorts.observe(null, 0) else shorts.leave()
        queued = false
        missed = 0
        page = null
        moving = false
        feedVisible = false
        watchingFeed = false
        if (interrupted) tracker.pause() else tracker.leave()
        if (interrupted) feed.observe(null, 0) else feed.leave()
    }

    override fun dump(fd: java.io.FileDescriptor, writer: java.io.PrintWriter, args: Array<out String>) {
        if ("review-status" in args) {
            writer.println(app.olauncher.data.ReviewStore(applicationContext).diagnostics())
            return
        }
        writer.println("Counter Instagram=${limit.count(INSTAGRAM)}/${limit.maximum(INSTAGRAM)} " +
            "YouTube=${limit.count(SharedViewLimit.YOUTUBE)}/${limit.maximum(SharedViewLimit.YOUTUBE)} " +
            "feed=$feedVisible reels=$watchingReels shorts=$shortsVisible display=${countView?.text}")
    }

    override fun onInterrupt() = hide()
    private fun disconnect() {
        if (boundToken === token) {
            boundToken = null
            current = null
            limit.reconcile()
        }
        hide()
    }

    override fun onUnbind(intent: Intent): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    companion object {
        // All components share the launcher process. An enabled switch alone does
        // not prove Android has successfully bound the accessibility service.
        @Volatile private var boundToken: Any? = null
        internal val connected get() = boundToken != null
        private var current: ReelCounterService? = null
        internal fun showingShorts(): Boolean {
            val service = current ?: return false
            val root = service.activeRoot() ?: return service.shortsVisible
            if (root.packageName.toString() != SharedViewLimit.YOUTUBE) return false
            return root.findAccessibilityNodeInfosByViewId("${SharedViewLimit.YOUTUBE}:id/reel_recycler")
                .any { it.isVisibleToUser }
        }
        private const val INSTAGRAM = SharedViewLimit.PACKAGE
        private val feedMedia = setOf("media_group", "row_feed_photo_imageview", "video_container",
            "carousel_media_group", "carousel_video_media_group", "carousel_viewpager", "row_feed_profile_header")
        private val pagers = listOf("clips_viewer_view_pager", "clips_viewer_pager", "clips_viewer_recycler_view")
        private val controls = listOf("clips_media_component", "clips_item_overlay_component", "clips_viewer_video_layout")
        fun enabled(ctx: Context) = ctx.getSystemService(AccessibilityManager::class.java)
            .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any {
                ComponentName.unflattenFromString(it.id) == ComponentName(ctx, ReelCounterService::class.java)
            }
    }
}
