package com.zoya.ai

/**
 * Platform-independent VAD event state machine.
 *
 * Feed exactly one classifier result per audio frame. This class does not
 * access Android APIs and can be tested on the local JVM.
 */
enum class VadState {
    SILENCE,
    PENDING_SPEECH,
    SPEECH,
    PENDING_SILENCE
}

sealed interface VadEvent {
    data object SpeechStart : VadEvent
    data object SpeechEnd : VadEvent
}

data class VadConfig(
    val frameMs: Int = 30,
    val minSpeechMs: Int = 150,
    val hangoverMs: Int = 500
) {
    init {
        require(frameMs > 0) { "frameMs must be greater than zero" }
        require(minSpeechMs >= 0) { "minSpeechMs cannot be negative" }
        require(hangoverMs >= 0) { "hangoverMs cannot be negative" }
    }

    // Round up so the configured minimum duration is never shortened.
    val minSpeechFrames: Int = ((minSpeechMs + frameMs - 1) / frameMs).coerceAtLeast(1)
    val hangoverFrames: Int = ((hangoverMs + frameMs - 1) / frameMs).coerceAtLeast(1)
}

class VadStateMachine(
    private val config: VadConfig = VadConfig(),
    private val onEvent: (VadEvent) -> Unit
) {
    var state: VadState = VadState.SILENCE
        private set

    private var counter = 0

    /** Call once for each complete audio frame. */
    fun process(isSpeech: Boolean) {
        when (state) {
            VadState.SILENCE -> {
                if (isSpeech) {
                    counter = 1
                    state = VadState.PENDING_SPEECH
                    checkSpeechConfirmed()
                }
            }

            VadState.PENDING_SPEECH -> {
                if (isSpeech) {
                    counter++
                    checkSpeechConfirmed()
                } else {
                    counter = 0
                    state = VadState.SILENCE
                }
            }

            VadState.SPEECH -> {
                if (!isSpeech) {
                    counter = 1
                    state = VadState.PENDING_SILENCE
                    checkSpeechEnded()
                }
            }

            VadState.PENDING_SILENCE -> {
                if (isSpeech) {
                    counter = 0
                    state = VadState.SPEECH
                } else {
                    counter++
                    checkSpeechEnded()
                }
            }
        }
    }

    fun reset() {
        state = VadState.SILENCE
        counter = 0
    }

    private fun checkSpeechConfirmed() {
        if (state == VadState.PENDING_SPEECH && counter >= config.minSpeechFrames) {
            state = VadState.SPEECH
            counter = 0
            onEvent(VadEvent.SpeechStart)
        }
    }

    private fun checkSpeechEnded() {
        if (state == VadState.PENDING_SILENCE && counter >= config.hangoverFrames) {
            state = VadState.SILENCE
            counter = 0
            onEvent(VadEvent.SpeechEnd)
        }
    }
}
