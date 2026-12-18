package com.zoya.ai

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.net.Uri
import android.content.Intent
import android.content.ActivityNotFoundException
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.webkit.JavascriptInterface
import org.json.JSONArray
import org.json.JSONObject
import android.content.ContentValues
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.Settings
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import android.util.Log
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var webView: WebView
    private lateinit var assetLoader: WebViewAssetLoader
    private var pendingWebPermission: PermissionRequest? = null
    private val audioPermissionRequest = 4102
    private val nativeSpeechRequest = 4103
    private val nativeSpeechPermissionRequest = 4104
    private var pendingNativeSpeechLanguage: String? = null
    private val callPermissionRequest = 4105
    private var pendingPhoneNumber: String? = null
    private val calendarPermissionRequest = 4106
    private var pendingCalendarAction: String? = null
    private var pendingCalendarDays = 7
    private var pendingCalendarTitle: String? = null
    private var pendingCalendarBegin = 0L
    private var pendingCalendarEnd = 0L
    private val notificationPermissionRequest = 4107
    private var pendingNotificationTitle: String? = null
    private var pendingNotificationBody: String? = null
    private var textToSpeech: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeech: SpeechRequest? = null
    private var lastUtteranceId: String? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var lastLevelMs = 0L
    private var khushiVoice: KhushiVoice? = null
    private val contactsPermissionRequest = 4108
    private var pendingContactQuery: String? = null
    private var pendingContactRequestId: String? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val screenPermissionRequest = 4109
    /** Zoya is on screen. Mic/recognizer and activity starts only work reliably then. */
    @Volatile private var isOnScreen = false
    private var systemRecognizerOpen = false

    private data class SpeechRequest(
        val text: String,
        val language: String,
        val voiceStyle: String,
        val pitch: Float,
        val rate: Float
    )

    companion object {
        @Volatile private var current: MainActivity? = null

        /** Background listener -> full assistant (WebView keeps running). */
        /** Question heard while Zoya's screen was closed; asked once the page is ready. */
        @Volatile var pendingAsk: String? = null

        fun askFromBackground(question: String, screenText: String): Boolean {
            val a = current ?: return false
            a.evalJs("window.onZoyaBackgroundAsk && window.onZoyaBackgroundAsk(${JSONObject.quote(question)}, ${JSONObject.quote(screenText)})")
            return true
        }

        /** Floating ball tap while Zoya talks: stop speaking. */
        fun stopSpeakingFromOutside() {
            val a = current ?: return
            a.runOnUiThread { a.stopSpeakingNow() }
        }

        /** Progress / result of the AI phone agent -> chat (window.onZoyaAgentUpdate). */
        fun agentUpdate(status: String, message: String) {
            val a = current ?: return
            a.evalJs("window.onZoyaAgentUpdate && window.onZoyaAgentUpdate(${JSONObject.quote(status)}, ${JSONObject.quote(message)})")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = this
        window.statusBarColor = android.graphics.Color.rgb(6, 11, 20)
        window.navigationBarColor = android.graphics.Color.rgb(6, 11, 20)

        assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        webView = WebView(this)
        setContentView(webView)
        // Android 15 draws apps edge-to-edge: keep the header below the
        // status bar and the input above the navigation bar / keyboard.
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            webView.setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }

        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.mediaPlaybackRequiresUserGesture = true
        webView.settings.allowFileAccess = false
        webView.settings.allowContentAccess = false
        webView.settings.javaScriptCanOpenWindowsAutomatically = false
        webView.settings.setSupportMultipleWindows(false)
        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                assetLoader.shouldInterceptRequest(request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                if (uri.host == "appassets.androidplatform.net") return false
                val scheme = uri.scheme?.lowercase()
                if (scheme == "https" || scheme == "http" || scheme == "tel" ||
                    scheme == "mailto" || scheme == "sms" || scheme == "whatsapp") {
                    return try {
                        startActivity(Intent(Intent.ACTION_VIEW, uri))
                        true
                    } catch (_: Exception) {
                        true
                    }
                }
                return true
            }
        }

        webView.addJavascriptInterface(NativeVoiceBridge(), "ZoyaNativeVoice")

        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {
                    val wantsAudio = request.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                    if (wantsAudio && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                        != PackageManager.PERMISSION_GRANTED) {
                        pendingWebPermission = request
                        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), audioPermissionRequest)
                    } else if (wantsAudio) {
                        request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                    } else {
                        request.deny()
                    }
                }
            }

            override fun onPermissionRequestCanceled(request: PermissionRequest) {
                if (pendingWebPermission == request) pendingWebPermission = null
            }
        }

        khushiVoice = KhushiVoice(this)
        initTextToSpeech()
        webView.loadUrl("https://appassets.androidplatform.net/assets/index.html")
    }

    private fun initTextToSpeech() {
        textToSpeech = TextToSpeech(this) { status ->
            runOnUiThread {
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    textToSpeech?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            runOnUiThread {
                                if (::webView.isInitialized) webView.evaluateJavascript(
                                    "window.onZoyaNativeTtsStart && window.onZoyaNativeTtsStart()", null
                                )
                            }
                        }
                        override fun onDone(utteranceId: String?) {
                            runOnUiThread {
                                if (utteranceId != null && utteranceId == lastUtteranceId && ::webView.isInitialized) {
                                    ZoyaMood.doneSpeaking()
                                    webView.evaluateJavascript("window.onZoyaNativeTtsDone && window.onZoyaNativeTtsDone()", null)
                                }
                            }
                        }
                        @Deprecated("Deprecated in Android API")
                        override fun onError(utteranceId: String?) = reportTtsError("Android speech engine error")
                        override fun onError(utteranceId: String?, errorCode: Int) =
                            reportTtsError("Android speech engine error ($errorCode)")
                    })
                    pendingSpeech?.let { request ->
                        pendingSpeech = null
                        speakWithAndroidTts(request)
                    }
                } else {
                    reportTtsError("Android Text-to-Speech engine unavailable. Install Hindi voice data in system TTS settings.")
                }
            }
        }
    }

    private fun reportTtsError(message: String) {
        ZoyaMood.doneSpeaking()
        runOnUiThread {
            if (::webView.isInitialized) {
                val quoted = JSONObject.quote(message)
                webView.evaluateJavascript("window.onZoyaNativeTtsError && window.onZoyaNativeTtsError($quoted)", null)
            }
        }
    }

    private fun speakNow(request: SpeechRequest) {
        ZoyaMood.speaking(request.text)
        // Natural female voice (Khushi Warm Voice server) first; Android TTS
        // speaks whatever the server could not (no token, offline, error).
        val kv = khushiVoice
        if (kv != null && kv.available() && request.voiceStyle != "android") {
            try { textToSpeech?.stop() } catch (_: Exception) { }
            lastUtteranceId = null
            val started = kv.speak(
                request.text,
                onStart = { evalJs("window.onZoyaNativeTtsStart && window.onZoyaNativeTtsStart()") },
                onDone = { ZoyaMood.doneSpeaking(); evalJs("window.onZoyaNativeTtsDone && window.onZoyaNativeTtsDone()") },
                onFail = { rest -> speakWithAndroidTts(request.copy(text = rest)) }
            )
            if (started) return
        }
        speakWithAndroidTts(request)
    }

    private fun speakWithAndroidTts(request: SpeechRequest) {
        val engine = textToSpeech
        if (!ttsReady || engine == null) {
            pendingSpeech = request
            return
        }
        try {
            val locale = Locale.forLanguageTag(request.language)
            val languageResult = engine.setLanguage(locale)
            if (languageResult == TextToSpeech.LANG_MISSING_DATA ||
                languageResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                reportTtsError("Selected language voice data is not installed. Install Hindi/English TTS voice data.")
                return
            }
            // Scored voice selection: exact locale first, then (for the
            // feminine style) female-name/metadata hints. Device voice
            // catalogs vary widely, so this picks the best available match
            // instead of assuming a specific voice name exists.
            val feminineTokens = listOf(
                "female", "fem", "woman", "girl", "hia", "salli", "jenny",
                "aria", "priya", "heera", "kajal", "zira"
            )
            val chosen = engine.voices.orEmpty().maxByOrNull { voice ->
                var score = 0
                if (voice.locale.language.equals(locale.language, ignoreCase = true)) score += 50
                if (locale.country.isNotBlank() &&
                    voice.locale.country.equals(locale.country, ignoreCase = true)) score += 50
                val name = voice.name.lowercase(Locale.ROOT)
                if (request.voiceStyle == "feminine" &&
                    feminineTokens.any { name.contains(it) }) score += 40
                // Google's catalog commonly ends female Standard/Wavenet
                // voices in -a/-c/-e (e.g. hi-in-standard-a); small bonus only.
                if (request.voiceStyle == "feminine" &&
                    (name.endsWith("-a") || name.endsWith("-c") || name.endsWith("-e"))) score += 10
                if (voice.features.contains("embedded_tts")) score += 5
                score
            }
            if (chosen != null) engine.voice = chosen
            engine.setPitch(request.pitch.coerceIn(0.5f, 2.0f))
            engine.setSpeechRate(request.rate.coerceIn(0.5f, 2.0f))
            // Speak sentence-by-sentence (QUEUE_FLUSH first, then ADD) so
            // punctuation pacing is preserved instead of one flat utterance.
            val chunks = request.text
                .split(Regex("(?<=[.!?।])\\s+"))
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .take(12)
                .ifEmpty { listOf(request.text) }
            var lastId: String? = null
            chunks.forEachIndexed { index, chunk ->
                val utteranceId = "zoya-${System.nanoTime()}-$index"
                lastId = utteranceId
                val mode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                if (engine.speak(chunk, mode, Bundle(), utteranceId) == TextToSpeech.ERROR && index == 0) {
                    reportTtsError("Android could not start speaking this reply.")
                }
            }
            lastUtteranceId = lastId
        } catch (_: Exception) {
            reportTtsError("Android voice service could not speak this reply.")
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == screenPermissionRequest) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                startScreenControlNow()
            } else {
                screenResult(false, "Mic permission ke bina screen control nahi chal sakta")
            }
            return
        }
        if (requestCode == contactsPermissionRequest) {
            val query = pendingContactQuery
            val reqId = pendingContactRequestId.orEmpty()
            pendingContactQuery = null
            pendingContactRequestId = null
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED && query != null) {
                queryContacts(query, reqId)
            } else {
                contactsResult(reqId, JSONArray(), true)
            }
            return
        }
        if (requestCode == notificationPermissionRequest) {
            val title = pendingNotificationTitle
            val body = pendingNotificationBody
            pendingNotificationTitle = null
            pendingNotificationBody = null
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (title != null) launchNotification(title, body.orEmpty())
            } else {
                notificationCallback(false, "Notification permission denied")
            }
            return
        }
        if (requestCode == calendarPermissionRequest) {
            val action = pendingCalendarAction
            pendingCalendarAction = null
            val readOk = checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
            val writeOk = checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED
            when (action) {
                "list" -> if (readOk) launchListEvents(pendingCalendarDays)
                    else calendarCallback(false, "Calendar permission denied")
                "add" -> {
                    val title = pendingCalendarTitle
                    if (readOk && writeOk && title != null) {
                        launchAddEvent(title, pendingCalendarBegin, pendingCalendarEnd)
                    } else {
                        calendarCallback(false, "Calendar permission denied")
                    }
                    pendingCalendarTitle = null
                }
                else -> calendarCallback(false, "Calendar permission result unknown")
            }
            return
        }
        if (requestCode == callPermissionRequest) {
            val number = pendingPhoneNumber
            pendingPhoneNumber = null
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (number != null) launchCall(number)
            } else if (::webView.isInitialized) {
                webView.evaluateJavascript("window.onZoyaCallResult && window.onZoyaCallResult(false, ${JSONObject.quote("Call permission denied. Android Settings mein phone permission dein, ya dialer button use karein.")})", null)
            }
            return
        }
        if (requestCode == nativeSpeechPermissionRequest) {
            val language = pendingNativeSpeechLanguage
            pendingNativeSpeechLanguage = null
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                beginListening(language)
            } else if (::webView.isInitialized) {
                webView.evaluateJavascript("window.onZoyaNativeSpeechError && window.onZoyaNativeSpeechError('Microphone permission denied. Android Settings mein Zoya ko mic permission dein.')", null)
            }
            return
        }
        if (requestCode == audioPermissionRequest) {
            val request = pendingWebPermission
            pendingWebPermission = null
            if (request != null) {
                if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                    request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                } else {
                    request.deny()
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) webView.goBack()
        else super.onBackPressed()
    }


    private inner class NativeVoiceBridge {
        @JavascriptInterface
        fun speak(text: String?, language: String?, voiceStyle: String?, pitch: Float, rate: Float) {
            val safeText = text?.take(3500)?.trim().orEmpty()
            if (safeText.isBlank()) return
            val request = SpeechRequest(
                safeText,
                language?.takeIf { it.isNotBlank() } ?: "hi-IN",
                voiceStyle ?: "feminine",
                pitch,
                rate
            )
            runOnUiThread { speakNow(request) }
        }

        @JavascriptInterface
        fun ttsStatus(): String {
            val engine = textToSpeech
            if (engine == null || !ttsReady) return JSONObject().put("ready", false).toString()
            fun available(tag: String): Int = try {
                engine.isLanguageAvailable(Locale.forLanguageTag(tag))
            } catch (_: Exception) {
                -2
            }
            val voices = engine.voices.orEmpty()
            val engineList = JSONArray()
            try {
                engine.engines.orEmpty().forEach { info ->
                    engineList.put(JSONObject().put("name", info.name).put("label", info.label))
                }
            } catch (_: Exception) { }
            val hindiVoiceNames = JSONArray()
            voices.filter { it.locale.language == "hi" }.take(5).forEach { hindiVoiceNames.put(it.name) }
            return JSONObject()
                .put("ready", true)
                .put("hi-IN", available("hi-IN"))
                .put("en-IN", available("en-IN"))
                .put("voices", voices.size)
                .put("hindiVoices", voices.count { it.locale.language == "hi" })
                .put("englishVoices", voices.count { it.locale.language == "en" })
                .put("defaultEngine", engine.defaultEngine ?: "")
                .put("engines", engineList)
                .put("hindiVoiceNames", hindiVoiceNames)
                .toString()
        }

        @JavascriptInterface
        fun stopSpeaking() {
            runOnUiThread { stopSpeakingNow() }
        }

        /** Floating Zoya ball over other apps (on by default). */
        @JavascriptInterface
        fun setFloatingBall(on: Boolean) {
            ZoyaBall.setEnabled(this@MainActivity, on)
        }

        @JavascriptInterface
        fun floatingBallEnabled(): Boolean = ZoyaBall.enabled(this@MainActivity)

        @JavascriptInterface
        fun stopListening() {
            runOnUiThread {
                try { speechRecognizer?.stopListening() } catch (_: Exception) { }
            }
        }

        @JavascriptInterface
        fun openApp(appName: String?) {
            val requested = appName?.trim().orEmpty()
            if (requested.isBlank()) {
                evalJs("window.onZoyaOpenAppResult && window.onZoyaOpenAppResult(false, 'App ka naam nahi mila')")
                return
            }
            runOnUiThread {
                try {
                    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    val matches = packageManager.queryIntentActivities(launcher, 0)
                    val normalized = requested.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")
                    val match = matches.firstOrNull {
                        it.loadLabel(packageManager).toString().lowercase(Locale.ROOT)
                            .replace(Regex("[^a-z0-9]"), "") == normalized
                    } ?: matches.firstOrNull {
                        val label = it.loadLabel(packageManager).toString().lowercase(Locale.ROOT)
                            .replace(Regex("[^a-z0-9]"), "")
                        label.startsWith(normalized) || normalized.startsWith(label)
                    }
                    val launchIntent = match?.activityInfo?.let {
                        packageManager.getLaunchIntentForPackage(it.packageName)
                    } ?: if (normalized == "youtube") {
                        packageManager.getLaunchIntentForPackage("com.google.android.youtube")
                    } else {
                        null
                    }
                    if (launchIntent == null) {
                        Log.e("ZoyaAction", "openApp: no launch intent for '$requested' (not installed or not visible)")
                        evalJs("window.onZoyaOpenAppResult && window.onZoyaOpenAppResult(false, ${JSONObject.quote("$requested app installed nahi hai ya launch nahi ho sakta")})")
                    } else {
                        // Start background listening BEFORE leaving Zoya: Android
                        // only lets the mic service start while Zoya is visible.
                        autoStartListening(fromUser = true)
                        ZoyaScreenService.launch(this@MainActivity, launchIntent)
                        Log.i("ZoyaAction", "openApp launched '$requested' package=${launchIntent.component?.packageName}")
                        evalJs("window.onZoyaOpenAppResult && window.onZoyaOpenAppResult(true, ${JSONObject.quote("$requested open ho gaya")})")
                    }
                } catch (e: Exception) {
                    Log.e("ZoyaAction", "openApp failed for '$requested': ${e.javaClass.simpleName}: ${e.message}")
                    evalJs("window.onZoyaOpenAppResult && window.onZoyaOpenAppResult(false, ${JSONObject.quote("$requested open nahi ho paya: ${e.message}")})")
                }
            }
        }

        @JavascriptInterface
        fun playYoutube(query: String?) {
            val cleanQuery = query?.trim().orEmpty()
            if (cleanQuery.isBlank()) {
                Log.e("ZoyaAction", "playYoutube called with empty query")
                evalJs("window.onZoyaYoutubeResult && window.onZoyaYoutubeResult(false, ${JSONObject.quote("YouTube query khaali hai")})")
                return
            }
            // Resolve the first matching video on a background thread, then
            // open its WATCH url (auto-plays in the YouTube app) instead of
            // only opening search results. Fall back to search, then browser.
            // Every failure is logged (Logcat tag ZoyaAction) and reported
            // back to JS — the JS side must not claim success before this.
            Thread(Runnable {
                var videoId: String? = null
                var fetchError: String? = null
                try {
                    val connection = URL(YoutubeResolver.fetchUrl(cleanQuery))
                        .openConnection() as HttpURLConnection
                    connection.connectTimeout = 8000
                    connection.readTimeout = 10000
                    connection.setRequestProperty("User-Agent", YoutubeResolver.USER_AGENT)
                    connection.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                    connection.setRequestProperty("Cookie", "CONSENT=YES+1; SOCS=CAI")
                    val html = connection.inputStream.bufferedReader(Charsets.UTF_8).readText()
                    connection.disconnect()
                    videoId = YoutubeResolver.firstVideoId(html)
                } catch (e: Exception) {
                    fetchError = "${e.javaClass.simpleName}: ${e.message}"
                    Log.e("ZoyaAction", "YouTube search fetch failed for '$cleanQuery': $fetchError")
                }
                val foundId = videoId
                runOnUiThread {
                    val target = if (foundId != null) {
                        YoutubeResolver.watchUrl(foundId)
                    } else {
                        YoutubeResolver.searchUrl(cleanQuery)
                    }
                    var launched = false
                    var mode = "search"
                    var launchError: String? = null
                    try {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target))
                        if (foundId != null) {
                            intent.setPackage("com.google.android.youtube")
                            mode = "watch-app"
                        }
                        startActivity(intent)
                        launched = true
                    } catch (e: Exception) {
                        launchError = "${e.javaClass.simpleName}: ${e.message}"
                        Log.e("ZoyaAction", "YouTube ${mode} intent failed: $launchError")
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)))
                            launched = true
                            mode += "-browser"
                        } catch (e2: Exception) {
                            launchError = "${e2.javaClass.simpleName}: ${e2.message}"
                            Log.e("ZoyaAction", "YouTube browser fallback failed: $launchError")
                        }
                    }
                    val message = when {
                        !launched -> "YouTube action fail ho gaya (${launchError ?: fetchError ?: "unknown error"})"
                        foundId != null -> "YouTube video khul gaya ($mode, auto-play app/device par depend karta hai): $cleanQuery"
                        else -> "YouTube search khul gaya ($mode), gaana chalane ke liye video tap karein: $cleanQuery"
                    }
                    if (launched) {
                        Log.i("ZoyaAction", "YouTube launched mode=$mode videoId=$foundId query='$cleanQuery'")
                    } else {
                        Log.e("ZoyaAction", "YouTube launch FAILED query='$cleanQuery' fetchError=$fetchError launchError=$launchError")
                    }
                    evalJs("window.onZoyaYoutubeResult && window.onZoyaYoutubeResult($launched, ${JSONObject.quote(message)})")
                }
            }).start()
        }

        @JavascriptInterface
        fun callPhone(number: String?) {
            runOnUiThread {
                val clean = number?.trim()?.filter { it.isDigit() || it == '+' }.orEmpty()
                if (clean.replace("+", "").length < 3) {
                    evalJs("window.onZoyaCallResult && window.onZoyaCallResult(false, ${JSONObject.quote("Sahi phone number nahi mila")})")
                    return@runOnUiThread
                }
                if (isOnScreen && checkSelfPermission(Manifest.permission.CALL_PHONE)
                    != PackageManager.PERMISSION_GRANTED) {
                    pendingPhoneNumber = clean
                    requestPermissions(
                        arrayOf(Manifest.permission.CALL_PHONE),
                        callPermissionRequest
                    )
                } else {
                    launchCall(clean)
                }
            }
        }

        @JavascriptInterface
        fun listCalendarEvents(daysAhead: Int) {
            runOnUiThread {
                if (checkSelfPermission(Manifest.permission.READ_CALENDAR)
                    != PackageManager.PERMISSION_GRANTED) {
                    pendingCalendarAction = "list"
                    pendingCalendarDays = daysAhead.coerceIn(1, 31)
                    requestPermissions(
                        arrayOf(Manifest.permission.READ_CALENDAR),
                        calendarPermissionRequest
                    )
                } else {
                    launchListEvents(daysAhead.coerceIn(1, 31))
                }
            }
        }

        @JavascriptInterface
        fun addCalendarEvent(title: String?, beginMs: Long, endMs: Long) {
            runOnUiThread {
                val cleanTitle = title?.trim().orEmpty()
                if (cleanTitle.isBlank() || beginMs <= 0) {
                    evalJs("window.onZoyaCalendarResult && window.onZoyaCalendarResult(false, ${JSONObject.quote("Event title/time sahi nahi hai")})")
                    return@runOnUiThread
                }
                val canWrite = checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED
                val canRead = checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
                if (!canWrite || !canRead) {
                    pendingCalendarAction = "add"
                    pendingCalendarTitle = cleanTitle
                    pendingCalendarBegin = beginMs
                    pendingCalendarEnd = if (endMs > beginMs) endMs else beginMs + 3600000L
                    requestPermissions(
                        arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),
                        calendarPermissionRequest
                    )
                } else {
                    launchAddEvent(cleanTitle, beginMs, if (endMs > beginMs) endMs else beginMs + 3600000L)
                }
            }
        }

        @JavascriptInterface
        fun showNotification(title: String?, body: String?) {
            runOnUiThread {
                val cleanTitle = title?.trim()?.ifBlank { "Zoya" } ?: "Zoya"
                val cleanBody = body?.trim().orEmpty()
                if (android.os.Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                    pendingNotificationTitle = cleanTitle
                    pendingNotificationBody = cleanBody
                    requestPermissions(
                        arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                        notificationPermissionRequest
                    )
                } else {
                    launchNotification(cleanTitle, cleanBody)
                }
            }
        }

        // ===== Phone agent: contacts, WhatsApp auto-send, return to Zoya =====
        @JavascriptInterface
        fun findContacts(name: String?, requestId: String?) {
            runOnUiThread {
                val query = name?.trim().orEmpty()
                val reqId = requestId.orEmpty()
                if (query.isEmpty()) {
                    contactsResult(reqId, JSONArray(), false)
                    return@runOnUiThread
                }
                if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                    pendingContactQuery = query
                    pendingContactRequestId = reqId
                    requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), contactsPermissionRequest)
                } else {
                    queryContacts(query, reqId)
                }
            }
        }

        @JavascriptInterface
        fun agentStatus(): String = JSONObject()
            .put("contacts", checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED)
            .put("call", checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED)
            .put("khushiVoice", khushiVoice?.hasToken() == true)
            .toString()

        @JavascriptInterface
        fun sendWhatsApp(phone: String?, message: String?) {
            runOnUiThread { launchWhatsApp(phone.orEmpty(), message?.trim().orEmpty()) }
        }

        // ===== Screen control (Accessibility + background listening) =====
        @JavascriptInterface
        fun screenControlStatus(): String = JSONObject()
            .put("accessibility", ZoyaScreenService.isEnabled(this@MainActivity))
            .put("listening", ZoyaListenService.running)
            .toString()

        @JavascriptInterface
        fun openAccessibilitySettings() {
            runOnUiThread { openAccessibilityScreen() }
        }

        @JavascriptInterface
        fun startScreenControl() {
            runOnUiThread {
                if (!ZoyaScreenService.isEnabled(this@MainActivity)) {
                    screenResult(false, "Pehle Accessibility mein 'Zoya Screen Control' ON karo, phir wapas aakar dobara bolo")
                    openAccessibilityScreen()
                    return@runOnUiThread
                }
                val needed = mutableListOf<String>()
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.RECORD_AUDIO)
                if (android.os.Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.POST_NOTIFICATIONS)
                if (needed.isNotEmpty()) requestPermissions(needed.toTypedArray(), screenPermissionRequest)
                else startScreenControlNow()
            }
        }

        /** Phone-control commands typed/spoken inside Zoya ("back karo",
         *  "neeche scroll karo", "WhatsApp kholo"). Returns {handled, ok, message}. */
        @JavascriptInterface
        fun screenCommand(text: String?): String {
            val cmd = ScreenCommand.parse(text) ?: return "{\"handled\":false}"
            fun out(ok: Boolean, msg: String) = JSONObject().put("handled", true).put("ok", ok).put("message", msg).toString()
            when (cmd) {
                // Writing/searching inside Zoya is normal chat ("ek kavita likho").
                is ScreenCommand.Type, is ScreenCommand.Search -> return "{\"handled\":false}"
                // Calls and YouTube/Google inside Zoya keep the chat's own flow (with call confirmation).
                is ScreenCommand.Call, is ScreenCommand.AppSearch -> return "{\"handled\":false}"
                // "message bhejo ..." without a name inside Zoya is normal chat too.
                is ScreenCommand.SendMessage -> if (cmd.contact == null) return "{\"handled\":false}"
                is ScreenCommand.Stop -> {
                    if (!ZoyaListenService.running) return "{\"handled\":false}"
                    ZoyaListenService.setUserStopped(this@MainActivity, true)
                    runOnUiThread { ZoyaListenService.stop(this@MainActivity) }
                    return out(true, "Screen control band kar diya")
                }
                is ScreenCommand.OpenApp -> {
                    runOnUiThread { autoStartListening(fromUser = true) }
                    val ok = AppLauncher.open(this@MainActivity, cmd.name)
                    return out(ok, if (ok) "${cmd.name} khol rahi hoon" else "${cmd.name} naam ka app phone mein nahi mila")
                }
                else -> {}
            }
            if (!ZoyaScreenService.isEnabled(this@MainActivity)) {
                runOnUiThread { openAccessibilityScreen() }
                return out(false, "Ye karne ke liye Accessibility mein 'Zoya Screen Control' ON karo. Settings khol rahi hoon.")
            }
            if (cmd is ScreenCommand.ReadScreen) {
                return out(true, "Abhi aap Zoya mein ho. Jis app ki screen dekhni hai wahan jao aur bolo: \"Zoya, screen par kya hai\" ya \"kiska message khula hai\".")
            }
            runOnUiThread {
                autoStartListening(fromUser = true)
                moveTaskToBack(true)
                mainHandler.postDelayed({
                    val svc = ZoyaScreenService.instance
                    if (svc == null) toastNative("Zoya Screen Control abhi connect nahi hua, dobara try karo")
                    else svc.execute(cmd) { ok, msg -> if (!ok || cmd is ScreenCommand.SendMessage) toastNative(msg) }
                }, 900)
            }
            return out(true, "Theek hai, pichhli screen par kar rahi hoon. Ab wahin bolte raho.")
        }

        // ===== AI phone agent (reads screen -> AI picks next step -> repeat) =====
        @JavascriptInterface
        fun setAgentConfig(provider: String?, apiKey: String?, model: String?) {
            PhoneAgentConfig.save(
                this@MainActivity,
                provider?.trim().orEmpty().ifBlank { "GEMINI" },
                apiKey?.trim().orEmpty(),
                model?.trim().orEmpty()
            )
        }

        @JavascriptInterface
        fun runPhoneAgent(goal: String?): String {
            fun out(ok: Boolean, msg: String) = JSONObject().put("ok", ok).put("message", msg).toString()
            val g = goal?.trim().orEmpty()
            if (g.length < 3) return out(false, "Phone par kya karna hai, thoda saaf batao.")
            if (!ZoyaScreenService.isEnabled(this@MainActivity)) {
                runOnUiThread { openAccessibilityScreen() }
                return out(false, "Pehle Accessibility mein 'Zoya Screen Control' ON karo. Settings khol rahi hoon.")
            }
            if (ZoyaPhoneAgent.running) return out(false, "Main pehle se ek kaam kar rahi hoon. Rokne ke liye 'agent stop' bolo.")
            if (PhoneAgentConfig.load(this@MainActivity).apiKey.isBlank() &&
                RoutineStore.learned(this@MainActivity, g) == null && QuickPlan.plan(g) == null) {
                return out(false, "Phone agent ke liye Settings mein Gemini ya OpenAI API key daalo.")
            }
            runOnUiThread {
                autoStartListening(fromUser = true)
                moveTaskToBack(true)
                mainHandler.postDelayed({
                    val err = ZoyaPhoneAgent.start(this@MainActivity, g)
                    if (err != null) toastNative(err)
                }, 900)
            }
            return out(true, "Theek hai, phone par ye kaam kar rahi hoon: \"$g\". Rokne ke liye 'stop' bolo.")
        }

        // ===== Context memory shared with the phone agent =====
        @JavascriptInterface
        fun syncMemory(json: String?) { ZoyaMemory.syncFromWeb(this@MainActivity, json) }

        // ===== Speed: fetch the first sentences' voice while the reply is still streaming =====
        @JavascriptInterface
        fun prefetchSpeech(text: String?) {
            val t = text?.take(3500)?.trim().orEmpty()
            if (t.length >= 20) khushiVoice?.prefetch(t)
        }

        // ===== Phone routines (UI automation scripts) =====
        /** "routine banao subah: ...", "subah routine chalao", "routines dikhao". Returns {handled, ok, message}. */
        @JavascriptInterface
        fun routineCommand(text: String?): String {
            val cmd = RoutineCommand.parse(text) ?: return "{\"handled\":false}"
            return routineResult(cmd)
        }

        @JavascriptInterface
        fun listRoutines(): String = RoutineStore.toJson(this@MainActivity)

        @JavascriptInterface
        fun saveRoutine(name: String?, script: String?): String =
            routineResult(RoutineCommand.Save(name?.trim()?.lowercase().orEmpty(), script?.trim().orEmpty()))

        @JavascriptInterface
        fun deleteRoutine(name: String?): String = routineResult(RoutineCommand.Delete(name?.trim()?.lowercase().orEmpty()))

        @JavascriptInterface
        fun runRoutine(name: String?): String = routineResult(RoutineCommand.Run(name?.trim()?.lowercase().orEmpty()))

        @JavascriptInterface
        fun clearLearnedRoutines() { RoutineStore.clearLearned(this@MainActivity) }

        private fun routineResult(cmd: RoutineCommand): String {
            fun out(ok: Boolean, msg: String) = JSONObject().put("handled", true).put("ok", ok).put("message", msg).toString()
            if (cmd !is RoutineCommand.Run) {
                val (ok, msg) = RoutineStore.handle(this@MainActivity, cmd)
                return out(ok, msg)
            }
            if (!ZoyaScreenService.isEnabled(this@MainActivity)) {
                runOnUiThread { openAccessibilityScreen() }
                return out(false, "Pehle Accessibility mein 'Zoya Screen Control' ON karo. Settings khol rahi hoon.")
            }
            if (ZoyaPhoneAgent.running) return out(false, "Main pehle se ek kaam kar rahi hoon. Rokne ke liye 'stop' bolo.")
            val found = RoutineStore.find(this@MainActivity, cmd.name)
                ?: return out(false, "\"${cmd.name}\" naam ka routine nahi mila. \"routines dikhao\" bolkar list dekho.")
            runOnUiThread {
                autoStartListening(fromUser = true)
                moveTaskToBack(true)
                mainHandler.postDelayed({
                    val (ok, msg) = RoutineStore.handle(this@MainActivity, RoutineCommand.Run(found.first))
                    if (!ok) toastNative(msg)
                }, 900)
            }
            return out(true, "\"${found.first}\" routine chala rahi hoon. Rokne ke liye 'stop' bolo.")
        }

        @JavascriptInterface
        fun stopPhoneAgent(): Boolean {
            val was = ZoyaPhoneAgent.running
            ZoyaPhoneAgent.stop()
            return was
        }

        @JavascriptInterface
        fun phoneAgentStatus(): String = JSONObject()
            .put("running", ZoyaPhoneAgent.running)
            .put("hasKey", PhoneAgentConfig.load(this@MainActivity).apiKey.isNotBlank())
            .put("accessibility", ZoyaScreenService.isEnabled(this@MainActivity))
            .toString()

        @JavascriptInterface
        fun listenPause(ms: Int) {
            // A reply is ready: stop waiting for it (speech itself keeps the mic closed).
            ZoyaListenService.awaitingReplyUntil = 0
            ZoyaListenService.muteUntil = System.currentTimeMillis() + ms.coerceIn(0, 60000)
        }

        /** Question from the floating ball that arrived while Zoya was closed. */
        @JavascriptInterface
        fun takePendingAsk(): String {
            val q = pendingAsk.orEmpty()
            pendingAsk = null
            return q
        }

        /** Zoya asked something ("call karun?"): hear the answer without "Zoya". */
        @JavascriptInterface
        fun expectReply(ms: Int) {
            ZoyaListenService.followUpUntil = System.currentTimeMillis() + ms.coerceIn(0, 60000)
        }

        @JavascriptInterface
        fun stopScreenControl() {
            ZoyaListenService.setUserStopped(this@MainActivity, true)
            runOnUiThread {
                ZoyaListenService.stop(this@MainActivity)
                screenResult(true, "Screen control band kar diya")
            }
        }

        // ===== Natural voice (Khushi Warm Voice server) =====
        @JavascriptInterface
        fun setKhushiToken(token: String?) {
            val kv = khushiVoice ?: return
            kv.saveTokenIfValid(token.orEmpty()) { ok, message ->
                evalJs("window.onZoyaVoiceTokenResult && window.onZoyaVoiceTokenResult($ok, ${JSONObject.quote(message)})")
            }
        }

        @JavascriptInterface
        fun clearKhushiToken() {
            khushiVoice?.clearToken()
        }

        @JavascriptInterface
        fun startListening(language: String?) {
            runOnUiThread {
                // In another app the in-app mic cannot hear (Android blocks it)
                // and stopping the background listener made Zoya go deaf.
                // Keep the background listener; the in-app mic resumes later.
                if (!isOnScreen) {
                    autoStartListening(fromUser = false)
                    return@runOnUiThread
                }
                if (ZoyaListenService.running) ZoyaListenService.stop(this@MainActivity)
                // The native recognizer path must request RECORD_AUDIO itself;
                // the WebChromeClient permission flow only covers web content
                // and is bypassed when this bridge is used.
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) {
                    pendingNativeSpeechLanguage =
                        language?.takeIf { it.isNotBlank() } ?: "hi-IN"
                    requestPermissions(
                        arrayOf(Manifest.permission.RECORD_AUDIO),
                        nativeSpeechPermissionRequest
                    )
                } else {
                    beginListening(language)
                }
            }
        }
    }

    private fun contactsResult(requestId: String, results: JSONArray, denied: Boolean) {
        evalJs("window.onZoyaContactsResult && window.onZoyaContactsResult(${JSONObject.quote(requestId)}, ${JSONObject.quote(results.toString())}, $denied)")
    }

    private fun queryContacts(query: String, requestId: String) {
        Thread(Runnable {
            val results = JSONArray()
            try {
                contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER
                    ),
                    "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
                    arrayOf("%$query%"),
                    "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
                )?.use { cursor ->
                    val seen = HashSet<String>()
                    while (cursor.moveToNext() && results.length() < 20) {
                        val name = cursor.getString(0) ?: continue
                        val number = cursor.getString(1) ?: continue
                        val key = name.lowercase(Locale.ROOT) + "|" + number.filter { it.isDigit() }.takeLast(10)
                        if (seen.add(key)) results.put(JSONObject().put("name", name).put("phone", number))
                    }
                }
                Log.i("ZoyaAction", "contacts lookup '${query}' -> ${results.length()} match(es)")
            } catch (e: Exception) {
                Log.e("ZoyaAction", "contacts lookup failed: ${e.message}")
            }
            contactsResult(requestId, results, false)
        }).start()
    }

    private fun whatsAppResult(status: String, message: String) {
        evalJs("window.onZoyaWhatsAppResult && window.onZoyaWhatsAppResult(${JSONObject.quote(status)}, ${JSONObject.quote(message)})")
    }

    private fun launchWhatsApp(phone: String, message: String) {
        val digits = phone.filter { it.isDigit() }
        if (digits.length < 8) {
            whatsAppResult("failed", "Sahi WhatsApp number nahi mila")
            return
        }
        val uri = Uri.parse(
            "https://api.whatsapp.com/send?phone=$digits" +
                if (message.isNotEmpty()) "&text=" + Uri.encode(message) else ""
        )
        var launched = false
        for (pkg in listOf("com.whatsapp", "com.whatsapp.w4b", null)) {
            try {
                val intent = Intent(Intent.ACTION_VIEW, uri)
                if (pkg != null) intent.setPackage(pkg)
                startActivity(intent)
                launched = true
                break
            } catch (_: Exception) { }
        }
        if (!launched) {
            whatsAppResult("failed", "WhatsApp install nahi hai ya khul nahi paya")
            return
        }
        Log.i("ZoyaAction", "WhatsApp opened with prefilled message")
        whatsAppResult(
            "opened",
            if (message.isEmpty()) "WhatsApp chat khul gayi"
            else "Message likh diya hai, bas Send dabao"
        )
    }

    private fun openAccessibilityScreen() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Log.e("ZoyaScreen", "accessibility settings failed: ${e.message}")
        }
    }

    private fun startScreenControlNow() {
        ZoyaListenService.setUserStopped(this, false)
        try { speechRecognizer?.cancel() } catch (_: Exception) { }
        try {
            ZoyaListenService.start(this)
        } catch (e: Exception) {
            Log.e("ZoyaScreen", "listen service failed: ${e.message}")
            screenResult(false, "Screen control shuru nahi ho paya")
            return
        }
        screenResult(true, "Screen control ON. Ab kisi bhi app mein bolo: neeche scroll karo, ___ par click karo, peeche jao. Band karne ke liye: band karo")
        mainHandler.postDelayed({ moveTaskToBack(true) }, 2500)
    }

    /** Start background listening without moving Zoya away (Accessibility ON + mic allowed). */
    private fun autoStartListening(fromUser: Boolean = false) {
        if (fromUser) ZoyaListenService.setUserStopped(this, false)
        else if (ZoyaListenService.userStopped(this)) return
        if (ZoyaListenService.running) return
        if (!ZoyaScreenService.isEnabled(this)) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        try { speechRecognizer?.cancel() } catch (_: Exception) { }
        try { ZoyaListenService.start(this) } catch (e: Exception) { Log.e("ZoyaScreen", "auto listen failed: ${e.message}") }
    }

    private fun toastNative(msg: String) {
        runOnUiThread { android.widget.Toast.makeText(this, "Zoya: $msg", android.widget.Toast.LENGTH_SHORT).show() }
    }

    private fun screenResult(ok: Boolean, message: String) {
        evalJs("window.onZoyaScreenResult && window.onZoyaScreenResult($ok, ${JSONObject.quote(message)})")
    }

    override fun onResume() {
        super.onResume()
        isOnScreen = true
        ZoyaBall.appOnScreen = true
        ZoyaScreenService.instance?.refreshBall()
        systemRecognizerOpen = false
        evalJs("window.onZoyaResume && window.onZoyaResume()")
    }

    override fun onPause() {
        isOnScreen = false
        ZoyaBall.appOnScreen = false
        ZoyaScreenService.instance?.refreshBall()
        // Leaving Zoya (home button, another app, a call): keep listening in
        // the background. This must start now, while Zoya is still visible.
        if (!isChangingConfigurations && !systemRecognizerOpen) autoStartListening(fromUser = false)
        super.onPause()
    }

    private fun stopSpeakingNow() {
        pendingSpeech = null
        lastUtteranceId = null
        khushiVoice?.stop()
        textToSpeech?.stop()
        ZoyaMood.doneSpeaking()
        if (::webView.isInitialized) webView.evaluateJavascript(
            "window.onZoyaNativeTtsDone && window.onZoyaNativeTtsDone()", null
        )
    }

    private fun evalJs(script: String) {
        runOnUiThread {
            if (::webView.isInitialized) webView.evaluateJavascript(script, null)
        }
    }

    private fun beginListening(language: String?) {
        // Prefer SpeechRecognizer (no system dialog; gives partial results
        // and RMS audio level for the voice screen). Fall back to the
        // recognizer intent activity when it is unavailable on the device.
        val useRecognizer = try {
            SpeechRecognizer.isRecognitionAvailable(this)
        } catch (_: Exception) {
            false
        }
        if (useRecognizer) startWithSpeechRecognizer(language) else launchRecognizer(language)
    }

    private fun startWithSpeechRecognizer(language: String?) {
        try {
            if (speechRecognizer == null) {
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
                speechRecognizer?.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) { BeepMute.unmute(this@MainActivity, 350) }
                    override fun onBeginningOfSpeech() { }
                    override fun onRmsChanged(rmsdB: Float) {
                        val now = System.currentTimeMillis()
                        if (now - lastLevelMs >= 90) {
                            lastLevelMs = now
                            evalJs("window.onZoyaNativeSpeechLevel && window.onZoyaNativeSpeechLevel($rmsdB)")
                        }
                    }
                    override fun onBufferReceived(buffer: ByteArray?) { }
                    override fun onEndOfSpeech() { }
                    override fun onError(error: Int) {
                        BeepMute.unmute(this@MainActivity)
                        val message = when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH -> "No speech detected"
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                                "Microphone permission denied. Android Settings mein Zoya ko mic permission dein."
                            SpeechRecognizer.ERROR_NETWORK,
                            SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                                "Voice service ko network error aaya. Internet check karein."
                            else -> "Voice input error ($error)"
                        }
                        evalJs("window.onZoyaNativeSpeechError && window.onZoyaNativeSpeechError(${JSONObject.quote(message)})")
                    }
                    override fun onResults(results: Bundle?) {
                        val spoken = results
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull().orEmpty()
                        if (spoken.isNotBlank()) {
                            evalJs("window.onZoyaNativeSpeechResult && window.onZoyaNativeSpeechResult(${JSONObject.quote(spoken)})")
                        } else {
                            evalJs("window.onZoyaNativeSpeechError && window.onZoyaNativeSpeechError('No speech detected')")
                        }
                    }
                    override fun onPartialResults(partialResults: Bundle?) {
                        val spoken = partialResults
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull().orEmpty()
                        if (spoken.isNotBlank()) {
                            evalJs("window.onZoyaNativeSpeechPartial && window.onZoyaNativeSpeechPartial(${JSONObject.quote(spoken)})")
                        }
                    }
                    override fun onEvent(eventType: Int, params: Bundle?) { }
                })
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, language?.takeIf { it.isNotBlank() } ?: "hi-IN")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Zoya ke liye boliye")
            }
            BeepMute.init(this)
            BeepMute.muteForMicStart(this)
            speechRecognizer?.startListening(intent)
        } catch (_: Exception) {
            BeepMute.unmute(this)
            evalJs("window.onZoyaNativeSpeechError && window.onZoyaNativeSpeechError('Voice input could not start')")
        }
    }

    private fun calendarCallback(ok: Boolean, payload: String) {
        evalJs("window.onZoyaCalendarResult && window.onZoyaCalendarResult($ok, ${JSONObject.quote(payload)})")
    }

    private fun launchListEvents(daysAhead: Int) {
        try {
            val now = System.currentTimeMillis()
            val until = now + daysAhead.toLong() * 86400000L
            val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
                .appendPath(now.toString())
                .appendPath(until.toString())
                .build()
            val projection = arrayOf("title", "begin", "end", "eventLocation")
            val events = JSONArray()
            contentResolver.query(uri, projection, null, null, "begin ASC")?.use { cursor ->
                while (cursor.moveToNext()) {
                    events.put(
                        JSONObject()
                            .put("title", cursor.getString(0) ?: "")
                            .put("begin", cursor.getLong(1))
                            .put("end", cursor.getLong(2))
                            .put("location", cursor.getString(3) ?: "")
                    )
                }
            }
            calendarCallback(true, events.toString())
        } catch (_: SecurityException) {
            pendingCalendarAction = "list"
            pendingCalendarDays = daysAhead
            requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), calendarPermissionRequest)
        } catch (_: Exception) {
            calendarCallback(false, "Calendar events nahi mil paye")
        }
    }

    private fun launchAddEvent(title: String, beginMs: Long, endMs: Long) {
        try {
            var calendarId = -1L
            contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                arrayOf(CalendarContract.Calendars._ID),
                null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) calendarId = cursor.getLong(0)
            }
            if (calendarId < 0) {
                calendarCallback(false, "Device par koi calendar account nahi mila")
                return
            }
            val values = ContentValues().apply {
                put(CalendarContract.Events.TITLE, title)
                put(CalendarContract.Events.DTSTART, beginMs)
                put(CalendarContract.Events.DTEND, endMs)
                put(CalendarContract.Events.CALENDAR_ID, calendarId)
                put(CalendarContract.Events.EVENT_TIMEZONE, java.util.TimeZone.getDefault().id)
            }
            val inserted = contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            calendarCallback(inserted != null, if (inserted != null) "added" else "Event add nahi ho paya")
        } catch (_: SecurityException) {
            pendingCalendarAction = "add"
            pendingCalendarTitle = title
            pendingCalendarBegin = beginMs
            pendingCalendarEnd = endMs
            requestPermissions(
                arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),
                calendarPermissionRequest
            )
        } catch (_: Exception) {
            calendarCallback(false, "Event add nahi ho paya")
        }
    }

    private fun notificationCallback(ok: Boolean, message: String) {
        evalJs("window.onZoyaNotificationResult && window.onZoyaNotificationResult($ok, ${JSONObject.quote(message)})")
    }

    private fun launchNotification(title: String, body: String) {
        try {
            val manager = getSystemService(NotificationManager::class.java)
            if (manager == null) {
                notificationCallback(false, "Notification service unavailable")
                return
            }
            val builder = if (android.os.Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(
                    NotificationChannel("zoya", "Zoya Notifications", NotificationManager.IMPORTANCE_DEFAULT)
                )
                Notification.Builder(this, "zoya")
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(this)
            }
            val notification = builder
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(Notification.BigTextStyle().bigText(body))
                .build()
            manager.notify(notificationPermissionRequest, notification)
            notificationCallback(true, "Notification bhej diya")
        } catch (_: SecurityException) {
            pendingNotificationTitle = title
            pendingNotificationBody = body
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                notificationPermissionRequest
            )
        } catch (_: Exception) {
            notificationCallback(false, "Notification nahi gaya")
        }
    }

    private fun launchCall(number: String) {
        // From another app the permission popup can't show: open the dialer
        // with the number instead of silently failing.
        if (!isOnScreen && checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            try {
                ZoyaScreenService.launch(this, Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")))
                evalJs("window.onZoyaCallResult && window.onZoyaCallResult(true, ${JSONObject.quote("Dialer khol diya, call button dabao")})")
            } catch (_: Exception) {
                evalJs("window.onZoyaCallResult && window.onZoyaCallResult(false, ${JSONObject.quote("Call ki permission chahiye, Zoya kholkar allow karo")})")
            }
            return
        }
        try {
            val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:$number"))
            // Through the accessibility service so it also works while Zoya is in the background.
            ZoyaScreenService.launch(this, intent)
            evalJs("window.onZoyaCallResult && window.onZoyaCallResult(true, ${JSONObject.quote("Calling $number…")})")
        } catch (_: SecurityException) {
            pendingPhoneNumber = number
            requestPermissions(arrayOf(Manifest.permission.CALL_PHONE), callPermissionRequest)
        } catch (_: Exception) {
            evalJs("window.onZoyaCallResult && window.onZoyaCallResult(false, ${JSONObject.quote("Call start nahi ho paya")})")
        }
    }

    private fun launchRecognizer(language: String?) {
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, language?.takeIf { it.isNotBlank() } ?: "hi-IN")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Zoya ke liye boliye")
            }
            systemRecognizerOpen = true
            startActivityForResult(intent, nativeSpeechRequest)
        } catch (_: ActivityNotFoundException) {
            if (::webView.isInitialized) webView.evaluateJavascript("window.onZoyaNativeSpeechError && window.onZoyaNativeSpeechError('Speech service unavailable on this device')", null)
        } catch (_: Exception) {
            if (::webView.isInitialized) webView.evaluateJavascript("window.onZoyaNativeSpeechError && window.onZoyaNativeSpeechError('Voice input could not start')", null)
        }
    }

    @Deprecated("Deprecated in Android API; retained for broad device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != nativeSpeechRequest) return
        if (resultCode == RESULT_OK) {
            val spoken = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            if (spoken.isNotBlank()) {
                val quoted = JSONObject.quote(spoken)
                webView.evaluateJavascript("window.onZoyaNativeSpeechResult && window.onZoyaNativeSpeechResult($quoted)", null)
            } else {
                webView.evaluateJavascript("window.onZoyaNativeSpeechError && window.onZoyaNativeSpeechError('No speech detected')", null)
            }
        } else {
            webView.evaluateJavascript("window.onZoyaNativeSpeechError && window.onZoyaNativeSpeechError('Voice input cancelled')", null)
        }
    }

    override fun onDestroy() {
        if (current === this) current = null
        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.destroy()
        }
        try { speechRecognizer?.destroy() } catch (_: Exception) { }
        speechRecognizer = null
        textToSpeech?.stop()
        textToSpeech?.shutdown()
        textToSpeech = null
        mainHandler.removeCallbacksAndMessages(null)
        khushiVoice?.shutdown()
        khushiVoice = null
        super.onDestroy()
    }
}
