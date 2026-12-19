# Changelog — Zoya AI (branch: zoya-agent-improvements)

Per the permanent workflow: every completed milestone is committed +
pushed, built, and its tested APK uploaded to GitHub Releases
(`zoya-latest`) with a versioned filename
`Zoya-AI-<versionName>-<versionCode>-run<runNumber>.apk` and a direct
download URL in the progress report. APKs are labelled device-untested
until verified on a physical phone. Secrets/keystores are never committed.


## 3.4 (26) — AI Agent Brain: plan, do, check, retry

- Plan: before acting, the agent makes a short plan (3-8 steps) and a "finished when" check from the goal and the current screen, and follows it step by step.
- Check: when the agent thinks it is done, a second AI look at the real screen confirms it. If something is missing it keeps going (up to 2 times) instead of saying "ho gaya" too early.
- Retry: after 3 steps in a row that change nothing, it goes back one screen, makes a new plan and tries a different way (up to 3 times), then asks you.
- Network or server hiccups are retried (3 tries) instead of ending the task.
- Outside the Zoya screen the result is said out loud in Zoya's voice ("Ho gaya", or what she needs from you).

## 3.3 (25) — Khushi voice stays on

- Found why the voice changed: the Khushi Warm Voice server answers "Voice credits have run out" (HTTP 402), so the app switched to the different, higher Swara voice.
- New middle step: when the Khushi server can't answer, Zoya now makes the same Khushi voice (Leda, same warm acting direction) directly with the Gemini API key saved in Zoya Settings. Swara is only used if that fails too.
- The Khushi server is tried again after 10 minutes (was 30) once its credits are back.

## 3.2 (24) — Zoya reacts at once and you can talk over her

