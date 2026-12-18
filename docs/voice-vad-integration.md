# Zoya voice VAD integration

## What is present

- `VadStateMachine`: platform-independent speech-start / speech-end debounce.
- `EnergyVad`: basic PCM RMS classifier with an adaptive noise floor.
- `VadRecorder`: optional Android `AudioRecord` capture adapter.
- JVM tests for state transitions and the energy classifier.

## Important microphone ownership rule

Zoya's current always-listening flow uses Android `SpeechRecognizer` in
`ZoyaListenService`. The recognizer owns the microphone and performs its own
voice-activity detection before returning transcript callbacks.

Do **not** start `VadRecorder` beside that recognizer. Two simultaneous
microphone capture clients can contend for audio input, produce silence, or
cause recognition failures on Android devices.

The new `AudioRecord` path is therefore a separate, opt-in capture backend.
It should only replace the current recognizer after a speech-to-text backend
that can consume the captured PCM frames has been selected and integrated.
The current `VadRecorder` reports speech boundaries; it is not a speech
transcriber.

## Current production path

`ZoyaListenService -> SpeechRecognizer -> RecognitionListener -> transcript
routing / ZoyaPhoneAgent / askZoya`

This path remains unchanged by the VAD utility addition. That avoids
regressing wake-word listening, Hindi transcription, background service
behavior, or the existing call / WhatsApp / app-command routing.

## Next integration milestone

Choose and validate a PCM-capable recognizer backend (for example, a
WebRTC- or Silero-based pipeline plus a transcription engine). Then add a
single microphone owner that feeds PCM frames to VAD and forwards completed
speech segments to that recognizer. Do not run two independent mic capture
loops at once.
