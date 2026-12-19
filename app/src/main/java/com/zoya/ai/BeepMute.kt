package com.zoya.ai

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Google's speech recognizer plays a "tring" beep every time the mic starts.
 * Zoya restarts the mic often (ball tap, wake word, follow-ups), so the beep
 * was annoying. We mute the streams the beep uses for a moment around
 * startListening() and restore them as soon as the mic is ready.
 *
 * Music is muted only when nothing is playing, so a song or Zoya's own
 * voice is never cut. Every mute is undone (results, error, Zoya starting to
 * talk, a 12 s safety timer, or the service stopping), so volume can never stay off.
 */
object BeepMute {
    private const val TAG = "ZoyaBeepMute"
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val muted = mutableSetOf<Int>()
    private val restoreRunnable = Runnable { unmute(null) }
    private const val SAFETY_MS = 12_000L

    /** Streams the recognizer beep can play on (depends on phone/Google app version). */
    internal fun streamsToMute(musicPlaying: Boolean): List<Int> {
        val s = mutableListOf(AudioManager.STREAM_SYSTEM, AudioManager.STREAM_NOTIFICATION)
        if (!musicPlaying) s.add(AudioManager.STREAM_MUSIC)
        return s
    }

    /** Call right before SpeechRecognizer.startListening(). */
    @Synchronized
    fun muteForMicStart(ctx: Context) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        appCtx = ctx.applicationContext
        val playing = am.isMusicActive
        // A song/video started while music was held muted: give its sound back.
        if (playing && AudioManager.STREAM_MUSIC in muted) {
            try { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0) } catch (_: Exception) { }
            muted.remove(AudioManager.STREAM_MUSIC)
        }
        for (st in streamsToMute(playing)) {
            if (st in muted) continue
            try {
                am.adjustStreamVolume(st, AudioManager.ADJUST_MUTE, 0)
                muted.add(st)
            } catch (e: Exception) {
                // Some phones refuse (Do Not Disturb rules); the beep may play there.
                Log.i(TAG, "mute $st refused: ${e.message}")
            }
        }
        main.removeCallbacks(restoreRunnable)
        // Held for the whole listening session so the "tong" end beep is
        // swallowed too; this is only the safety cap.
        main.postDelayed(restoreRunnable, SAFETY_MS)
    }

    /** Call from onReadyForSpeech / onError / onDestroy. Safe to call many times. */
    @Synchronized
    fun unmute(ctx: Context?, delayMs: Long = 0) {
        if (ctx != null && appCtx == null) appCtx = ctx.applicationContext
        if (delayMs > 0) {
            // Cancelable: a new mic start right after this keeps the sound off.
            main.removeCallbacks(restoreRunnable)
            main.postDelayed(restoreRunnable, delayMs)
            return
        }
        main.removeCallbacks(restoreRunnable)
        if (muted.isEmpty()) return
        val am = (ctx ?: appCtx)?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (am == null) { muted.clear(); return }
        for (st in muted.toList()) {
            try { am.adjustStreamVolume(st, AudioManager.ADJUST_UNMUTE, 0) } catch (_: Exception) { }
        }
        muted.clear()
    }

    @Volatile private var appCtx: Context? = null
    fun init(ctx: Context) { appCtx = ctx.applicationContext }
}
