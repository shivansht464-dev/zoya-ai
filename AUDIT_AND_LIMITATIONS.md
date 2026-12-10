# Zoya AI — engineering audit and current limitations

This note reflects the current state of the `zoya-agent-improvements` branch. CI results and physical-device results are deliberately reported separately.

## Implemented on this branch

### Core app and reliability
- Chat history is stored in browser local storage and restored after reload; history is capped at 50 messages.
- Contacts and routine cards are built with DOM text nodes instead of interpolating user-controlled values into `innerHTML`.
- Contact call/WhatsApp links are created from normalized phone digits.
- The link checker validates URL syntax and allowed web protocols before applying basic warning heuristics. It does not claim a link is safe.
- PIN entry is restricted to 4–6 digits. The UI explains that this is only a browser-level deterrent and that the PIN is stored locally.
- The service worker uses a versioned cache and removes older Zoya caches on activation.
- CI checks that the web and Android HTML assets match, runs Node syntax validation on embedded JavaScript, and builds a debug APK.

### Voice
- Android now has a native TextToSpeech bridge in addition to the existing native speech-recognition bridge.
- Replies use native Android TTS inside the APK; browser SpeechSynthesis remains the fallback for the web/PWA version.
- Settings include Hindi/Hinglish language and a feminine-style voice preference. Android chooses a matching installed voice when it can; pitch is adjusted as a preference.
- A feminine-sounding voice is not guaranteed: actual voice identity and quality depend on the Android TTS engine and installed Hindi voice data. Users may need to install/select Hindi voice data in Android Text-to-Speech settings.
- Speech output can be stopped from the voice orb. Automatic spoken replies can be disabled in Settings.

### Memory and feedback
- Users can explicitly save memories through the Settings panel or commands such as `remember this ...` / `yaad rakh ...`.
- Users can ask to show memories, forget matching items, delete individual entries, or clear all saved memories.
- Saved memories are capped at 50 entries and stored locally in the current browser/app profile.
- Basic secret-pattern checks reject likely passwords, PINs, OTPs and API keys, but this heuristic is not a security guarantee. Do not save secrets or sensitive information.
- Assistant replies have Helpful / Not helpful controls. The last 40 ratings are stored locally and the aggregate counts are supplied as style guidance in future AI prompts.
- Feedback does not fine-tune or train the underlying AI model. Users can clear feedback history.

### Agent mode
- Agent Mode can ask the configured Gemini/OpenAI provider to produce a multi-step plan and, for Gemini, use its grounded search capability when available.
- A user can explicitly run a small allow-list of local actions with commands such as `Agent execute timer 5 minutes`, `Agent execute battery`, `Agent execute vibrate`, or `Agent execute open YouTube`.
- The local allow-list is limited to timer, time/date, battery, vibration, and preparing a link to open a supported app. App-opening links still require the user to tap.
- Agent Mode cannot silently place calls, send messages, make purchases/payments, dispatch SOS, change sensitive settings, control arbitrary apps, or execute arbitrary code.
- Model-generated action tags are untrusted. They do not trigger SOS or timers automatically. Call/search tags can at most prepare a link for the user to review and tap.

## Important limitations still open

1. **API key exposure:** Gemini/OpenAI keys are sent from the browser and stored in local storage. A production release should use a trusted backend proxy with per-user authentication and rate limits. Never commit a real API key.
2. **Local storage privacy:** chat, saved memories, feedback, contacts, routines, settings and the PIN are not encrypted or synced. Clearing app/site data removes them. The browser-level PIN is not a secure vault.
3. **Wake word/background voice:** the current app does not provide reliable always-on wake-word listening. This requires a carefully permissioned native Android foreground-service design and a visible microphone indicator.
4. **Calling and messaging:** links can open the dialer or WhatsApp, but the app does not silently place calls or send messages. User confirmation remains required.
5. **SOS:** the SOS banner/tone is local to the page. It does not dispatch an emergency call or guarantee that a contact receives an alert. Use the visible emergency calling option when needed.
6. **Link checker:** checks are heuristic only; no URL reputation service or malware scanning is connected. A green result is not proof of safety.
7. **Voice availability:** native TTS availability, language support and voice gender/style vary by device and installed TTS package. A real Android-device test is still required to confirm the preferred voice on the target phone.
8. **Agent scope:** this is a bounded planner plus a small local action allow-list, not a fully autonomous background agent. It cannot operate arbitrary third-party apps or carry out external tasks without user interaction.
9. **Deployment/privacy:** review external CDN/font dependencies, add a privacy notice, use HTTPS, and move provider keys to a secure backend before public distribution.

## Verification status

- Android debug APK build and JavaScript validation passed for commit `9d3b2c16fbd17f6590b1d09780305f78f58f4901` (native TTS change).
- Android debug APK build and JavaScript validation passed for commit `d8fe26a426f51e5b925074da7b4e22f1f2a54120` (memory and feedback change).
- Later Android manifest and agent-action commits have their own CI runs; check those runs before treating the latest branch head as fully validated.
- No physical Android installation or on-device voice test has been performed in this environment. A successful CI build does not prove that the installed phone has a working Hindi/feminine TTS voice.
- Before merging, test voice playback and stop controls, microphone permissions, saved-memory add/show/delete, feedback persistence, agent allow-list rejection, offline reload, PIN behavior, and provider API errors on a real device.