- Quick reaction: right after a question Zoya says a short "Hmm...", "Acha...", "Haan, ek sec..." (varied, cached on the phone so it plays at once) while the real answer is on its way, instead of 5-7 s of silence. The answer cuts the filler off as soon as it is ready.
- Interrupt her by talking: while Zoya speaks, a quiet voice gate (with the phone's echo canceller) listens. It first learns how loud her own voice is from the speaker, then a clearly louder, closer voice (you) stops her and the mic opens straight away for what you are saying, no "Zoya" needed.
- Safety: if a cut-off turns out to be only her own echo (nothing real heard) twice, interrupting is turned off until the listener restarts, so she can't keep stopping herself.

## 3.1 (23) — No more "train" beeps, no screen border, Zoya talks back

- The "ting... tong" mic beep no longer repeats every few seconds. When nobody is talking, Zoya now waits on a silent voice gate (the VAD from `VadRecorder`/`EnergyVad`) and opens Google's recognizer only when someone speaks. Within 20 s of a tap, command or reply the mic stays fully open, as before, so nothing gets cut off.
- Sound stays muted for the whole recognizer session, so the end beep is swallowed too (not just the start beep). Zoya's own voice and any playing song or video are never muted.
- "Zoya" clipped by the voice gate ("या व्हाट्सएप खोलो") still counts as the wake word.
- The cyan border around the whole screen while listening is removed.
- Commands from the phone test now work: "फर्स्ट चैट ओपन करो" (Devanagari first/second/last), "ठीक है यूट्यूब ओपन कर दो" (fillers like theek hai / acha / ok are skipped), "मिस्टर इंडियन हैकर सर्च करके प्ले करो फर्स्ट वीडियो" (plays the first YouTube result, words kept exactly as spoken), "पहला वीडियो चलाओ".
- Zoya answers actions out loud with short, varied lines ("Lo, WhatsApp khol diya", "Abhi lagati hoon", "Sorry yaar, ye nahi mila") instead of staying silent.
- More human talk: no more "Boliye aaj kya madad karun?" endings, follow-up questions only sometimes, everyday words, no repeated greetings. New greeting: "Arre <name>, aa gaye! Bolo, kya chal raha hai aaj?"

## 2.8 (20) — Floating ball answers fast, reads the screen, double tap = off

- In other apps, questions from the ball (or "Zoya ...") are answered directly with a short, low-thinking AI call and spoken in Zoya's voice right there. Before, they went to Zoya's chat page, which Android pauses in the background, so answers came late or never.
- Zoya sees the text of the screen you are on with every background question: "screen par kya hai", "ye kya likha hai", "kya chal raha hai", a chat or message; she also knows today's day, date and time.
- After a ball tap, multi-step phone tasks ("WhatsApp kholo aur Rahul ki chat kholo") run without saying "Zoya" first.
- After a ball tap, "Rahul ko message bhejo ki main aa raha hoon" or "likho ... aur bhejo" in an open chat types and sends the message without saying "Zoya" first (same safety: a weak contact match is filled in but left for you to send).
- Double tap the ball: Zoya stops talking, stops any phone task and turns the mic off. One tap turns her on again. "Zoya off" / "band karo" by voice does the same.
- Ball moods: a new red angry mood (frowning brows, pout, a little shake) when Zoya or you sound angry ("gussa", "naraz", "bakwas", 😠); sad or angry words from you show on her face while she thinks.
- While speaking, the ball now sends out coloured sound waves in her mood colour, so talking looks different from listening.
- Shorter silence before Zoya decides you finished speaking (1.1 s instead of 1.5 s).

## 2.7 (19) — Floating ball: Zoya answers and stops listening to herself

- The mic now stays closed the whole time Zoya talks (including while her voice downloads). Before, it reopened after a guessed time, so she heard her own voice and kept talking to herself (endless listening), and on many phones opening the mic cut her voice off.
- Her own voice picked up by the mic right after she speaks is ignored.
- After a question the mic waits for the reply instead of restarting with beeps; if no reply comes in 30 s a message says so.
- After Zoya answers you can reply within ~9 s without saying "Zoya" again.
- Quiet "Zoya" wake-word listening no longer makes the ball look like it is always listening; it shows listening only after a tap or during a conversation.
- If Android had closed Zoya, a question from the ball opens Zoya and gets answered there instead of "Zoya app band hai".
- A new reply never waits behind an old, stopped one in the voice player.

Device-untested: built and unit-tested in CI only.

## 2.6 (18) — Context memory, phone routines, faster replies

Memory
- Auto memory: clear facts the user says about themself ("mera naam Aman hai", "meri mummy ka naam Sunita hai", "mujhe chai pasand hai", city, job, birthday, favourites, nickname) are saved on the device; a newer fact replaces the old one, like/dislike of the same thing flips. Questions, secrets (password/PIN/OTP/API key) and long numbers are never saved. Toggle in Settings > Saved Memory.
- Rolling conversation summary: every ~12 messages the AI folds the chat into a short long-term summary (topics, unfinished things, mood) that is added to every reply's context. Shown and deletable in Settings; "Clear Conversation Memory" clears it too.
- Memory limit 50 -> 150, Hindi (Devanagari) words now count in relevance search, the user's name is always in context.
- Memories + summary are shared with the Android phone agent so it can resolve "mummy ko message karo" to the saved name.

UI automation
- Phone routines: one name runs many steps (open, tap with alternatives, type, search, scroll, back, home, wait, expect, agent). Create by voice ("routine banao gym: Spotify kholo, phir workout search karo"), run ("gym routine chalao"), list, delete, or from Settings > Phone Routines. Built-ins: whatsapp status, instagram reels, youtube shorts, wifi, bluetooth.
- Every step is verified: app really opened, screen changed after a tap (a tap is never repeated), typed text is in the box, expected text appeared. Not-found taps retry while the screen loads, then scroll once.
- Learned shortcuts: when the AI agent finishes a task, its steps are saved by label; the same request next time runs without any AI call and falls back to the AI from the current screen if a step fails.
- Agent loop now reports "screen changed: yes/NO" to the AI after each action.

Speed
- Simple chains ("Instagram kholo aur Reels par click karo") run directly as scripts, no AI round trip (works even without an API key).
- The agent waits only until the screen settles instead of fixed 1.4–2.5 s sleeps, sends a smaller screen list (90 elements) and asks Gemini for low thinking (falls back automatically if a model rejects it).
- Voice prefetch: while a reply is still streaming, the first finished sentences are already being turned into Zoya's voice, so speech starts as soon as the reply ends.

Device-untested: built and unit-tested in CI only.

## 2.5 (17) — Floating ball tap actually starts the mic

- Tapping the ball outside Zoya now opens an invisible, instant screen that starts listening and closes again. Android 11+ only lets a visible app start the mic, and Android 14+ crashed the whole app (also killing screen control and the ball) when the mic service was started from the overlay.
- The listener no longer crashes if Android refuses the mic in the background; it opens Zoya instead.
- Tapping while Zoya is already listening restarts a fresh listen right away, so the next words are heard without "Zoya".

## 2.4 (16) — New app icon + prettier floating ball

- New launcher icon: glowing pink/violet/cyan glass orb with Zoya's smiling face (adaptive icon + legacy/round mipmaps for every density). Web app manifest and favicon use the same art.
- Floating ball redrawn to match the icon: glossy glass bubble, slowly turning iridescent swirl, bright rim, soft two-tone glow, big shiny eyes / smiling lashed eyes, rosy cheeks, twinkling sparkles and a floating heart when happy or in love. Ball window enlarged to 100dp so the glow is not clipped.

## 2.3 (15) — Floating Zoya ball

- New floating Zoya ball on every screen outside the app (accessibility
  overlay, no extra permission; needs Zoya Screen Control ON).
- Tap the ball: mic turns on and your next words go straight to Zoya (no need
  to say "Zoya"). Tap while she talks: she stops. Hold: opens Zoya. Drag to
  move; it sticks to the nearest side.
- The ball has a little face and colour that follow Zoya's mood from what she
  says: calm, happy, love, sad, excited, caring. It shows listening ripples,
  grows with your voice, orbits dots while thinking, moves its mouth while
  speaking, and sleeps when Zoya isn't listening.
- Settings: "Floating Zoya ball" switch to turn it off.

## 2.2 (14) — New natural voice server

- Zoya's natural female voice now comes from the new Zoya Warm Hindi Voice
  server (zoya-warm-hindi-voice.lovable.app). Paste its token in Settings
  (voice token field). Without a working token the free Swara voice speaks.

## 2.1 (13) — Hindi-name taps, messages, search-and-open, free Swara voice

- Taps by name now work when you speak Hindi: "राहुल पर क्लिक करो" finds
  "Rahul" on screen (sound-alike matching, all recognizer alternatives tried).
- New: "Zoya, Rahul ko message karo ki kal milte hain" / "mummy ko hello bhejo"
  finds the contact, opens the WhatsApp chat (SMS if no WhatsApp) and presses
  Send. Weak name matches only fill the message so you press Send yourself.
  "message bhejo ..." / "... likh kar bhejo" sends in the chat on screen.
  Sending always needs the wake word "Zoya" so background talk never sends.
- New: "arijit singh likh ke open karo" / "lofi search karke chalao" types in
  the search box and opens the result; "WhatsApp mein Rahul ki chat kholo".
- "X kholo" taps X on screen when X is not an app.
- Voice: free natural female voice Swara (Microsoft Edge neural voice
  hi-IN-SwaraNeural) built in, no server/token/key. The Khushi server is
  still used first when its token works and is skipped for a while when it fails.

## 2.0 (12) — Tap, mic and call fixes

- Taps now hit like a real finger at the element's visible centre (works in
  WhatsApp and other apps that ignored the old click); falls back to the
  accessibility click. Taps go to the app on screen, not the keyboard or overlay.
