# Zoya AI — Progress Log (branch: zoya-agent-improvements)

Verified = actually run/observed here. Unverified = needs a real Android
device and/or a valid provider API key (never commit or share keys).
`main` is never modified and the PR is never merged from this work.

## Stage 0 — Inspection + reconcile remote (done)
- Verified: inspected full repo (WebView shell, web app, Gemini/OpenAI calls,
  native TTS/recognizer bridges, memory, agent, build, CI). Local was
  `5f64bcd`, remote `3d10a16` (asset-sync fix, CI success run 48728028174).
- Verified: backed up pre-change files outside the repo; `git fetch` +
  fast-forward to `3d10a16` (1 commit, asset `index.html` only). Root and
  Android asset `index.html` byte-identical after ff (`cmp` passes).
- Unverified: on-device mic/TTS and live Gemini (no device/emulator here;
  `adb devices` empty).

## Stage 1 — Single source of truth for web assets (done)
- Root `index.html`, `sw.js`, `manifest.json`, `icon.svg` are the only
  editable copies. `scripts/sync-android-assets.py` copies root -> assets
  (or `--check` verifies); Gradle task `syncWebAssets` (hooked to `preBuild`
  in `app/build.gradle`) re-copies before packaging, so an APK cannot
  silently ship stale assets. CI runs the sync check + unit tests before
  building. Added `.gitignore` for build outputs.
- Verified: sync script run (asset `sw.js` refreshed from root; functional
  content unchanged), `node --check` on both inline scripts, initial unit
  tests pass (see Stage 1 test run in commit/PR description).
- Unverified: GitHub Actions result for this exact commit (checked after push).

## Stage 2 — Gemini 404 fix (done, live call unverified)
- Root cause assessment: `gemini-3.5-flash-lite` is a real stable model
  (official docs), so a 404 with a valid key is per-key/project model
  access, not a URL typo. Auth (`?key=` and `x-goog-api-key`) both valid.
- Fix: Settings now has a Gemini model selector (persisted as
  `settings.geminiModel`, default `gemini-3.5-flash-lite`). `callCloudAi`
  tries the selected model, then fallbacks (3.5-flash-lite, 3.6-flash,
  3.8-flash, 2.5-flash-lite) on 404/403, and surfaces the last Google error
  detail incl. model name. Agent grounding now uses the raw-REST field
  `google_search` (was SDK spelling `googleSearch`) and retries the same
  model without tools if grounding is unavailable for the key/tier.
- Verified: unit tests (fallback chain, REST field, header auth), JS syntax.
- Unverified: a live successful Gemini call — requires the user's own valid
  key on a device/network; dummy-key probes return 400 API_KEY_INVALID for
  every model, proving auth is checked before model existence.

## Stage 3 — Microphone permission + voice input/output fixes (done, device unverified)
- Kotlin native recognizer now requests RECORD_AUDIO itself (new request
  code 4104, pending language preserved, recognizer launched on grant via
  extracted `launchRecognizer()`; denial reports a specific JS error).
  Previously only the WebChromeClient web-permission path requested it,
  which the APK's native bridge bypasses.
- Manifest `<queries>` now also declares `RECOGNIZE_SPEECH` visibility.
- JS: `nativeListening` flag prevents a second orb tap from launching a
  second system recognizer while one is open; cleared on result/error.
- Verified: unit tests, JS syntax, Kotlin compiles (`compileDebugKotlin`).
- Unverified: actual mic capture / recognizer behaviour on a phone.

## Stage 4 — Agent Brain, persistent memory, feedback improvements (planned)
- Structured plan summary/verification, relevance-ranked memory retrieval,
  memory edit/export, feedback with (secret-filtered) context.

## Stage 5 — Hindi female voice selection + Test Voice (planned)
- Scored voice matching (exact locale + female-name/metadata hints) in
  Kotlin and web fallback, TTS status diagnostic shown by Test Voice.

## Stage 6 — Automated tests + APK build (planned)
- Extended static tests per stage; final `assembleDebug` locally and via CI.
  On-device checks remain explicitly unverified until run on a phone.
