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

## Stage 2 — Gemini 404 fix (planned)
- Model selector + 404/403 fallback chain, `google_search` REST tool field
  for Gemini 3.x, agent-mode retry without grounding on free-tier failures.

## Stage 3 — Microphone permission + voice input/output fixes (planned)
- RECORD_AUDIO request before native recognizer, listening-cancel state fix,
  manifest recognizer visibility.

## Stage 4 — Agent Brain, persistent memory, feedback improvements (planned)
- Structured plan summary/verification, relevance-ranked memory retrieval,
  memory edit/export, feedback with (secret-filtered) context.

## Stage 5 — Hindi female voice selection + Test Voice (planned)
- Scored voice matching (exact locale + female-name/metadata hints) in
  Kotlin and web fallback, TTS status diagnostic shown by Test Voice.

## Stage 6 — Automated tests + APK build (planned)
- Extended static tests per stage; final `assembleDebug` locally and via CI.
  On-device checks remain explicitly unverified until run on a phone.