- Understands "first chat ko click karo", "pehli chat kholo", "last message par
  click karo", "Rahul ki chat kholo".
- Background mic no longer goes quiet: a watchdog recreates a stuck recognizer,
  broken recognizers are rebuilt, listening pauses during phone calls and comes back.
- Leaving Zoya (Home, opening an app) keeps listening; the in-app mic no longer
  stops the background listener; "band karo" is remembered.
- Calls: phone contacts are searched, "haan" by voice confirms the call (also
  from other apps), calls start while Zoya is in the background, and without
  call permission the dialer opens with the number.

## 1.8 (code 10): Whole-phone voice control

- Phone commands typed or spoken inside Zoya now act instead of going to
  the AI: "back karo", "thoda scroll karo neeche", "X par click karo",
  "pehle video par click karo", "WhatsApp kholo"/"व्हाट्सएप open karoge".
  Zoya steps back to the previous app and does it there, and keeps
  listening.
- Opening any app by voice starts background listening automatically when
  Screen Control is ON.
- "Zoya, kiska message khula hai" / "screen par kya hai" in any app: Zoya
  reads the visible text of that screen (only when asked) and answers.
- "Zoya <anything>" from another app goes to the full assistant.
- Zoya stops listening while she is speaking.
- AI no longer says it cannot open apps.
- Header no longer hides under the status bar (Android 15 edge-to-edge).
- Device status: NOT YET TESTED on a physical phone.

