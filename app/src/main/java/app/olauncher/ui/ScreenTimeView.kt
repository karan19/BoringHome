package app.olauncher.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.view.View
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.graphics.ColorUtils
import app.olauncher.R
import app.olauncher.data.ScreenTimeGoal
import kotlin.math.sin
import kotlin.math.sqrt

internal class ScreenTimeView(context: Context) : AppCompatTextView(context) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val glass = Path().apply {
        moveTo(-10f, -13f)
        cubicTo(-10f, -5f, -1.3f, -3f, -1.3f, 0f)
        cubicTo(-1.3f, 3f, -10f, 5f, -10f, 13f)
        lineTo(10f, 13f)
        cubicTo(10f, 5f, 1.3f, 3f, 1.3f, 0f)
        cubicTo(1.3f, -3f, 10f, -5f, 10f, -13f)
        close()
    }
    private val sand = LinearGradient(0f, -12f, 0f, 13f,
        intArrayOf(0xFFFFB333.toInt(), 0xFFFFED99.toInt(), 0xFFFF4B15.toInt()), null, Shader.TileMode.CLAMP)
    private val glow = RadialGradient(0f, 5f, 17f, 0x88FF4800.toInt(), 0x00FF2300, Shader.TileMode.CLAMP)
    private val slot = (42 * resources.displayMetrics.density).toInt()
    private var burning = false

    fun showUnlocks(count: Int) {
        text = count.toString()
        contentDescription = resources.getString(R.string.trial_unlock_target, count, ScreenTimeGoal.UNLOCKS)
        setTextColor(warningColor(ScreenTimeGoal.heat(count, ScreenTimeGoal.UNLOCKS)))
    }

    private fun warningColor(heat: Float) =
        ColorUtils.blendARGB(Color.WHITE, Color.rgb(255, 56, 49), heat * heat)

    fun showMinutes(minutes: Int, millis: Long) {
        text = if (millis in 1L..59999L) app.olauncher.data.usageDuration(millis) else resources.getString(R.string.trial_minutes_value, minutes)
        contentDescription = resources.getString(R.string.trial_screen_target, minutes, ScreenTimeGoal.MINUTES)
        burning = ScreenTimeGoal.burning(minutes)
        val heat = ScreenTimeGoal.heat(minutes)
        setTextColor(warningColor(heat))
        setPadding(0, paddingTop, if (burning) slot else 0, paddingBottom)
        setShadowLayer(if (burning) 4 * resources.displayMetrics.density else 0f, 0f, 0f, Color.RED)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!burning) return
        val moving = Build.VERSION.SDK_INT >= 26 && ValueAnimator.areAnimatorsEnabled()
        val cycle = if (moving) (SystemClock.uptimeMillis() % 5000) / 5000f else .42f
        val scale = resources.displayMetrics.density
        val center = (width - slot + (layout?.getLineWidth(0) ?: 0f)) / 2 + slot / 2f
        canvas.save()
        canvas.translate(center, height - 20 * scale)
        canvas.scale(scale, scale)
        drawHourglass(canvas, cycle)
        canvas.restore()
        if (moving && isShown && windowVisibility == View.VISIBLE && hasWindowFocus())
            postInvalidateDelayed(40L)
    }

    private fun drawHourglass(canvas: Canvas, cycle: Float) {
        val drained = (cycle / .87f).coerceAtMost(1f)
        val flip = ((cycle - .87f) / .13f).coerceIn(0f, 1f)
        canvas.rotate(180 * flip * flip * (3 - 2 * flip))
        ink.style = Paint.Style.FILL
        ink.color = Color.WHITE
        ink.shader = glow
        canvas.drawCircle(0f, 5f, 17f, ink)
        ink.shader = sand
        canvas.save()
        canvas.clipPath(glass)
        // The upper chamber narrows toward its neck. Drain by area rather than height.
        canvas.drawRect(-10f, -11f * sqrt(1f - drained), 10f, 0f, ink)
        val surface = 13f - 6.7f * drained
        canvas.drawRect(-10f, surface, 10f, 13f, ink)
        if (drained < 1f) {
            for (i in 0..5) {
                val fall = (cycle * 13 + i / 6f) % 1f
                canvas.drawCircle(.32f * sin(i + cycle * 70), fall * surface, .62f, ink)
            }
        }
        canvas.restore()
        ink.shader = null
        ink.style = Paint.Style.STROKE
        ink.strokeWidth = 1.35f
        ink.color = 0xFFFFD9A1.toInt()
        canvas.drawPath(glass, ink)
        ink.strokeWidth = 2.6f
        ink.color = 0xFFFF9838.toInt()
        canvas.drawLine(-11f, -14f, 11f, -14f, ink)
        canvas.drawLine(-11f, 14f, 11f, 14f, ink)
        ink.style = Paint.Style.FILL
        for (i in 0..6) {
            val rise = (cycle * 5 + i * .37f) % 1f
            val side = if (i % 2 == 0) 1 else -1
            val x = side * (10f + 4f * rise + 1.6f * sin(i + rise * 7))
            ink.color = if (i % 3 == 0) 0xFFFFCA42.toInt() else 0xFFFF501A.toInt()
            ink.alpha = (255 * (1 - rise) * (1 - flip)).toInt()
            canvas.drawCircle(x, 13f - rise * 29f, 1.15f - .6f * rise, ink)
        }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus && burning) invalidate()
    }
}
