package com.zoya.ai

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * AudioRecord adapter for the platform-independent VAD classes.
 *
 * Call start() only after RECORD_AUDIO has been granted. Events and errors
 * are delivered on the main thread. Call stop() when the listening session
 * ends or the owning component is destroyed.
 */
class VadRecorder(
    private val sampleRate: Int = 16_000,
    private val config: VadConfig = VadConfig(frameMs = 30),
    /** How much louder than the background a voice must be. */
    private val multiplier: Double = 3.0,
    /** First part of the session only learns the background (e.g. Zoya's own voice). */
    private val calibrateMs: Int = 0,
    /** Use the phone's echo canceller / noise suppressor when it has one. */
    private val echoCancel: Boolean = false
) {
    companion object {
        private const val TAG = "ZoyaVadRecorder"
    }

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private val startedOnce = AtomicBoolean(false)

    @Volatile
    private var recorder: AudioRecord? = null
    private var aec: android.media.audiofx.AcousticEchoCanceler? = null
    private var ns: android.media.audiofx.NoiseSuppressor? = null

    init {
        require(sampleRate > 0) { "sampleRate must be positive" }
        require(sampleRate * config.frameMs % 1000 == 0) {
            "sampleRate and frameMs must produce a whole number of samples"
        }
    }

    /**
     * Starts microphone processing. Returns false if a session is already
     * running or this recorder has already been used. Create a new instance for a new session.
     */
    @SuppressLint("MissingPermission")
    fun start(
        onSpeechStart: () -> Unit,
        onSpeechEnd: () -> Unit,
        onError: (String) -> Unit = {}
    ): Boolean {
        if (!startedOnce.compareAndSet(false, true)) return false
        running.set(true)

        try {
            executor.execute {
                runRecording(onSpeechStart, onSpeechEnd, onError)
            }
        } catch (error: Exception) {
            running.set(false)
            postError(onError, error.message ?: "Unable to start audio worker")
            return false
        }
        return true
    }

    fun stop() {
        running.set(false)
        try {
            recorder?.let { active ->
                if (active.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    active.stop()
                }
            }
        } catch (error: Exception) {
            Log.w(TAG, "Error while stopping microphone", error)
        }
    }

    private fun runRecording(
        onSpeechStart: () -> Unit,
        onSpeechEnd: () -> Unit,
        onError: (String) -> Unit
    ) {
        var activeRecorder: AudioRecord? = null
        try {
            val frameSamples = sampleRate * config.frameMs / 1000
            val minBufferSize = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBufferSize <= 0) {
                throw IllegalStateException("AudioRecord returned invalid buffer size: $minBufferSize")
            }

            val bufferSize = maxOf(minBufferSize, frameSamples * 2 * 4)
            activeRecorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
            if (activeRecorder.state != AudioRecord.STATE_INITIALIZED) {
                throw IllegalStateException("AudioRecord could not be initialized")
            }

            recorder = activeRecorder
            if (echoCancel) {
                val sid = activeRecorder.audioSessionId
                try { if (android.media.audiofx.AcousticEchoCanceler.isAvailable()) aec = android.media.audiofx.AcousticEchoCanceler.create(sid)?.also { it.enabled = true } } catch (_: Exception) { }
                try { if (android.media.audiofx.NoiseSuppressor.isAvailable()) ns = android.media.audiofx.NoiseSuppressor.create(sid)?.also { it.enabled = true } } catch (_: Exception) { }
            }
            val energyVad = EnergyVad(multiplier = multiplier)
            val calibrateFrames = calibrateMs / config.frameMs
            var frames = 0
            val stateMachine = VadStateMachine(config) { event ->
                mainHandler.post {
                    when (event) {
                        VadEvent.SpeechStart -> onSpeechStart()
                        VadEvent.SpeechEnd -> onSpeechEnd()
                    }
                }
            }

            // AudioRecord may return partial reads. Only classify complete,
            // consistently sized frames so the VAD timers remain accurate.
            val frame = ShortArray(frameSamples)
            var frameOffset = 0

            activeRecorder.startRecording()
            while (running.get()) {
                val read = activeRecorder.read(
                    frame,
                    frameOffset,
                    frameSamples - frameOffset
                )

                when {
                    read > 0 -> {
                        frameOffset += read
                        if (frameOffset == frameSamples) {
                            if (frames < calibrateFrames) { frames++; energyVad.learn(frame, frameSamples) }
                            else stateMachine.process(energyVad.isSpeech(frame, frameSamples))
                            frameOffset = 0
                        }
                    }
                    read == 0 -> {
                        // No samples available yet; retry while the session is active.
                    }
                    else -> {
                        if (running.get()) {
                            throw IllegalStateException("AudioRecord read failed: $read")
                        }
                    }
                }
            }
        } catch (error: Exception) {
            if (running.get()) {
                Log.e(TAG, "Voice activity recording failed", error)
                postError(onError, error.message ?: "Voice activity recording failed")
            }
        } finally {
            running.set(false)
            recorder = null
            try { aec?.release() } catch (_: Exception) { }
            try { ns?.release() } catch (_: Exception) { }
            aec = null; ns = null
            executor.shutdown()
            try {
                activeRecorder?.let {
                    if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) it.stop()
                    it.release()
                }
            } catch (error: Exception) {
                Log.w(TAG, "Error releasing AudioRecord", error)
            }
        }
    }

    private fun postError(onError: (String) -> Unit, message: String) {
        mainHandler.post { onError(message) }
    }
}
