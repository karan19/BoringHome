package app.olauncher.ui

import android.content.Context
import android.os.Bundle
import android.view.View
import androidx.core.view.doOnPreDraw
import app.olauncher.data.CommentRotation

/** Separate persistent rounds. Looking at a preview never spends a real prompt. */
internal enum class PromptComments(private val key: String) {
    REALITY("reality"), PREVIEW("reality_preview");

    private val lastKey = "${key}_comment"
    private val seenKey = "${key}_comments_seen"

    fun select(panel: View, state: Bundle?, count: Int): Int {
        val restored = state?.getInt(lastKey, -1) ?: -1
        if (restored in 0 until count) return restored
        val prefs = panel.context.getSharedPreferences("boring_trial", Context.MODE_PRIVATE)
        val next = CommentRotation(prefs.getInt(lastKey, -1),
            prefs.getStringSet(seenKey, null).orEmpty()).next(count)
        // Consume only when the prompt is about to appear, never when the timer fires.
        panel.doOnPreDraw {
            prefs.edit().putInt(lastKey, next.last).putStringSet(seenKey, next.seen).apply()
        }
        return next.last
    }

    fun save(state: Bundle, index: Int) = state.putInt(lastKey, index)
}
