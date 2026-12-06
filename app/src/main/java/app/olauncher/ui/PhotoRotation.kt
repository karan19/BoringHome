package app.olauncher.ui

import android.app.WallpaperManager
import android.content.Context
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.annotation.Keep
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A shuffled pair guarantees that both photos appear, with at most one repeated draw. */
internal fun nextPhoto(pending: Int, draw: () -> Int): Pair<Int, Int> = when (pending) {
    0, 1 -> pending to -1
    else -> draw().let { it to (1 - it) }
}

@Keep
class PhotoRotation(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val context = applicationContext
        val state = context.getSharedPreferences("local_wallpapers", Context.MODE_PRIVATE)
        if (!hasPhotos(context)) return Result.success()
        val manager = WallpaperManager.getInstance(context)
        if (!manager.isWallpaperSupported || !manager.isSetWallpaperAllowed) return Result.success()
        val system = WallpaperManager.FLAG_SYSTEM
        val lock = WallpaperManager.FLAG_LOCK
        return try {
            // A live wallpaper renders the selected asset itself. Never overwrite it with
            // a static bitmap, or take over a user-selected replacement wallpaper.
            val live = manager.wallpaperInfo?.component == ComponentName(context, FocusWallpaper::class.java)
            if (live) {
                val (index, pending) = nextPhoto(state.getInt("pending", -1)) { photos.indices.random() }
                state.edit().putInt("current", index).putInt("pending", pending)
                    .putBoolean("live", true).remove("paused").commit()
                return Result.success()
            }
            if (state.getBoolean("live", false) || state.getBoolean("paused", false)) return Result.success()
            fun changed() = state.contains("system") &&
                (manager.getWallpaperId(system) != state.getInt("system", -1) ||
                    manager.getWallpaperId(lock) != state.getInt("lock", -1))
            if (changed()) {
                state.edit().putBoolean("paused", true).apply()
                return Result.success()
            }
            // The stadium is already active before the first run. Start with the new photo.
            val (index, pending) = if (!state.contains("current")) 1 to 0
                else nextPhoto(state.getInt("pending", -1)) { photos.indices.random() }
            if (index != state.getInt("current", -1)) {
                val source = context.assets.open(photos[index]).use { BitmapFactory.decodeStream(it) }
                    ?: return Result.failure()
                val display = context.resources.displayMetrics
                val aspect = minOf(display.widthPixels, display.heightPixels).toFloat() /
                    maxOf(display.widthPixels, display.heightPixels)
                val width = (source.height * aspect).toInt().coerceIn(1, source.width)
                val margin = source.width - width
                val left = if (index == 0) margin else margin / 2
                val viewport = Bitmap.createBitmap(source, left, 0, width, source.height)
                if (changed()) return Result.success()
                if (manager.setBitmap(viewport, null, false, system or lock) <= 0) return Result.retry()
            }
            state.edit().putInt("current", index).putInt("pending", pending)
                .putInt("system", manager.getWallpaperId(system))
                .putInt("lock", manager.getWallpaperId(lock)).commit()
            Result.success()
        } catch (_: IOException) {
            Result.retry()
        } catch (_: SecurityException) {
            Result.failure()
        }
    }

    companion object {
        internal val photos = listOf("home-background.webp", "home-background-2.webp")
        fun hasPhotos(context: Context): Boolean = try {
            context.assets.list("")?.toList()?.containsAll(photos) == true
        } catch (_: IOException) { false }

        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "personal-photo-rotation", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<PhotoRotation>(1, TimeUnit.HOURS).build()
            )
        }
    }
}
