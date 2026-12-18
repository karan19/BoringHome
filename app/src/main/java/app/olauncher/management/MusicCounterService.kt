package app.olauncher.management

import android.content.ComponentName
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.widget.Toast
import app.olauncher.data.MusicQuota
import app.olauncher.ui.ReelCounterService
import app.olauncher.data.SharedQuota
import java.io.FileDescriptor
import java.io.PrintWriter

/** Notification access is used solely for Android's active media sessions API. */
class MusicCounterService : NotificationListenerService() {
    private val sessions by lazy { getSystemService(MediaSessionManager::class.java) }
    private val component by lazy { ComponentName(this, MusicCounterService::class.java) }
    private val limit by lazy { SharedViewLimit(this) }
    private val handler = Handler(Looper.getMainLooper())
    private val players = mutableMapOf<MediaSession.Token, Player>()
    private val listener = MediaSessionManager.OnActiveSessionsChangedListener { update(it.orEmpty()) }

    override fun onListenerConnected() {
        disconnectCallbacks()
        try {
            sessions.addOnActiveSessionsChangedListener(listener, component, handler)
            val active = sessions.getActiveSessions(component)
            bound = this
            limit.activateMusic()
            update(active)
        } catch (_: SecurityException) { disconnect() }
    }

    private fun update(active: List<MediaController>) {
        if (bound !== this) return
        val playback = active.filter { it.packageName == MusicQuota.PACKAGE || it.packageName == SharedQuota.YOUTUBE }.associateBy { it.sessionToken }
        (players.keys - playback.keys).forEach { players.remove(it)?.stop() }
        playback.forEach { (token, controller) ->
            players.getOrPut(token) { Player(controller) }.checkSoon()
        }
    }

    private inner class Player(val controller: MediaController) : MediaController.Callback() {
        val video = controller.packageName == SharedQuota.YOUTUBE
        private val stable = app.olauncher.data.StableSong()
        private var missingSince = 0L
        private var stopped = false
        private var pending = false
        private val verify = Runnable { pending = false; checkTrack() }
        init { controller.registerCallback(this, handler) }
        override fun onMetadataChanged(metadata: MediaMetadata?) = checkSoon()
        override fun onPlaybackStateChanged(state: PlaybackState?) = checkSoon()
        override fun onSessionDestroyed() { stop(); players.remove(controller.sessionToken) }
        fun stop() {
            stopped = true
            handler.removeCallbacks(verify)
            controller.unregisterCallback(this)
        }
        fun checkSoon() {
            // Playback state and metadata often arrive in separate callbacks.
            if (!stopped && !pending) {
                pending = true
                handler.postDelayed(verify, 300)
            }
        }
        private fun checkTrack() {
            if (stopped || bound !== this@MusicCounterService) return
            if (video) {
                if (!limit.videoEnabled() || !ReelCounterService.connected || ReelCounterService.showingShorts()) {
                    stable.ready(null, 0)
                    missingSince = 0L
                    return
                }
            } else if (!limit.musicEnabled()) return
            if (controller.playbackState?.state != PlaybackState.STATE_PLAYING) {
                missingSince = 0L
                stable.ready(null, 0)
                return
            }
            val meta = controller.metadata
            val day = SharedQuota.day()
            if (meta?.getLong("android.media.metadata.ADVERTISEMENT") == 1L) {
                stable.ready(null, 0)
                return
            }
            val id = MusicQuota.fingerprint(day, meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
                ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE),
                meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                    ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE),
                meta?.getString(MediaMetadata.METADATA_KEY_MEDIA_ID),
                meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L)
            if (id == null) {
                stable.ready(null, 0)
                val now = android.os.SystemClock.elapsedRealtime()
                if (missingSince == 0L) missingSince = now
                if (now - missingSince < 3000L) { checkSoon(); return }
                controller.transportControls.pause()
                Toast.makeText(this@MusicCounterService, "Paused · No track information", Toast.LENGTH_SHORT).show()
                return
            }
            missingSince = 0L
            if (!stable.ready(id, android.os.SystemClock.elapsedRealtime())) {
                checkSoon()
                return
            }
            if (limit.recordPlayback(video, day, id)) {
                controller.transportControls.pause()
                limit.reconcile()
                Toast.makeText(this@MusicCounterService, if (video) "5 videos today · YouTube blocked until midnight"
                    else "10 songs today · YouTube Music blocked until midnight", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun disconnectCallbacks() {
        sessions.removeOnActiveSessionsChangedListener(listener)
        players.values.forEach { it.stop() }
        players.clear()
    }
    private fun disconnect() {
        disconnectCallbacks()
        if (bound === this) {
            bound = null
            limit.reconcile()
        }
    }
    override fun onListenerDisconnected() { disconnect() }
    override fun onDestroy() { disconnect(); super.onDestroy() }

    override fun dump(fd: FileDescriptor, writer: PrintWriter, args: Array<out String>) {
        writer.println("Videos sessions=${players.values.count { it.video }} videos=${limit.videoCount()} enabled=${limit.videoEnabled()} blocked=${limit.videoBlocked()}")
        writer.println("Music connected=$connected sessions=${players.values.count { !it.video }} songs=${limit.musicCount()} blocked=${limit.musicBlocked()}")
    }

    companion object {
        private var bound: MusicCounterService? = null
        val connected get() = bound != null
        internal fun refresh() { bound?.players?.values?.forEach { it.checkSoon() } }
    }
}
