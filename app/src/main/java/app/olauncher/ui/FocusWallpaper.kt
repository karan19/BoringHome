package app.olauncher.ui

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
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
        private val state = getSharedPreferences("local_wallpapers", MODE_PRIVATE)
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private var artwork = FocusArtwork(this@FocusWallpaper)
        private var visible = false
        private var photo: Bitmap? = null
        private var index = -1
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
        private val changes = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "current") drawFrame()
        }
        private val events = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (visible) refresh()
            }
        }

        override fun onCreate(holder: SurfaceHolder) {
            super.onCreate(holder)
            state.registerOnSharedPreferenceChangeListener(changes)
            ContextCompat.registerReceiver(this@FocusWallpaper, events, IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }, ContextCompat.RECEIVER_NOT_EXPORTED)
            if (!isPreview && PhotoRotation.hasPhotos(this@FocusWallpaper)) {
                state.edit().putBoolean("live", true).apply()
                PhotoRotation.schedule(this@FocusWallpaper)
            }
        }

        override fun onVisibilityChanged(visible: Boolean) {
            this.visible = visible
            refresh()
        }

        private fun refresh() {
            handler.removeCallbacks(checkUnlock)
            handler.removeCallbacks(settled)
            if (!visible) return
            artwork = FocusArtwork(this@FocusWallpaper)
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
            val selected = state.getInt("current", 0).coerceIn(PhotoRotation.photos.indices)
            if (selected != index) {
                index = selected
                photo = try {
                    assets.open(PhotoRotation.photos[index]).use { BitmapFactory.decodeStream(it) }
                } catch (_: java.io.IOException) { null }
            }
            val canvas = surfaceHolder.lockCanvas() ?: return
            try {
                val w = canvas.width.toFloat()
                val h = canvas.height.toFloat()
                canvas.drawColor(Color.BLACK)
                photo?.let { image ->
                    val scale = maxOf(w / image.width, h / image.height)
                    val x = (w - image.width * scale) * if (index == 0) 1f else .5f
                    val y = (h - image.height * scale) / 2
                    canvas.drawBitmap(image, null, RectF(x, y, x + image.width * scale, h - y), paint)
                }
                handler.removeCallbacks(checkUnlock)
                if (isPreview || keyguard.isKeyguardLocked) {
                    artwork.draw(canvas, canvas.width, canvas.height)
                    if (!isPreview) handler.postDelayed(checkUnlock, 350)
                }
            } finally { surfaceHolder.unlockCanvasAndPost(canvas) }
        }

        override fun onDestroy() {
            visible = false
            handler.removeCallbacks(checkUnlock)
            handler.removeCallbacks(settled)
            state.unregisterOnSharedPreferenceChangeListener(changes)
            unregisterReceiver(events)
            photo = null
            super.onDestroy()
        }
    }
}
