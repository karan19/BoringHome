package app.olauncher.ui

import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import app.olauncher.data.FocusStore

/** The system hosts this optional backdrop when another app was open at lock time. */
class FocusWallpaper : WallpaperService() {
    override fun onCreateEngine(): Engine = object : Engine() {
        private val handler = Handler(Looper.getMainLooper())
        private var artwork = FocusArtwork(this@FocusWallpaper)
        private val store = FocusStore(this@FocusWallpaper)
        private val settled = Runnable {
            if (visible) {
                artwork.read(store)
                drawFrame()
            }
        }
        private var visible = false

        override fun onVisibilityChanged(visible: Boolean) {
            this.visible = visible
            handler.removeCallbacks(settled)
            if (visible) {
                // Android can publish the unlock event after the visibility callback.
                // Show the target immediately and wait to display verified session minutes.
                artwork = FocusArtwork(this@FocusWallpaper)
                drawFrame()
                handler.postDelayed(settled, 1500)
            }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            drawFrame()
        }

        private fun drawFrame() {
            if (!visible || !surfaceHolder.surface.isValid) return
            val canvas = surfaceHolder.lockCanvas() ?: return
            try {
                val frame = surfaceHolder.surfaceFrame
                artwork.draw(canvas, frame.width(), frame.height())
            } finally { surfaceHolder.unlockCanvasAndPost(canvas) }
        }

        override fun onDestroy() {
            handler.removeCallbacks(settled)
            super.onDestroy()
        }
    }
}
