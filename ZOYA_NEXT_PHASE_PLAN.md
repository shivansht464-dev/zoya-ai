# Zoya AI — Next Phase Engineering Plan

This plan tracks the next implementation phase on `zoya-agent-improvements`. It is a design and work checklist, not a claim that the features below are already implemented.

## 1. Agent brain: plan, act, verify

### Current baseline
The branch already contains an Agent Mode planning foundation that asks the configured AI provider for a structured multi-step plan. It does not yet provide a complete autonomous tool-execution loop.

### Target architecture
- Keep ordinary chat and Agent Mode separate.
- Parse agent requests into a validated task object: goal, constraints, steps, required permissions, and expected result.
- Use a strict allow-list of app tools/actions. Never execute arbitrary model-generated code or free-form action tags.
- Require explicit user confirmation before consequential actions (calls, messages, sharing data, purchases, SOS, or changing device settings).
- Execute only supported, permissioned steps; capture each result.
- Verify each step against its expected outcome. Retry only safe, idempotent steps with bounded attempts; otherwise explain the failure and ask the user.
- Show a clear plan, progress, completed steps, and blocked steps in the UI.
- Never claim an action succeeded unless the tool/device reports success.

## 2. Persistent memory

### Memory categories
- Conversation summaries and useful context.
- User-approved preferences and instructions.
- Project facts and progress, including unfinished tasks.
- Explicit corrections that supersede older facts.

### Requirements
- Store structured, versioned memory separately from the short chat transcript.
- Start with device-local storage; clearly disclose that it is local to this browser/app profile and may be lost if app data is cleared.
- Provide controls to inspect, edit, export, and delete individual memories or clear all memory.
- Ask before saving sensitive or uncertain information.
- Apply retention limits and avoid storing API keys, passwords, PINs, or authentication secrets.
- Retrieve only relevant memories for a request and allow the user to correct stale information.
- Do not describe memory as human consciousness or perfect recall.

## 3. Feedback and improvement loop

- Add explicit feedback controls (helpful / not helpful) and an optional correction field.
- Store feedback locally with the response/task context, excluding secrets.
- Use feedback to adjust future prompts, preferences, and task templates; do not silently fine-tune a model or claim that the model itself has learned.
- Let users review and delete feedback records.
- Measure outcomes such as task completion, failed steps, and user corrections without collecting unnecessary personal data.

## 4. Female voice output and microphone flow

- Keep speech-to-text input and text-to-speech output as separate, testable paths.
- After an AI response, render the text and speak it when Auto Speak is enabled.
- Prefer a Hindi female-sounding voice when the device/browser exposes one; select by language and voice metadata rather than assuming a voice name exists.
- Provide a voice preview and a fallback selector because available voices vary by Android version, WebView, browser, and installed TTS engines.
- If no suitable female voice is available, tell the user and offer available voices; never claim a female voice is active unless verified.
- Respect mute/stop controls and avoid speaking sensitive content unexpectedly.
- In the Android wrapper, verify that the native TTS bridge is actually connected to the web UI and test on a physical device.

## 5. Delivery and verification gates

1. Audit current branch code and existing Android wrapper before changing behavior.
2. Implement one feature at a time in small commits on `zoya-agent-improvements`; do not modify `main`.
3. Add automated tests for memory CRUD/limits, planner schema validation, action allow-listing, and feedback storage.
4. Run repository CI and inspect logs; fix failures before moving on.
5. Build the APK and verify installation plus microphone and speech output on a real Android device.
6. Keep the pull request in draft until tests and manual verification are honestly documented.

## Safety and privacy boundaries
- No background/always-on microphone without explicit platform permission and visible foreground indication.
- No silent calling or messaging; user confirmation remains required.
- No arbitrary shell, JavaScript, or unrestricted device actions from model output.
- Keep secrets out of source control and local memory.
- Provide a clear explanation when a requested action is unsupported.
