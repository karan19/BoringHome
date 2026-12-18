package app.olauncher.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import app.olauncher.R
import app.olauncher.data.BreakRead
import app.olauncher.data.BreakReads
import app.olauncher.data.FocusGrid
import app.olauncher.data.FocusSession
import app.olauncher.data.FocusStore
import app.olauncher.data.TrackingStatus
import kotlin.math.min

/** Renders confirmed locked minutes on the system lock wallpaper. */
internal class FocusArtwork(context: Context) {
    private val res = context.resources
    private val app = context.applicationContext
    private var reads = emptyList<BreakRead>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    var grid = FocusGrid(0)
    private val colors = intArrayOf(Color.LTGRAY, Color.WHITE, 0xFFBCFFBC.toInt(), 0xFF66FF66.toInt(), 0xFF00FF00.toInt())
    var caption = ""
        private set

    fun read(store: FocusStore) {
        val session = runCatching { store.current() }.getOrNull()
        if (session != null) showSession(session)
        caption = when {
            session == null -> res.getString(R.string.trial_tracking_unavailable)
            !store.monitoringEnabled -> res.getString(R.string.focus_tracking_paused)
            store.status != TrackingStatus.READY -> res.getString(R.string.trial_tracking_unavailable)
            else -> ""
        }
    }

    fun showSession(session: FocusSession) {
        grid = session.grid
        reads = if (session.earnedMillis >= FocusSession.BLOCK_MILLIS)
            BreakReads.cards(app, session.gridSeed, session.earnedMillis) else emptyList()
    }

    fun markDisplayed() {
        if (caption.isEmpty()) reads.lastOrNull()?.let { BreakReads.displayed(app, it) }
    }

    private fun drawRead(canvas: Canvas, width: Int, top: Float, end: Float) {
        val card = reads.lastOrNull() ?: return
        val band = end - top
        val center = width / 2f
        paint.style = Paint.Style.FILL
        paint.textAlign = Paint.Align.CENTER
        paint.color = Color.LTGRAY
        paint.textSize = min(width * .029f, band * .18f)
        val prefix = if (reads.size > 1) "${reads.size} streaks  ·  " else ""
        canvas.drawText(prefix + card.credit(), center, top + band * .18f, paint)
        val textPaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = min(width * .036f, band * .23f)
        }
        val layout = android.text.StaticLayout.Builder.obtain(card.title, 0, card.title.length,
            textPaint, (width * .91f).toInt()).setIncludePad(false)
            .setAlignment(android.text.Layout.Alignment.ALIGN_CENTER)
            .setMaxLines(3).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
        canvas.save()
        canvas.translate(center - layout.width / 2f, top + band * .25f)
        canvas.scale(1f, min(1f, band * .75f / layout.height))
        layout.draw(canvas)
        canvas.restore()
    }

    fun draw(canvas: Canvas, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        // Keep the grid and any status caption above the fingerprint prompt.
        val top = height * .255f
        val bottom = top + height * (if (reads.isEmpty()) .40f else .355f)
        drawGrid(canvas, width, top, bottom, grid)
        if (caption.isEmpty()) {
            drawRead(canvas, width, bottom + height * .008f, height * .708f)
            return
        }
        paint.color = Color.LTGRAY
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 17f, res.displayMetrics)
        val measured = paint.measureText(caption)
        if (measured > width * .92f) paint.textSize *= width * .92f / measured
        canvas.drawText(caption, width / 2f, bottom + height * .055f, paint)
    }

    fun drawGrid(canvas: Canvas, width: Int, top: Float, bottom: Float, grid: FocusGrid) {
        val columns = 5
        val rows = (FocusSession.GRID_MINUTES + columns - 1) / columns
        // Spread the columns independently so ten rows still fit below the clock.
        val rowPitch = min(width * .86f / columns, (bottom - top) / rows)
        val side = rowPitch * .84f
        val columnPitch = ((width * .58f - side) / (columns - 1)).coerceIn(rowPitch, rowPitch * 1.45f)
        val left = (width - (columns - 1) * columnPitch - side) / 2
        val gridTop = (bottom + top - (rows - 1) * rowPitch - side) / 2
        paint.color = Color.WHITE
        val finish = FocusSession.GRID_MINUTES - 1
        for (i in 0..finish) {
            val shade = grid.shadeAt(i)
            if (shade == 0 && i != finish) continue
            val x = left + (i % columns) * columnPitch
            val y = gridTop + (i / columns) * rowPitch
            val earned = shade > 0
            // A fine edge keeps each square visible on the lock screen.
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
            paint.color = colors[shade]
            canvas.drawRect(x, y, x + side, y + side, paint)
            paint.style = Paint.Style.FILL
            grid.labelAt(i)?.let { minute ->
                paint.color = if (earned) Color.BLACK else Color.LTGRAY
                paint.textAlign = Paint.Align.CENTER
                paint.textSize = side * .43f
                val baseline = y + (side - paint.ascent() - paint.descent()) / 2
                canvas.drawText(minute.toString(), x + side / 2, baseline, paint)
            }
        }
    }
}
