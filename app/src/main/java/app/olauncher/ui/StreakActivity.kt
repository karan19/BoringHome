package app.olauncher.ui

import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import app.olauncher.R
import app.olauncher.data.FocusGrid
import app.olauncher.data.FocusSession
import app.olauncher.data.PhoneInactivity

/** A decision before launching a nonessential app. No app runs until Continue. */
class StreakActivity : AppCompatActivity() {
    private val earned by lazy { intent.getLongExtra(EARNED, 0) }
    private var decided = false
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = keepIfOff()
    }

    private fun keepIfOff() {
        if (decided || PhoneInactivity(this).interactive) return
        decided = true
        finish()
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val remaining = FocusGrid(earned).remainingSquares
        val phone = PhoneInactivity(this)
        val passes = earned / FocusSession.BLOCK_MILLIS
        if ((passes == 0L && !FocusSession.shouldWarn(earned)) || phone.locked || !phone.interactive ||
            getSystemService(AudioManager::class.java).mode != AudioManager.MODE_NORMAL) {
            finish()
            return
        }
        fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(12))
        }
        fun label(value: String, size: Float, color: Int) = TextView(this).apply {
            text = value
            textSize = size
            gravity = Gravity.CENTER
            setTextColor(color)
            panel.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        }
        if (remaining == 0) {
            label(resources.getQuantityString(R.plurals.streak_completed, passes.toInt(), passes.toInt()),
                24f, Color.WHITE)
        } else {
            label(resources.getQuantityString(R.plurals.streak_remaining, remaining, remaining),
                24f, Color.WHITE)
        }
        val screen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(dp(28), dp(42), dp(28), dp(40))
            addView(ScrollView(this@StreakActivity).apply {
                isFillViewport = true
                addView(panel)
            }, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        fun option(title: Int, primary: Boolean, click: () -> Unit) {
            screen.addView(Button(this).apply {
                setText(title)
                isAllCaps = false
                textSize = 18f
                setTextColor(if (primary) Color.BLACK else Color.WHITE)
                background = GradientDrawable().apply {
                    cornerRadius = dp(28).toFloat()
                    setColor(if (primary) Color.WHITE else Color.TRANSPARENT)
                }
                setOnClickListener { click() }
            }, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(if (primary) 12 else 4) })
        }
        val hint = label(getString(R.string.streak_side_button), 15f, Color.LTGRAY)
        if (RealityActivity.canLock(this)) {
            hint.visibility = android.view.View.GONE
            option(R.string.streak_keep, true) {
                try {
                    getSystemService(DevicePolicyManager::class.java).lockNow()
                } catch (_: SecurityException) {
                    hint.visibility = android.view.View.VISIBLE
                }
            }
        }
        option(R.string.reality_continue, false) {
            decided = true
            setResult(RESULT_OK)
            finish()
        }
        setContentView(screen)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = Unit
        })
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(this, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStop() {
        unregisterReceiver(screenOff)
        if (!isChangingConfigurations) {
            keepIfOff()
            if (!isFinishing) finish()
        }
        super.onStop()
    }

    companion object {
        private const val EARNED = "earned"
        fun intent(context: Context, millis: Long) =
            Intent(context, StreakActivity::class.java).putExtra(EARNED, millis)
    }
}
