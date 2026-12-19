# Zoya AI — Architecture & Repository Audit

Status key: **Implemented** = code exists and is covered by automated
tests/build here. **Device-pending** = code-path exists but needs a real
phone. **Not implemented** = dependency or native module still required
(never faked as working).

## 1. Repository layout (Phase 1 audit)

| Path | Role |
|---|---|
| `index.html` (repo root) | **Single source of truth** for the web app (UI, Master Agent routing, local tools, memory, tasks, file intelligence). Edited only here. |
| `app/src/main/assets/*` | Generated copies of root web files. Kept in sync by `scripts/sync-android-assets.py`, CI `--check`, and Gradle `syncWebAssets` task. Never edit directly. |
| `app/src/main/java/com/zoya/ai/MainActivity.kt` | Native Android shell: WebView + asset loader, permission flows, native bridges (TTS, speech recognition, YouTube playback, phone calls). |
| `app/src/main/AndroidManifest.xml` | Permissions (INTERNET, RECORD_AUDIO, CALL_PHONE), package visibility queries (TTS, recognizer, YouTube, WhatsApp). |
| `tests/test_zoya_static.py` | Unit/static + Node-executed pure-logic tests. CI runs them. |
| `scripts/sync-android-assets.py` | Asset synchronization (--check in CI). |
| `.github/workflows/build-android-apk.yml` | Sync check → JS syntax → unit tests → JDK17/Gradle 8.9 → `assembleDebug` → artifact + `zoya-latest` release APK. |
| `Zoya-Progress.md` / `Zoya-Status.md` | Step-by-step development record / concise status. |

Dependencies: `androidx.webkit:webkit:1.12.1` only. No database (browser
`localStorage`), no backend server, no background service, no analytics.
Provider calls (Gemini/OpenAI) go directly from the WebView with the
user's own key. CDN: Tailwind + Google Fonts (internet required).

## 2. Runtime architecture

```
User (text / voice screen)
  → handleCommand()  — Master Agent entry point
      ├─ memory commands (save/show/forget/search) → Memory store
      ├─ task commands (add/list/done/delete)      → Tasks store
      ├─ "Agent execute ..."                        → tool allow-list only
      ├─ "Agent ..." (planning)                     → callCloudAi(mode=agent)
      │     classifyTask() routing (intent/agents/tools) injected into prompt
      ├─ routines                                   → tryLocalCommand(each)
      ├─ tryLocalCommand()                          → SOS/link/phone/WhatsApp/
      │     YouTube/Call/search/time/battery/timer/vibrate/open/calculator
      └─ callCloudAi()                              → Gemini (model fallback
            404/403, google_search grounding in agent mode) or OpenAI
            chat completion; offline Wikipedia/Google fallback without key
  → addMessage() (DOM text nodes) + rememberChat()
  → speakText() → native Android TTS bridge (sentence-chunked spoken
    replies, scored voice incl. Neelima priority) or Web SpeechSynthesis
  → recordTaskOutcome() (intent + success only, no message content)
```

Voice input: voice-conversation overlay → native `SpeechRecognizer`
(partial results, RMS level) with RecognizerIntent fallback, or Web
`SpeechRecognition`. RECORD_AUDIO is requested by the native path.

Master Agent (`classifyTask` + registries): deterministic local routing
(intent → specialized agents → allowed tools) injected into the LLM
planner prompt in agent mode and used for outcome recording. It is not
a second LLM call per message, deliberately: lower latency/cost and
predictable behaviour. Specialized agents are capabilities of this one
pipeline, not separate processes:

| Agent | Status | Backed by |
|---|---|---|
| Master Orchestrator | Implemented (local router) | `classifyTask`, `handleCommand` verification |
| Planning | Implemented | agent-mode prompt + `summarizeAgentPlan` |
| Research | Implemented (limited) | Wikipedia OpenSearch + summary (related titles) + Gemini grounding (paid tier) |
| Memory | Implemented (local) | saved memories, categories, relevance retrieval, search |
| Automation | Implemented (allow-list) | timer/time/battery/vibrate/YouTube/WhatsApp/Call tools |
| File & Document | Text + basic binary | Settings file picker: TXT/MD/JSON/CSV/code analysis, ZIP/DOCX/XLSX/PDF-basic text extraction, preview-to-chat (scanned/complex docs Pending, clearly messaged) |
| Coding | Limited (JS sandbox) | Settings JS runner in a no-bridge sandboxed iframe (explicit Run only); full project editing needs a native workspace module + approval policy |
| Testing/QA | In CI/dev only | unit tests + Actions build run in the pipeline, not on-device |
| Security | Policy layer | tool allow-lists, secret rejection, confirmations (no separate runtime) |

## 3. Data stores (all device-local, unencrypted — see §5)

| Key | Content | Cap |
|---|---|---|
| `zoya_web_settings_v2` | names, provider, model, **API key**, language, voice, mode | — |
| `zoya_web_chat_v1` | short-term transcript | 50 |
| `zoya_web_memory_v1` | long-term approved memories (+category) | 50 |
| `zoya_tasks_v1` | unfinished/done tasks | 100 |
| `zoya_web_feedback_v1` | helpful/not-helpful + filtered context snippet | 40 |
| `zoya_task_outcomes_v1` | intent + success + time (audit/learning) | 50 |
| `zoya_web_contacts_v2`, `zoya_web_routines_v2`, `zoya_web_pin_v2` | contacts, routines, PIN (deterrent only) | — |

## 4. Tool permission model (Phase 6)

Every tool has a registry entry `{name, permission, confirmation}`:
YouTube (external-app intent), WhatsApp (prefill + Send tap inside
WhatsApp — silent sending is not compliant/possible), Phone call
(CALL_PHONE runtime permission, then ACTION_CALL), timer/battery/
vibrate/time (local, no permission), web search (network), memory/
tasks/file-read (local only), LLM planning/chat (user's provider key).
Model-generated action tags never execute SOS/timers/calls directly;
`Agent execute` is allow-listed; external links require a user tap.

## 5. Security review (Phase 10, honest limitations)

- API keys live in `localStorage`, sent from the browser. Acceptable for
  personal/test builds only; production needs a backend proxy. Keys are
  never committed or logged here, and memory saving rejects
  password/PIN/OTP/API-key-shaped text.
- Local data (chat/memory/tasks/contacts/PIN) is **not encrypted**.
  `android:allowBackup="false"` and cleartext traffic is disabled, but
  anyone with device/app-data access can read `localStorage`. PIN is a
  UI deterrent, not a vault.
- No credentials in source: verified by count-only secret-shape scan in
  tests and an empty repo history for key patterns.
- Tool restrictions, confirmations and permission prompts are in code;
  audit trail is the capped outcomes log (no message content stored).
- Deletion controls exist for chat, memories, feedback, outcomes,
  tasks (done-clear), contacts and routines.

## 6. Known pending dependencies

- **Device:** YouTube playback start, WhatsApp send tap flow, live calls,
  voice naturalness/latency values, SpeechRecognizer behaviour.
- **Credentials:** live Gemini/OpenAI verification (user's own key);
  Gemini Search grounding requires a paid tier for 3.5 Flash-Lite.
- **Not yet built:** advanced document parsing (scanned/encrypted/
  complex PDF/DOCX/XLSX), dedicated OCR (LLM vision via picker exists),
  full-project coding workspace, encrypted-at-rest activation (needs a
  PIN/passphrase key-recovery UX decision), light theme, khushi/other
  external TTS service comparison (no endpoint/pricing available here),
  smart-home integrations (no hub/protocol available).
- **Backend:** secure key proxy + encrypted sync if ever distributed.
