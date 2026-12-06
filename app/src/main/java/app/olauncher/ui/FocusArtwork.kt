package app.olauncher.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import app.olauncher.R
import app.olauncher.data.FocusSession
import app.olauncher.data.FocusStore
import app.olauncher.data.TrackingStatus
import kotlin.math.min

/** Renders confirmed locked minutes on the system lock wallpaper. */
internal class FocusArtwork(private val context: Context) {
    private val res = context.resources
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    var filled = 0
        private set
    var caption = ""
        private set

    fun read(store: FocusStore) {
        val session = runCatching { store.current() }.getOrNull()
        if (session != null) filled = session.filledSquares
        caption = when {
            session == null -> res.getString(R.string.trial_tracking_unavailable)
            !store.monitoringEnabled -> res.getString(R.string.focus_tracking_paused)
            store.status != TrackingStatus.READY -> res.getString(R.string.trial_tracking_unavailable)
            else -> ""
        }
    }

    fun draw(canvas: Canvas, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        // Reserve the upper clock band and the lower Samsung unlock/charging area.
        val top = height * .19f
        val bottom = height * .60f
        val columns = if (width > height) 15 else 10
        val rows = FocusSession.GRID_MINUTES / columns
        val pitch = min(width * .86f / columns, (bottom - top) / rows)
        val side = pitch * .82f
        val left = (width - columns * pitch + pitch - side) / 2
        val gridTop = (bottom + top - rows * pitch + pitch - side) / 2
        paint.color = Color.WHITE
        val finish = FocusSession.GRID_MINUTES - 1
        for (i in 0..finish) {
            if (i >= filled && i != finish) continue
            val x = left + (i % columns) * pitch
            val y = gridTop + (i / columns) * pitch
            val earned = i < filled
            // A fine edge keeps each square visible against stadium lights.
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = (side * .07f).coerceAtLeast(2f)
            paint.color = 0x99000000.toInt()
            canvas.drawRect(x, y, x + side, y + side, paint)
            if (!earned) {
                paint.style = Paint.Style.FILL
                paint.color = 0x88000000.toInt()
                canvas.drawRect(x, y, x + side, y + side, paint)
            }
            paint.style = if (earned) Paint.Style.FILL else Paint.Style.STROKE
            paint.strokeWidth = (side * .035f).coerceAtLeast(1f)
            paint.color = if (earned) Color.WHITE else Color.LTGRAY
            canvas.drawRect(x, y, x + side, y + side, paint)
            paint.style = Paint.Style.FILL
            if (i == filled - 1 || i == finish) {
                paint.color = if (earned) Color.BLACK else Color.LTGRAY
                paint.textAlign = Paint.Align.CENTER
                paint.textSize = side * .43f
                val baseline = y + (side - paint.ascent() - paint.descent()) / 2
                canvas.drawText((i + 1).toString(), x + side / 2, baseline, paint)
            }
        }
        if (caption.isEmpty()) return
        paint.color = Color.LTGRAY
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 17f, res.displayMetrics)
        val measured = paint.measureText(caption)
        if (measured > width * .92f) paint.textSize *= width * .92f / measured
        canvas.drawText(caption, width / 2f, height * .64f, paint)
    }
}
