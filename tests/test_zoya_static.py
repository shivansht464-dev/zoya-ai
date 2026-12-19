"""Static/regression tests for Zoya (no device, no network, no secrets).

These verify invariants in the shipped sources: asset sync, JS syntax,
no hardcoded key-shaped secrets, and the Android manifest/bridge wiring.
They do NOT prove on-device voice or a live Gemini call works.
"""
import pathlib
import re
import subprocess
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parent.parent
INDEX = (ROOT / "index.html").read_text(encoding="utf-8")
ASSET_INDEX = (ROOT / "app/src/main/assets/index.html").read_text(encoding="utf-8")
KOTLIN = (ROOT / "app/src/main/java/com/zoya/ai/MainActivity.kt").read_text(encoding="utf-8")
MANIFEST = (ROOT / "app/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
WORKFLOW = (ROOT / ".github/workflows/build-android-apk.yml").read_text(encoding="utf-8")


def inline_scripts(html):
    return [s for s in re.findall(r"<script\b[^>]*>(.*?)</script\s*>", html, flags=re.I | re.S) if s.strip()]


class TestAssetSync(unittest.TestCase):
    def test_root_and_android_index_identical(self):
        self.assertEqual(INDEX, ASSET_INDEX)

    def test_all_web_files_in_sync(self):
        for name in ["index.html", "sw.js", "manifest.json", "icon.svg"]:
            self.assertEqual((ROOT / name).read_bytes(),
                             (ROOT / "app/src/main/assets" / name).read_bytes(), name)

    def test_js_syntax(self):
        for i, script in enumerate(inline_scripts(INDEX)):
            with tempfile.NamedTemporaryFile("w", suffix=".js", delete=False, encoding="utf-8") as f:
                f.write(script)
                path = f.name
            result = subprocess.run(["node", "--check", path], capture_output=True, text=True)
            self.assertEqual(result.returncode, 0, f"inline script {i}: {result.stderr}")

    def test_command_and_pin_regex_escaping(self):
        self.assertIn(r"\s*(.+)", INDEX)
        self.assertIn(r"\d{4,6}", INDEX)
        self.assertIn(r"\b", INDEX)
        self.assertNotIn(r"\\s*", INDEX)
        self.assertNotIn(r"\\d{4,6}", INDEX)


class TestSecrets(unittest.TestCase):
    def test_no_hardcoded_key_shaped_secrets(self):
        for path in ROOT.rglob("*"):
            if ".git" in path.parts or "tests" in path.parts or not path.is_file():
                continue
            try:
                text = path.read_text(encoding="utf-8", errors="ignore")
            except OSError:
                continue
            self.assertIsNone(re.search(r"AIza[0-9A-Za-z_-]{20,}", text), str(path))
            self.assertIsNone(re.search(r"sk-[A-Za-z0-9]{20,}", text), str(path))


class TestAndroidWiring(unittest.TestCase):
    def test_manifest_permissions_and_tts_visibility(self):
        self.assertIn("android.permission.INTERNET", MANIFEST)
        self.assertIn("android.permission.RECORD_AUDIO", MANIFEST)
        self.assertIn("android.intent.action.TTS_SERVICE", MANIFEST)

    def test_native_voice_bridge_surface(self):
        for name in ["fun speak(", "fun stopSpeaking(", "fun startListening("]:
            self.assertIn(name, KOTLIN)
        self.assertIn("ZoyaNativeVoice", INDEX)
        self.assertIn("TextToSpeech", KOTLIN)
        self.assertIn("RecognizerIntent.ACTION_RECOGNIZE_SPEECH", KOTLIN)

    def test_native_mic_permission_flow(self):
        self.assertIn("nativeSpeechPermissionRequest", KOTLIN)
        self.assertIn("pendingNativeSpeechLanguage", KOTLIN)
        self.assertIn("launchRecognizer", KOTLIN)
        self.assertIn("android.speech.action.RECOGNIZE_SPEECH", MANIFEST)
        self.assertIn("nativeListening", INDEX)

    def test_js_voice_paths_present(self):
        self.assertIn("hasNativeTts", INDEX)
        self.assertIn("webkitSpeechRecognition", INDEX)
        self.assertIn("testVoiceBtn", INDEX)

    def test_build_config(self):
        app_gradle = (ROOT / "app/build.gradle").read_text(encoding="utf-8")
        self.assertIn("syncWebAssets", app_gradle)
        self.assertIn("minSdk 24", app_gradle)
        self.assertIn("targetSdk 35", app_gradle)

    def test_ci_gates(self):
        self.assertIn("sync-android-assets.py --check", WORKFLOW)
        self.assertIn("unittest discover", WORKFLOW)
        self.assertIn("assembleDebug", WORKFLOW)


class TestGeminiFix(unittest.TestCase):
    def test_model_selector_and_fallback_chain(self):
        self.assertIn('id="setGeminiModel"', INDEX)
        for model in ["gemini-3.5-flash-lite", "gemini-3.6-flash",
                      "gemini-3.8-flash", "gemini-2.5-flash-lite"]:
            self.assertIn(model, INDEX)
        self.assertIn("geminiModel", INDEX)
        # 404/403 model-access errors fall through to the next model.
        self.assertIn("res.status === 404 || res.status === 403", INDEX)

    def test_rest_grounding_field_is_google_search(self):
        self.assertIn("{ google_search: {} }", INDEX)
        self.assertNotIn("{ googleSearch: {} }", INDEX)

    def test_agent_grounding_fallback_without_tools(self):
        self.assertIn("groundingAttempts", INDEX)
        self.assertIn("Live Google Search grounding is unavailable", INDEX)

    def test_api_key_sent_in_header_not_url(self):
        self.assertNotIn("generateContent?key=", INDEX)
        self.assertIn("'x-goog-api-key': settings.apiKey", INDEX)


class TestAgentMemoryFeedbackStage4(unittest.TestCase):
    def test_agent_plan_verification(self):
        self.assertIn("function summarizeAgentPlan", INDEX)
        self.assertIn("Plan structure verified", INDEX)
        self.assertIn("Plan verification", INDEX)

    def test_relevance_ranked_memory_retrieval(self):
        self.assertIn("function getLearningContext(promptText)", INDEX)
        self.assertIn("getLearningContext(prompt)", INDEX)
        self.assertIn("slice(0, 10)", INDEX)

    def test_memory_edit_and_export(self):
        self.assertIn("editingMemoryId", INDEX)
        self.assertIn("Update Memory", INDEX)
        self.assertIn('id="exportMemoryBtn"', INDEX)
        self.assertIn("zoya-memories.json", INDEX)

    def test_feedback_with_secret_filtered_context(self):
        self.assertIn("function recordFeedback(rating, contextText)", INDEX)
        self.assertIn("entry.context = cleanContext", INDEX)
        self.assertIn("recordFeedback('helpful', p.textContent)", INDEX)


class TestVoiceStage5(unittest.TestCase):
    def test_kotlin_scored_voice_selection_and_status(self):
        self.assertIn("maxByOrNull", KOTLIN)
        self.assertIn("feminineTokens", KOTLIN)
        self.assertIn("fun ttsStatus(", KOTLIN)
        self.assertIn("isLanguageAvailable", KOTLIN)

    def test_web_voice_scoring_and_test_voice_status(self):
        self.assertIn("scoreVoice", INDEX)
        self.assertIn('id="voiceStatusText"', INDEX)
        self.assertIn("ZoyaNativeVoice.ttsStatus", INDEX)
        self.assertIn("Android TTS ready", INDEX)


class TestVoiceScreenStage6(unittest.TestCase):
    def test_dedicated_voice_screen_ui(self):
        for element_id in ["voiceScreen", "voiceWaveform", "voiceStateText",
                           "voiceTranscript", "voiceReplyText", "voiceStopBtn",
                           "voiceRetryBtn", "voiceCloseBtn", "voiceDiagBtn"]:
            self.assertIn(f'id="{element_id}"', INDEX)
        self.assertIn("voiceBarPulse", INDEX)
        self.assertIn("openVoiceScreen", INDEX)
        self.assertIn("closeVoiceScreen", INDEX)
        self.assertIn("startVoiceTurn", INDEX)

    def test_live_transcription_and_level_callbacks(self):
        self.assertIn("onZoyaNativeSpeechPartial", INDEX)
        self.assertIn("onZoyaNativeSpeechLevel", INDEX)
        self.assertIn("SpeechRecognizer", KOTLIN)
        self.assertIn("onPartialResults", KOTLIN)
        self.assertIn("onRmsChanged", KOTLIN)
        self.assertIn("fun stopListening(", KOTLIN)

    def test_naturalness_and_latency_instrumentation(self):
        self.assertIn("QUEUE_ADD", KOTLIN)
        self.assertIn("Doctor", INDEX)  # abbreviation expansion for speech
        self.assertIn("lastTtsLatencyMs", INDEX)
        self.assertIn("lastTurnLatencyMs", INDEX)
        self.assertIn("performance.now()", INDEX)

    def test_engine_inspection_in_status(self):
        self.assertIn("defaultEngine", KOTLIN)
        self.assertIn("engines", KOTLIN)
        self.assertIn("hindiVoiceNames", KOTLIN)
        self.assertIn("currentVoiceDiagnostic", INDEX)

    def test_khushi_comparison_recorded_pending(self):
        progress = (ROOT / "Zoya-Progress.md").read_text(encoding="utf-8")
        self.assertIn("Khushi", progress)
        self.assertIn("Pending", progress)


class TestVoiceParsersAndYoutube(unittest.TestCase):
    def test_pure_parsers_behaviour(self):
        start = INDEX.index("// ===PURE-TESTABLE-START===")
        end = INDEX.index("// ===PURE-TESTABLE-END===")
        code = INDEX[start:end]
        script = code + """
const assert = require('assert');
assert.strictEqual(normalizePhoneDigits('98765 43210'), '919876543210');
assert.strictEqual(normalizePhoneDigits('+91 98765-43210'), '919876543210');
assert.strictEqual(normalizePhoneDigits('0044 20 7946 0958'), '442079460958');
assert.strictEqual(normalizePhoneDigits(''), '');
assert.strictEqual(extractPhoneNumber('call 98765 43210 karo'), '919876543210');
assert.deepStrictEqual(parseWhatsAppCommand('WhatsApp Rahul: hello dost'), {target: 'Rahul', message: 'hello dost'});
assert.deepStrictEqual(parseWhatsAppCommand('Rahul ko WhatsApp par bhejo: kal milte hain'), {target: 'Rahul', message: 'kal milte hain'});
assert.deepStrictEqual(parseWhatsAppCommand('Rahul ko whatsapp karo hello dost'), {target: 'Rahul', message: 'hello dost'});
assert.deepStrictEqual(parseWhatsAppCommand('whatsapp Mom'), {target: 'Mom', message: ''});
assert.strictEqual(parseWhatsAppCommand('hello'), null);
assert.strictEqual(normalizeVoiceCommand('ओपन यूट्यूब'), 'open youtube');
assert.strictEqual(normalizeVoiceCommand('यूट्यूब खोलो'), 'youtube kholo');
assert.strictEqual(normalizeVoiceCommand('मम्मी को कॉल करो'), 'mummy ko call karo');
assert.strictEqual(parseCallCommand('Mom ko call karo'), 'Mom');
assert.strictEqual(parseCallCommand('call 9876543210'), '9876543210');
assert.strictEqual(parseCallCommand('9876543210 par call karo'), '9876543210');
assert.strictEqual(parseCallCommand('time kya hai'), null);
assert.strictEqual(parseYoutubeCommand('YouTube par Arijit Singh chalao'), 'Arijit Singh');
assert.strictEqual(parseYoutubeCommand('Kesariya play karo'), 'Kesariya');
assert.strictEqual(parseYoutubeCommand('tum play karo'), null);
assert.strictEqual(parseYoutubeCommand('open youtube'), null);
assert.strictEqual(parseYoutubeCommand('youtube par न्यू सॉन्ग प्ले कर दो'), 'new song');
assert.strictEqual(parseYoutubeCommand('यूट्यूब पर केसरिया चला दो'), 'केसरिया');
assert.strictEqual(parseYoutubeCommand('Kesariya play kar do'), 'Kesariya');
assert.strictEqual(parseYoutubeCommand('youtube pe arijit singh ke gaane'), 'arijit singh ke gaane');
assert.strictEqual(classifyTask('YouTube par Kesariya chalao').intent, 'youtube');
assert.strictEqual(classifyTask('WhatsApp Rahul: hello').intent, 'whatsapp');
assert.strictEqual(classifyTask('Mom ko call karo').intent, 'call');
assert.strictEqual(classifyTask('agent plan this trip').intent, 'plan');
assert.strictEqual(classifyTask('search Taj Mahal').intent, 'research');
assert.strictEqual(classifyTask('memory search cats').intent, 'memory');
assert.strictEqual(classifyTask('hello how are you').intent, 'chat');
assert.ok(MASTER_AGENTS.length >= 8);
assert.strictEqual(MASTER_AGENTS.find(a => a.id === 'coding').status, 'limited');
assert.ok(TOOL_REGISTRY.find(t => t.name === 'phone.call').permission.includes('CALL_PHONE'));
assert.strictEqual(categorizeMemory('Mujhe Hindi mein jawab pasand hain'), 'preference');
assert.strictEqual(categorizeMemory('Zoya app ka bug fix karna hai'), 'project');
assert.strictEqual(categorizeMemory('Kal report wala task pending hai'), 'task');
assert.strictEqual(categorizeMemory('Mera naam Rahul hai'), 'fact');
assert.strictEqual(categorizeMemory('Aaj mausam achha hai'), 'general');
assert.deepStrictEqual(parseTaskCommand('task add kal report bhejni hai'), {action: 'add', text: 'kal report bhejni hai'});
assert.deepStrictEqual(parseTaskCommand('task done 2'), {action: 'done', index: 2});
assert.deepStrictEqual(parseTaskCommand('mere tasks dikhao'), {action: 'list'});
assert.strictEqual(parseTaskCommand('hello'), null);
const oc = summarizeOutcomes([{intent: 'call', success: false}, {intent: 'call', success: true}, {intent: 'chat', success: true}]);
assert.strictEqual(oc.failed, 1);
assert.strictEqual(oc.byIntent.call.failed, 1);
assert.strictEqual(classifyTask('task add kal milna hai').intent, 'task');
assert.deepStrictEqual(parseOpenSearch(['taj', ['Taj Mahal', 'Taj Mahal Palace'], [], ['u1', 'u2']]), {titles: ['Taj Mahal', 'Taj Mahal Palace'], urls: ['u1', 'u2']});
assert.deepStrictEqual(parseOpenSearch(null), {titles: [], urls: []});
const fa = analyzeTextFile('data.json', '{"a":1}' + String.fromCharCode(10) + '{"b":2}');
assert.strictEqual(fa.jsonValid, false);
assert.strictEqual(fa.lines, 2);
const fb = analyzeTextFile('t.csv', 'a,b,c' + String.fromCharCode(10) + '1,2,3' + String.fromCharCode(10) + '4,5,6');
assert.strictEqual(fb.csvRows, 3);
assert.strictEqual(fb.csvCols, 3);
assert.strictEqual(analyzeTextFile('ok.json', '{"a":1}').jsonValid, true);
assert.strictEqual(parseStreamLine('data: {"candidates":[{"content":{"parts":[{"text":"Hello "}]}}]}', 'gemini'), 'Hello ');
assert.strictEqual(parseStreamLine('data: {"choices":[{"delta":{"content":"hi"}}]}', 'openai'), 'hi');
assert.strictEqual(parseStreamLine('data: [DONE]', 'openai'), '');
assert.strictEqual(parseStreamLine('not data', 'gemini'), '');
assert.strictEqual(parseStreamLine('data: {bad json', 'gemini'), '');
assert.strictEqual(validateImageForVision({name: 'a.png', mimeType: 'image/png', size: 100}).ok, true);
assert.strictEqual(validateImageForVision({name: 'a.jpg', mimeType: '', size: 100}).mimeType, 'image/jpeg');
assert.strictEqual(validateImageForVision({name: 'a.pdf', mimeType: 'application/pdf', size: 100}).ok, false);
assert.strictEqual(validateImageForVision({name: 'a.png', mimeType: 'image/png', size: 2000000}).reason, 'too-large');
async function runBinaryTests() {
  const zlib = require('zlib');
  const NL = String.fromCharCode(10);
  function makeZip(name, content, method) {
    const nameB = Buffer.from(name);
    const raw = Buffer.from(content);
    const data = method === 8 ? zlib.deflateRawSync(raw) : raw;
    const local = Buffer.alloc(30);
    local.writeUInt32LE(0x04034b50, 0); local.writeUInt16LE(method, 8); local.writeUInt32LE(data.length, 18); local.writeUInt16LE(nameB.length, 26);
    const central = Buffer.alloc(46);
    central.writeUInt32LE(0x02014b50, 0); central.writeUInt16LE(method, 10); central.writeUInt32LE(data.length, 20); central.writeUInt16LE(nameB.length, 28);
    const eocd = Buffer.alloc(22);
    eocd.writeUInt32LE(0x06054b50, 0); eocd.writeUInt16LE(1, 8); eocd.writeUInt16LE(1, 10); eocd.writeUInt32LE(central.length, 12); eocd.writeUInt32LE(30 + nameB.length + data.length, 16);
    return Buffer.concat([local, nameB, data, central, nameB, eocd]);
  }
  const toBuf = (b) => b.buffer.slice(b.byteOffset, b.byteOffset + b.byteLength);
  const docxXml = '<w:document><w:p><w:r><w:t>Hello DOCX</w:t></w:r></w:p></w:document>';
  const r1 = await extractZipText(toBuf(makeZip('word/document.xml', docxXml, 0)), ['word/document.xml']);
  assert.strictEqual(extractDocxText(r1.texts['word/document.xml']), 'Hello DOCX');
  const r2 = await extractZipText(toBuf(makeZip('word/document.xml', docxXml, 8)), ['word/document.xml']);
  assert.strictEqual(extractDocxText(r2.texts['word/document.xml']), 'Hello DOCX');
  const shared = parseSharedStrings('<sst><si><t>Name</t></si><si><t>Rahul</t></si></sst>');
  assert.deepStrictEqual(shared, ['Name', 'Rahul']);
  const rows = parseSheetValues('<sheetData><row><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c></row></sheetData>', shared);
  assert.deepStrictEqual(rows, ['Name | Rahul']);
  const pdfPlain = Buffer.from('%PDF-1.4' + NL + 'stream' + NL + '(Hello PDF) Tj' + NL + 'endstream');
  assert.strictEqual(await extractPdfText(toBuf(pdfPlain)), 'Hello PDF');
  const comp = zlib.deflateSync(Buffer.from('(Compressed PDF) Tj'));
  const pdfComp = Buffer.concat([Buffer.from('%PDF-1.4' + NL + 'stream' + NL), comp, Buffer.from(NL + 'endstream')]);
  assert.strictEqual(await extractPdfText(toBuf(pdfComp)), 'Compressed PDF');
}
assert.strictEqual(parseCallCommand('Mummy ko call karo'), 'Mummy');
assert.strictEqual(parseCallCommand('Mom ko call karo'), 'Mom');
assert.strictEqual(parseCallCommand(normalizeVoiceCommand('मम्मी को कॉल करो')), 'mummy');
assert.strictEqual(parseYoutubeCommand('YouTube kholo'), null);
assert.strictEqual(parseYoutubeCommand(normalizeVoiceCommand('यूट्यूब खोलो')), null);
assert.strictEqual(parseYoutubeCommand('Open YouTube'), null);
assert.deepStrictEqual(parseSmsCommand('sms Rahul: hello dost'), {target: 'Rahul', message: 'hello dost'});
assert.deepStrictEqual(parseSmsCommand('Rahul ko sms bhejo: meeting kal hai'), {target: 'Rahul', message: 'meeting kal hai'});
assert.strictEqual(parseSmsCommand('hello'), null);
assert.strictEqual(normalizeVoiceCommand('यूट्यूब पर केसरिया चलाओ'), 'youtube par केसरिया chalao');
assert.strictEqual(parseYoutubeCommand(normalizeVoiceCommand('यूट्यूब पर केसरिया चलाओ')), 'केसरिया');
assert.strictEqual(parseYoutubeCommand('play Kesariya on YouTube'), 'Kesariya');
assert.strictEqual(parseYoutubeCommand('Kesariya youtube par chalao'), 'Kesariya');
runBinaryTests().then(() => console.log('pure-ok')).catch(e => { console.error(e); process.exit(1); });
const nowFixed = new Date(2026, 11, 11, 9, 0, 0).getTime();
const r1 = resolveCalendarDateTime('kal 10 baje report meeting', nowFixed);
assert.strictEqual(r1.title, 'report meeting');
assert.strictEqual(new Date(r1.beginMs).getDate(), 12);
assert.strictEqual(new Date(r1.beginMs).getHours(), 10);
const r2 = resolveCalendarDateTime('aaj 5 PM gym', nowFixed);
assert.strictEqual(new Date(r2.beginMs).getHours(), 17);
assert.strictEqual(new Date(r2.beginMs).getDate(), 11);
const r3 = resolveCalendarDateTime('parso 9:30 baje doctor', nowFixed);
assert.strictEqual(new Date(r3.beginMs).getDate(), 13);
assert.strictEqual(new Date(r3.beginMs).getMinutes(), 30);
assert.deepStrictEqual(parseCalendarCommand('calendar dikhao'), {action: 'list', dayOffset: null});
assert.strictEqual(parseCalendarCommand('kal ke events').dayOffset, 1);
assert.strictEqual(parseCalendarCommand('calendar mein add karo: kal 10 baje meeting').action, 'add');
assert.strictEqual(parseCalendarCommand('hello'), null);
"""
        with tempfile.NamedTemporaryFile("w", suffix=".js", delete=False, encoding="utf-8") as f:
            f.write(script)
            path = f.name
        result = subprocess.run(["node", path], capture_output=True, text=True)
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("pure-ok", result.stdout)

    def test_youtube_bridge_and_intent(self):
        self.assertIn("fun playYoutube(", KOTLIN)
        self.assertIn("com.google.android.youtube", KOTLIN)
        self.assertIn("com.google.android.youtube", MANIFEST)
        self.assertIn("onZoyaYoutubeResult", INDEX)
        self.assertIn("parseYoutubeCommand", INDEX)


class TestWhatsAppAndCalls(unittest.TestCase):
    def test_whatsapp_message_prefill_and_normalization(self):
        self.assertIn("parseWhatsAppCommand(raw)", INDEX)
        self.assertIn("?text=${encodeURIComponent(waParsed.message)}", INDEX)
        self.assertIn("normalizePhoneDigits(rawPhone)", INDEX)
        self.assertIn("confirm karke Send dabayein", INDEX)

    def test_call_bridge_and_legacy_confirmation(self):
        # Explicit commands ("X ko call karo") now call directly through the
        # phone agent; the older Call-button flow remains as a fallback.
        self.assertIn("fun callPhone(", KOTLIN)
        self.assertIn("Intent.ACTION_CALL", KOTLIN)
        self.assertIn("callPermissionRequest", KOTLIN)
        self.assertIn("android.permission.CALL_PHONE", MANIFEST)
        self.assertIn("onZoyaCallResult", INDEX)
        self.assertIn("confirmCall", INDEX)
        self.assertIn("Confirm karke call karein", INDEX)
        self.assertIn("window.ZoyaNativeVoice.callPhone(local.confirmCall.number)", INDEX)

    def test_sms_prepare_review_send(self):
        self.assertIn("function parseSmsCommand", INDEX)
        self.assertIn("sms.prepare", INDEX)
        self.assertIn("Review SMS in Messaging app", INDEX)
        self.assertIn("?body=${encodeURIComponent(smsParsed.message)}", INDEX)

    def test_youtube_callback_watchdog_and_safe_defaults(self):
        self.assertIn("ytAnswered", INDEX)
        self.assertIn("callback timeout (12s)", INDEX)
        self.assertNotIn("{ id: 'c_1', name: 'Mom', phone: '112'", INDEX)

    def test_youtube_open_only_and_central_normalization(self):
        self.assertIn("const text = normalizeVoiceCommand(String(rawText", INDEX)
        self.assertIn("openApp('youtube')", INDEX)
        self.assertNotIn("Neelima-style", INDEX)


    def test_find_contact_mummy_alias_executed(self):
        start = INDEX.index("      function findContact(query) {")
        end = INDEX.index("      // ===PURE-TESTABLE-START===")
        code = INDEX[start:end]
        script = "let contacts = [{name: 'Mom', phone: '111'}, {name: 'Rahul', phone: '222'}];\n" + code + """
const assert = require('assert');
assert.strictEqual(findContact('Mummy').name, 'Mom');
assert.strictEqual(findContact('Mom').name, 'Mom');
assert.strictEqual(findContact('mom').name, 'Mom');
assert.strictEqual(findContact('Rahul').name, 'Rahul');
assert.strictEqual(findContact('Unknown'), undefined);
console.log('find-ok');
"""
        with tempfile.NamedTemporaryFile("w", suffix=".js", delete=False, encoding="utf-8") as f:
            f.write(script)
            path = f.name
        result = subprocess.run(["node", path], capture_output=True, text=True)
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("find-ok", result.stdout)


class TestSingleZoyaIdentity(unittest.TestCase):
    def test_no_legacy_mode_selector_or_mode_state(self):
        self.assertNotIn('id="setAssistantMode"', INDEX)
        self.assertNotIn("assistantMode", INDEX)
        self.assertIn("getEffectiveVoiceStyle", INDEX)
        self.assertNotIn("getModePromptSuffix", INDEX)
        self.assertNotIn("neelima", INDEX.lower())
        self.assertNotIn("jarvis", INDEX.lower())
        self.assertNotIn("neelima", KOTLIN.lower())
        self.assertNotIn("jarvis", KOTLIN.lower())
        # One assistant pipeline remains; no selectable Jarvis/Neelima modes.
        self.assertIn("async function callCloudAi", INDEX)
        self.assertIn("async function handleCommand", INDEX)
        self.assertNotIn("Neelima Mode", INDEX)
        self.assertNotIn("Jarvis Mode", INDEX)


class TestAdvancedMasterBrain(unittest.TestCase):
    def test_registries_and_routing_wired(self):
        self.assertIn("const MASTER_AGENTS", INDEX)
        self.assertIn("const TOOL_REGISTRY", INDEX)
        self.assertIn("function classifyTask", INDEX)
        self.assertIn("Master Agent routing:", INDEX)
        self.assertIn('id="agentsList"', INDEX)
        self.assertIn("renderAgentsAndTools", INDEX)

    def test_architecture_doc(self):
        arch = (ROOT / "ARCHITECTURE.md").read_text(encoding="utf-8")
        self.assertIn("Master Orchestrator", arch)
        self.assertIn("Security review", arch)
        self.assertIn("Not implemented", arch)


class TestAdvancedMemoryTasksOutcomes(unittest.TestCase):
    def test_memory_categories_and_search(self):
        self.assertIn("function categorizeMemory", INDEX)
        self.assertIn("category: categorizeMemory(clean)", INDEX)
        self.assertIn("memory search", INDEX)
        self.assertIn("Zoya Memory • Search", INDEX)

    def test_tasks_system(self):
        self.assertIn("STORAGE_TASKS", INDEX)
        self.assertIn('id="taskInput"', INDEX)
        self.assertIn('id="addTaskBtn"', INDEX)
        self.assertIn("function renderTasks", INDEX)
        self.assertIn("parseTaskCommand(text)", INDEX)

    def test_outcomes_audit_learning(self):
        self.assertIn("function recordTaskOutcome", INDEX)
        self.assertIn("recent task outcomes".lower(), INDEX.lower())
        self.assertIn('id="clearOutcomesBtn"', INDEX)
        self.assertIn("recordTaskOutcome('plan', true)", INDEX)


class TestAdvancedResearchAndFiles(unittest.TestCase):
    def test_multi_source_research(self):
        self.assertIn("action=opensearch", INDEX)
        self.assertIn("function parseOpenSearch", INDEX)
        self.assertIn("Related titles:", INDEX)

    def test_text_file_intelligence(self):
        self.assertIn('id="fileInput"', INDEX)
        self.assertIn('id="askFileBtn"', INDEX)
        self.assertIn("function analyzeTextFile", INDEX)
        self.assertIn("ye format abhi supported nahi hai", INDEX)
        self.assertIn("function parseZipEntries", INDEX)
        self.assertIn("function extractZipText", INDEX)
        self.assertIn("function extractPdfText", INDEX)
        self.assertIn("function extractDocxText", INDEX)
        self.assertIn("200 * 1024", INDEX)


class TestStreamingB1(unittest.TestCase):
    def test_streaming_wiring(self):
        self.assertIn("function parseStreamLine", INDEX)
        self.assertIn(":streamGenerateContent?alt=sse", INDEX)
        self.assertIn("stream: true", INDEX)
        self.assertIn('id="setStreamResponses"', INDEX)
        self.assertIn("streamResponses", INDEX)
        self.assertIn("readSseStream", INDEX)


class TestVisionB2(unittest.TestCase):
    def test_vision_wiring(self):
        self.assertIn('id="imageInput"', INDEX)
        self.assertIn('id="askImageBtn"', INDEX)
        self.assertIn("function validateImageForVision", INDEX)
        self.assertIn("inlineData", INDEX)
        self.assertIn("image_url", INDEX)
        self.assertIn("pendingImage", INDEX)


class TestCalendarB4(unittest.TestCase):
    def test_calendar_bridge_and_permissions(self):
        self.assertIn("fun listCalendarEvents(", KOTLIN)
        self.assertIn("fun addCalendarEvent(", KOTLIN)
        self.assertIn("CalendarContract.Instances", KOTLIN)
        self.assertIn("android.permission.READ_CALENDAR", MANIFEST)
        self.assertIn("android.permission.WRITE_CALENDAR", MANIFEST)
        self.assertIn('id="calendarListBtn"', INDEX)
        self.assertIn("onZoyaCalendarResult", INDEX)


class TestSandboxNotificationsB5(unittest.TestCase):
    def test_coding_sandbox(self):
        self.assertIn("function runSandboxedCode", INDEX)
        self.assertIn("sandbox', 'allow-scripts'", INDEX)
        self.assertIn('id="runCodeBtn"', INDEX)
        self.assertIn('id="codeInput"', INDEX)

    def test_notifications_and_call_guard(self):
        self.assertIn("fun showNotification(", KOTLIN)
        self.assertIn("POST_NOTIFICATIONS", MANIFEST)
        self.assertIn("onZoyaNotificationResult", INDEX)
        self.assertIn("callInProgress", INDEX)
        self.assertIn('id="testNotificationBtn"', INDEX)


class TestReleaseSigning(unittest.TestCase):
    def test_gradle_release_signing_from_env(self):
        gradle = (ROOT / "app/build.gradle").read_text(encoding="utf-8")
        self.assertIn("signingConfigs", gradle)
        self.assertIn("RELEASE_KEYSTORE_PATH", gradle)
        self.assertIn("RELEASE_STORE_PASSWORD", gradle)
        self.assertIn("signingConfig signingConfigs.release", gradle)
        self.assertGreaterEqual(int(re.search(r"versionCode (\d+)", gradle).group(1)), 5)
        self.assertRegex(gradle, r"versionName '\d+\.\d+'")
        # No keystore/password material may ever be committed:
        self.assertNotIn("storePassword '", gradle)

    def test_ci_signed_release_pipeline(self):
        self.assertIn("assembleRelease", WORKFLOW)
        self.assertIn("assembleDebug", WORKFLOW)  # debug build preserved
        self.assertIn("RELEASE_KEYSTORE_BASE64", WORKFLOW)
        self.assertIn("apksigner", WORKFLOW)
        self.assertIn("ZOYA_APK_NAME", WORKFLOW)


class TestActionExecutionFix(unittest.TestCase):
    def test_youtube_watch_execution_and_error_logging(self):
        self.assertIn("YoutubeResolver", KOTLIN)
        self.assertIn("ZoyaAction", KOTLIN)
        self.assertIn("watchUrl", KOTLIN)
        resolver = ROOT / "app/src/main/java/com/zoya/ai/YoutubeResolver.kt"
        self.assertTrue(resolver.exists())
        self.assertIn("firstVideoId", resolver.read_text(encoding="utf-8"))
        unit_test = ROOT / "app/src/test/java/com/zoya/ai/YoutubeResolverTest.kt"
        self.assertTrue(unit_test.exists())
        self.assertIn("testDebugUnitTest", WORKFLOW)

    def test_verified_outcome_recording(self):
        self.assertIn("verifyAction: 'youtube'", INDEX)
        self.assertIn("if (!local.verifyAction && !local.confirmCall)", INDEX)
        self.assertIn("recordTaskOutcome('youtube', Boolean(ok))", INDEX)
        self.assertIn("recordTaskOutcome('call', Boolean(ok))", INDEX)
        self.assertIn("[ZoyaAction] YouTube execution failed:", INDEX)


class TestMemoryAndAgentInvariants(unittest.TestCase):
    def test_storage_caps(self):
        self.assertIn("slice(-50)", INDEX)   # chat/memory caps
        self.assertIn("slice(-40)", INDEX)   # feedback cap

    def test_agent_allowlist_and_safety(self):
        self.assertIn("Agent execute", INDEX)
        # Model-generated SOS/TIMER tags must never auto-execute.
        self.assertIn("AI-generated SOS tags are never executed automatically", INDEX)


if __name__ == "__main__":
    unittest.main()


class TestPhoneAgent(unittest.TestCase):
    def test_multi_step_split_order_and_contact_pick(self):
        start = INDEX.index("// ===PURE-TESTABLE-START===")
        end = INDEX.index("// ===PURE-TESTABLE-END===")
        a_start = INDEX.index("// ===AGENT-PURE-START===")
        a_end = INDEX.index("// ===AGENT-PURE-END===")
        script = INDEX[start:end] + INDEX[a_start:a_end] + """
const assert = require('assert');
assert.strictEqual(agentStepKind('Rahul ko call karo'), 'call');
assert.strictEqual(agentStepKind('Rahul ko whatsapp karo late hoon'), 'whatsapp');
assert.strictEqual(agentStepKind('YouTube par Kesariya chalao'), 'youtube');
assert.strictEqual(agentStepKind('Instagram kholo'), 'openapp');
assert.strictEqual(agentStepKind('kaise ho'), null);
const steps = splitMultiStepCommand('Instagram kholo phir Rahul ko whatsapp karo late hoon aur phir Mummy ko call karo');
assert.deepStrictEqual(steps, ['Instagram kholo', 'Rahul ko whatsapp karo late hoon', 'Mummy ko call karo']);
assert.deepStrictEqual(orderAgentSteps(steps), ['Rahul ko whatsapp karo late hoon', 'Mummy ko call karo', 'Instagram kholo']);
assert.strictEqual(splitMultiStepCommand('Rahul ko call karo'), null);
assert.strictEqual(splitMultiStepCommand('main phir se try karunga'), null);
assert.deepStrictEqual(splitMultiStepCommand('Kesariya chalao then Papa ko call karo'), ['Kesariya chalao', 'Papa ko call karo']);
const list = [{name: 'Rahul Sharma', phone: '+91 98765 43210'}, {name: 'Rahul', phone: '98111 22233'}];
assert.strictEqual(pickBestContact('rahul', list).contact.phone, '98111 22233');
assert.ok(pickBestContact('rah', [{name: 'Rahul A', phone: '1111111111'}, {name: 'Rahul B', phone: '2222222222'}]).ambiguous);
assert.strictEqual(pickBestContact('amit', [{name: 'Amit', phone: '98765 43210'}, {name: 'Amit', phone: '+919876543210'}]).contact.name, 'Amit');
assert.strictEqual(pickBestContact('x', []), null);
console.log('agent-ok');
"""
        with tempfile.NamedTemporaryFile("w", suffix=".js", delete=False, encoding="utf-8") as f:
            f.write(script)
            path = f.name
        result = subprocess.run(["node", path], capture_output=True, text=True)
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("agent-ok", result.stdout)

    def test_native_agent_wiring(self):
        self.assertIn("fun sendWhatsApp(", KOTLIN)
        self.assertIn("fun findContacts(", KOTLIN)
        self.assertIn("android.permission.READ_CONTACTS", MANIFEST)
        self.assertIn('android:launchMode="singleTask"', MANIFEST)
        # Screen control (user chose it, accepting the Play Protect warning):
        # one Accessibility service that only acts on spoken commands, plus a
        # microphone foreground service for listening in other apps.
        self.assertIn("BIND_ACCESSIBILITY_SERVICE", MANIFEST)
        self.assertIn(".ZoyaScreenService", MANIFEST)
        self.assertIn('android:foregroundServiceType="microphone"', MANIFEST)
        self.assertIn("FOREGROUND_SERVICE_MICROPHONE", MANIFEST)
        self.assertTrue((ROOT / "app/src/main/res/xml/zoya_screen_service.xml").exists())
        self.assertIn("fun startScreenControl(", KOTLIN)
        self.assertIn("parseScreenControlCommand(raw)", INDEX)
        # In-chat phone control, screen reading, edge-to-edge insets.
        self.assertIn("fun screenCommand(", KOTLIN)
        self.assertIn("ZoyaNativeVoice.screenCommand(raw)", INDEX)
        self.assertIn("window.onZoyaBackgroundAsk", INDEX)
        self.assertIn("fun askFromBackground(", KOTLIN)
        self.assertIn("setOnApplyWindowInsetsListener", KOTLIN)
        self.assertFalse((ROOT / "app/src/main/java/com/zoya/ai/ZoyaAccessibilityService.kt").exists())
        for perm in ("RECEIVE_SMS", "READ_SMS", "BIND_NOTIFICATION_LISTENER_SERVICE"):
            self.assertNotIn(perm, MANIFEST)
        self.assertIn("waitUntilBackInZoya", INDEX)
        self.assertIn("runPhoneAgent(multi || [text])", INDEX)
        self.assertIn("window.onZoyaWhatsAppResult", KOTLIN)

    def test_khushi_voice_token_never_in_source(self):
        voice = (ROOT / "app/src/main/java/com/zoya/ai/KhushiVoice.kt").read_text(encoding="utf-8")
        self.assertIn("X-App-Token", voice)
        self.assertIn("MODE_PRIVATE", voice)
        self.assertIn("fun setKhushiToken(", KOTLIN)
        self.assertIn("speakWithAndroidTts(request.copy(text = rest))", KOTLIN)
        self.assertIn("setKhushiToken", INDEX)
        # Built-in token comes only from the CI secret, never a literal.
        self.assertIn("BuildConfig.KHUSHI_TOKEN", voice)
        gradle = (ROOT / "app/build.gradle").read_text(encoding="utf-8")
        self.assertIn("System.getenv('KHUSHI_APP_TOKEN')", gradle)
        workflow = (ROOT / ".github/workflows/build-android-apk.yml").read_text(encoding="utf-8")
        self.assertIn("secrets.KHUSHI_APP_TOKEN", workflow)
