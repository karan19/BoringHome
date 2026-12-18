package app.olauncher.ui

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import androidx.core.content.ContextCompat
import app.olauncher.data.FocusStore

/** One shared wallpaper, with the away counter visible only on the locked display. */
class FocusWallpaper : WallpaperService() {
    override fun onCreateEngine(): Engine = object : Engine() {
        private val handler = Handler(Looper.getMainLooper())
        private val keyguard = getSystemService(KeyguardManager::class.java)
        private val store = FocusStore(this@FocusWallpaper)
        private val artwork = FocusArtwork(this@FocusWallpaper)
        private var visible = false
        // Some keyguard dismissals leave the same wallpaper surface visible and skip
        // USER_PRESENT. Watch only while the grid is on screen, without waking the device.
        private val checkUnlock = object : Runnable {
            override fun run() {
                if (!visible || isPreview) return
                if (keyguard.isKeyguardLocked) handler.postDelayed(this, 350)
                else drawFrame()
            }
        }
        private val settled = Runnable {
            if (visible) {
                if (keyguard.isKeyguardLocked && !isPreview) artwork.read(store)
                drawFrame()
            }
        }
        private val events = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (visible) refresh()
            }
        }

        override fun onCreate(holder: SurfaceHolder) {
            super.onCreate(holder)
            ContextCompat.registerReceiver(this@FocusWallpaper, events, IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }, ContextCompat.RECEIVER_NOT_EXPORTED)
        }

        override fun onVisibilityChanged(visible: Boolean) {
            this.visible = visible
            refresh()
        }

        private fun refresh() {
            handler.removeCallbacks(checkUnlock)
            handler.removeCallbacks(settled)
            if (!visible) return
            if (isPreview || keyguard.isKeyguardLocked) artwork.showSession(store.savedSession())
            drawFrame()
            // Wait for Android to publish the screen and keyguard events before counting.
            if (!isPreview) handler.postDelayed(settled, 1500)
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            drawFrame()
        }

        private fun drawFrame() {
            if (!visible || !surfaceHolder.surface.isValid) return
            val canvas = surfaceHolder.lockCanvas() ?: return
            try {
                canvas.drawColor(Color.BLACK)
                val showFocus = isPreview || keyguard.isKeyguardLocked
                handler.removeCallbacks(checkUnlock)
                if (showFocus) {
                    artwork.draw(canvas, canvas.width, canvas.height)
                    if (!isPreview) handler.postDelayed(checkUnlock, 350)
                }
            } finally { surfaceHolder.unlockCanvasAndPost(canvas) }
            if (!isPreview && keyguard.isKeyguardLocked &&
                getSystemService(android.os.PowerManager::class.java).isInteractive) artwork.markDisplayed()
        }

        override fun onDestroy() {
            visible = false
            handler.removeCallbacks(checkUnlock)
            handler.removeCallbacks(settled)
            unregisterReceiver(events)
            super.onDestroy()
        }
    }
}
