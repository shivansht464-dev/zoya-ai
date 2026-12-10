# Zoya AI — engineering audit and current limitations

This note describes what has been changed on the `zoya-agent-improvements` branch and what still requires a real browser/device test.

## Changes in this branch
- Chat messages are saved in browser local storage and restored after reload; history is capped at 50 messages.
- Contacts and routine cards are built with DOM text nodes instead of interpolating user-controlled values into `innerHTML`.
- Contact call/WhatsApp links are created only from normalized digits.
- The link checker validates URL syntax and allowed web protocols before applying basic warning heuristics.
- The link checker explicitly avoids claiming that a link is safe.
- PIN entry is restricted to 4–6 digits. The UI now explains that this is only a browser-level deterrent and that the PIN is stored locally.
- The UI warns that provider API keys are stored in browser local storage and should not be used on shared devices.
- The service worker uses a versioned cache, removes older Zoya caches on activation, and prefers fresh app-shell navigation responses.

## Important limitations still open
1. **API key exposure:** Gemini/OpenAI keys are sent from the browser. A production release should use a trusted backend proxy and per-user authentication/rate limits. Never commit a real API key.
2. **PIN protection:** local storage is not a secure vault. A user with access to the browser profile/devtools can bypass this lock. Do not store sensitive information behind it.
3. **Wake word/background voice:** a PWA/browser cannot reliably provide always-on background wake-word listening. This needs a native Android app and explicit microphone permission/foreground-service design.
4. **Calling and messaging:** web links can open the phone dialer or WhatsApp, but this page cannot silently place calls or send WhatsApp messages. User confirmation remains required.
5. **SOS:** the SOS banner/tone is local to the page. It does not dispatch an emergency call or guarantee that a contact receives an alert. The user must use the visible emergency calling option.
6. **Link checker:** checks are heuristic only; no URL reputation service or malware scanning is connected. A green result is not proof of safety.
7. **Durable memory:** chat history is stored only in this browser's local storage, on this device/profile. It is not synced, encrypted, or available across devices. Clearing site data removes it.
8. **AI response actions:** model-generated action tags should be treated as untrusted. Before production, replace free-form model tags with a strict, allow-listed structured action schema and explicit user confirmation for consequential actions.
9. **Privacy and deployment:** review external CDN/font dependencies, add a privacy notice, and serve the app over HTTPS. PWA service workers require a secure context (localhost is also allowed).

## Verification status
- Source changes were committed to this feature branch.
- No browser automation, live API calls, Android installation, or physical-device testing has been performed in this environment.
- Before merging, test chat persistence, malicious-looking contact/routine names, invalid URLs, offline reload, PIN behavior, voice recognition permissions, and provider API errors in a real browser.


# Zoya Autonomous Agent Engine — v1

## Included
- Explicit agent mode is activated with commands such as "Agent: plan my project" or "Agent mode".
- Uses the configured Gemini/OpenAI provider to produce a structured multi-step plan.
- Agent instructions require honesty about tool access, task status, and verification.
- Planning mode does not interpret model-generated action tags or automatically run calls, messages, SOS, payments, purchases, or other consequential actions.
- Existing normal chat and local command paths remain separate.

## Boundaries
- This is a planning/orchestration foundation, not a fully autonomous background agent.
- It cannot operate other apps or perform external actions unless a future, explicitly permissioned native integration is added.
- Agent planning requires a configured provider API key and internet access.
- Plans are model-generated and should be checked; no claim of completion is made until independently verified.


## Recent reliability and safety fixes
- Agent command detection now initializes the normalized command text before evaluating agent-mode phrases.
- Calculator expressions are evaluated by a restricted arithmetic parser; dynamic JavaScript execution has been removed.
- AI-generated SOS tags are ignored rather than triggering the local SOS alarm. SOS remains available only through an explicit local user command.
- The Android APK release workflow now uploads a uniquely named APK per build instead of deleting/replacing a shared asset.
- CI checks that the web and Android HTML assets match and runs Node syntax validation on embedded JavaScript.