## 1.7 (code 9): Voice screen control

- New Accessibility service "Zoya Screen Control" plus a background
  listening service (microphone foreground service with a Stop
  notification). Say "screen control chalu karo" (or use Settings), then in
  any app: "neeche/upar scroll karo", "<text> par click karo", "pehle video
  par click karo", "peeche jao", "home jao", "<text> likho",
  "<text> search karo", "<app> kholo", "band karo".
- Glowing screen edge while Zoya is listening.
- The user chose this knowing Play Protect warns on install of apps with an
  Accessibility service.
- Device status: NOT YET TESTED on a physical phone.

## 1.6 (code 8): Khushi voice token built in

- The Khushi natural voice token is built into the APK by CI from the
  GitHub secret `KHUSHI_APP_TOKEN` (never committed). No Settings entry
  needed; a token saved in Settings still overrides it.
- YouTube now plays the first matching video instead of stopping at search:
  the resolver fetches the desktop results page (the mobile page escaped
  its JSON so no video was found) and prefers real result entries.
- Hindi commands like "youtube par न्यू सॉन्ग प्ले कर दो" or "केसरिया चला
  दो" now give a clean song name (play/chala do/baja do are stripped).
- Device status: NOT YET TESTED on a physical phone.

## 1.5 (code 7): Installs without turning off Play Protect

- Removed the Accessibility service (Play Protect blocks sideloaded apps
  that declare one). WhatsApp now opens the chat with the message written;
  the user taps Send.
- Multi-step commands wait until the user comes back to Zoya (Back button)
  before running the next step.
- Device status: NOT YET TESTED on a physical phone.

## 1.4 (code 6): Phone agent + natural Khushi voice

Completed:
- Direct calls by name: "Rahul ko call karo" looks up the phone's contacts
  (READ_CONTACTS) and calls with ACTION_CALL. Ambiguous names ask for the
  full name.
- WhatsApp auto-send: opens the chat with the message and, when the
  "Zoya AI Agent" accessibility service is ON, presses Send once and brings
  Zoya back. Without it, the message is prefilled and the user taps Send.
- Multi-step commands joined with phir / aur phir / uske baad / then; steps
  run one after another, YouTube/app-opening steps run last, and Zoya
  reports a result per step.
- Natural female voice from the Khushi Warm Voice server (Leda), sentence
  by sentence with prefetch and phone cache. The app token is entered once
  in Settings and stored only in app-private storage; Android TTS remains
  the fallback.
- Device status: NOT YET TESTED on a physical phone.

## Single-Zoya identity + action safety (CI verification appended in COMPLETE_STATUS_REPORT.md)

