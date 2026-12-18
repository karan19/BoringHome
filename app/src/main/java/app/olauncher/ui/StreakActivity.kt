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
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import app.olauncher.data.BreakRead
import app.olauncher.data.BreakReads
import app.olauncher.data.NanoCoach
import app.olauncher.R
import app.olauncher.data.FocusGrid
import app.olauncher.data.FocusSession
import app.olauncher.data.FocusStore
import app.olauncher.data.PhoneInactivity

/** A short-lived decision after authentication, above whichever app was open. */
class StreakActivity : AppCompatActivity() {
    private val earned by lazy { intent.getLongExtra(EARNED, 0) }
    private val seed by lazy { intent.getLongExtra("grid_seed", 0L) }
    private var decided = false
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = keepIfOff()
    }

    private fun keepIfOff() {
        if (decided || PhoneInactivity(this).interactive) return
        decided = true
        FocusStore(this).keepOnScreenOff(earned, seed)
        finish()
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val remaining = FocusGrid(earned, seed).remainingSquares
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
        label(resources.getQuantityString(R.plurals.streak_remaining, remaining, remaining),
            14f, Color.LTGRAY)
        val cards = BreakReads.cards(this, seed, earned)
        val visibleCards = Channel<Pair<TextView, BreakRead>>(Channel.UNLIMITED)
        val pending = mutableMapOf<TextView, Pair<TextView, BreakRead>>()
        for (index in cards.indices.reversed()) {
            val card = cards[index]
            val prefix = if (passes > 1) "${index + 1}  ·  " else ""
            label(prefix + card.credit(), 14f, Color.LTGRAY)
            val title = label(card.title, 18f, Color.WHITE)
            if (!card.news && card.detail.isNotBlank()) {
                val detail = label(card.detail, 16f, Color.LTGRAY)
                pending[title] = detail to card
            } else if (card.detail.isNotBlank()) {
                val detail = label(card.detail.take(190).let {
                    if (it.length < card.detail.length) it.substringBeforeLast(' ') + "…" else it
                }, 15f, Color.LTGRAY)
                pending[title] = detail to card
            }
        }
        val rect = android.graphics.Rect()
        panel.viewTreeObserver.addOnPreDrawListener {
            val iterator = pending.iterator()
            while (iterator.hasNext()) {
                val (title, item) = iterator.next()
                if (title.getGlobalVisibleRect(rect) && rect.height() >= title.height && title.height > 0) {
                    BreakReads.displayed(this, item.second)
                    if (item.second.news) visibleCards.trySend(item)
                    iterator.remove()
                }
            }
            true
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                for ((view, card) in visibleCards) {
                    NanoCoach.brief(card)?.let { view.text = "Gemini Nano · $it" }
                }
            }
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
            finish()
        }
        setContentView(screen)
        app.olauncher.data.NanoInsights.prepareWhileVisible(this, this)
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
        fun show(context: Context, millis: Long) {
            val prompt = Intent(context, StreakActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_HISTORY)
                .putExtra(EARNED, millis)
                .putExtra("grid_seed", FocusStore(context).gridSeed)
            context.startActivity(prompt)
        }
    }
}