Completed:
- Removed remaining Jarvis/Neelima app-code remnants (voice token,
  dead mode-suffix helper, categorize keyword); single Zoya AI only.
- Removed fake default Mom=112 contact (only Emergency 112 preset).
- YouTube native-callback 12s watchdog: timeouts now log/record/
  surface real failures instead of silently stopping after speech.
Pending: on-phone voice/playback/call/send tests.

## Action execution fix — verified YouTube playback intent, real error logging, deferred outcomes (CI verification appended in COMPLETE_STATUS_REPORT.md)

Completed:
- Full voice→intent trace fixed: central normalization incl.
  Devanagari पर/चलाओ/बजाओ/सुनाओ; more YouTube phrasings.
- YouTube: resolves first video and opens WATCH intent in the app
  (search/browser fallbacks), Logcat ZoyaAction logging, JS outcome
  recorded only from native callback. JVM unit tests added.
Pending: on-phone playback/call/send verification (device-untested).

## Voice fix milestone — central normalization, call confirmation, SMS (CI verification appended in COMPLETE_STATUS_REPORT.md)

Completed:
- normalizeVoiceCommand applied once in handleCommand (typed + native
  + Web SpeechRecognition); "YouTube kholo"/"Open YouTube"/Devanagari
  open-only routing; sole-verb YouTube queries fixed.
- Calls require an explicit in-chat Call-button confirmation tap
  before ACTION_CALL; WhatsApp/SMS prepare messages for review +
  user Send tap (never silent).
- versionCode 5 (versionName 1.3), same permanent release signer.
Pending: CI run verification + on-phone tests listed in
COMPLETE_STATUS_REPORT.md (Final Voice Fix section).

## Unreleased — Permanent release signing (CI verification pending at commit time)

Completed:
- Permanent RSA release keystore generated (validity ~27 years); its
  public SHA-256 fingerprint is recorded in Zoya-Progress.md. Private
  key + passwords stored ONLY in GitHub Secrets
  (`RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD`,
  `RELEASE_KEY_PASSWORD`, `RELEASE_KEY_ALIAS`) and in a local
  credentials backup outside the repo (`~/zoya-signing/`, chmod 600).
- `app/build.gradle`: conditional `signingConfigs.release` from env
  vars; debug builds unchanged. versionCode 3→4, versionName 1.2→1.3.
- CI: decode keystore from Secrets → `assembleDebug` (preserved) →
  `assembleRelease` (signed) → `apksigner verify --print-certs` →
  upload artifact + publish versioned release asset.
- Root cause this fixes: every CI debug APK previously had a different
  ephemeral debug signer, so updates always failed with
  "App not installed" unless the old app was uninstalled first.
  Users must uninstall any older debug-signed build ONCE; releases
  from this milestone onward update in place.

Pending:
- Confirm CI run is green and its signer fingerprint equals the local
  release fingerprint (appended after push).
- On-phone install/update test by the user (device-untested label
  remains until then).

## Previous milestones (see Zoya-Progress.md for detail)

- JARVIS J1–J4: YouTube playback bridge (Hindi/Hinglish), WhatsApp
  prefill-send with confirmation, direct ACTION_CALL calls,
  Jarvis/Neelima modes + Neelima voice priority.
- Advanced A1–A4: architecture doc, Master Agent registries/routing,
  memory v2 + tasks + outcomes loop, multi-result research, text files.
- Continuation B1–B5: streaming responses, vision, ZIP/DOCX/XLSX/
  PDF-basic parsers, Android Calendar, JS coding sandbox,
  notifications, duplicate-call guard.
- Still pending across milestones: on-device verification of voice/
  YouTube/WhatsApp/call/calendar/notification/sandbox/vision/file
  flows; Gemini/OpenAI live calls with the user's own key; Khushi or
  other external TTS comparison (no endpoint/pricing available);
  scanned/complex/encrypted document parsers + dedicated OCR;
  full-project coding workspace; encrypted-at-rest activation
  (key-recovery UX decision); smart-home; backend key proxy.
