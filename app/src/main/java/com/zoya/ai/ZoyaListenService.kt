package com.zoya.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import android.widget.Toast

/**
 * Keeps listening while the user is in other apps (started from Zoya, shows
 * a notification with Stop). Screen commands go to ZoyaScreenService;
 * anything else is ignored, so normal talk or a playing song does nothing.
 */
class ZoyaListenService : Service() {

    companion object {
        private const val TAG = "ZoyaListen"
        private const val CHANNEL = "zoya_screen_control"
        private const val NOTIF_ID = 4107
        const val ACTION_STOP = "com.zoya.ai.STOP_LISTEN"
        @Volatile var running = false
            private set
        /** While Zoya is speaking, don't listen (she would hear herself). */
        @Volatile var muteUntil = 0L
        /** Zoya asked a question ("call karun?"): the next words go to her even without "Zoya". */
        @Volatile var followUpUntil = 0L
        private const val PREFS = "zoya_listen"

        /** True after the user said "band karo"; then leaving the app doesn't restart listening. */
        fun userStopped(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("user_stopped", false)

        fun setUserStopped(context: Context, stopped: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("user_stopped", stopped).apply()
        }

        /** Zoya is talking (or fetching her voice): the mic stays closed. */
        @Volatile var zoyaTalking = false
            private set
        /** A question went to Zoya; the mic waits for her reply instead of beeping on. */
        @Volatile var awaitingReplyUntil = 0L
        @Volatile private var lastSpoken = ""
        @Volatile private var lastSpokenEndedAt = 0L
        /** Last time the user talked to Zoya (ball tap or "Zoya ..."): a live conversation. */
        @Volatile var conversationAt = 0L

        fun onSpeechStart(text: String) {
            zoyaTalking = true
            awaitingReplyUntil = 0
            lastSpoken = text
            instance?.pauseMic()
            instance?.startBargeInSoon()
        }

        fun onSpeechEnd() {
            if (!zoyaTalking) return
            zoyaTalking = false
            instance?.stopBargeIn()
            val now = System.currentTimeMillis()
            lastSpokenEndedAt = now
            muteUntil = maxOf(muteUntil.coerceAtMost(now + 900), now + 700)
            // Talking with Zoya: answer her back without saying "Zoya" again (like a real chat).
            if (now - conversationAt < 90_000) followUpUntil = maxOf(followUpUntil, now + 9000)
            instance?.resumeMic(800)
        }

        /** Words the mic caught that are just Zoya's own voice (speaker echo). Pure; unit tested. */
        fun isEcho(heard: String, spoken: String): Boolean {
            fun words(t: String) = t.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 1 }
            val h = words(heard)
            if (h.isEmpty()) return false
            val sp = words(spoken).toSet()
            if (sp.isEmpty()) return false
            val hit = h.count { it in sp }
            return hit >= 2 && hit * 10 >= h.size * 6
        }

        fun echoOfZoya(heard: List<String>): Boolean {
            val recent = zoyaTalking || System.currentTimeMillis() - lastSpokenEndedAt < 5000
            return recent && heard.isNotEmpty() && heard.all { isEcho(it, lastSpoken) }
        }

        /** Last command / tap / reply: for a short while the mic stays fully open (fast, nothing cut off). */
        @Volatile var activeAt = 0L
        /** After this much quiet, the mic waits silently (no beep) for a voice before opening. */
        const val ACTIVE_WINDOW_MS = 20_000L

        /** Pure; unit tested. True when the always-open mic loop should run (a live conversation). */
        fun conversationActive(now: Long, followUpUntil: Long, conversationAt: Long, activeAt: Long, awaitingReplyUntil: Long): Boolean =
            followUpUntil > now || awaitingReplyUntil > now ||
                now - conversationAt < ACTIVE_WINDOW_MS || now - activeAt < ACTIVE_WINDOW_MS

        /**
         * The silent voice gate opens the mic a moment after the user starts
         * talking, so "Zoya" often arrives clipped ("या", "ओया", "oya").
         * Pure; unit tested.
         */
        fun restoreClippedWake(text: String): String =
            Regex("^\\s*(?:ओया|ोया|या|oya|ya)(?=[\\s,।])[\\s,।]*", RegexOption.IGNORE_CASE).replace(text, "zoya ")

        /** The running listener, so the ball can restart a fresh listen at once. */
        @Volatile var instance: ZoyaListenService? = null

        fun start(context: Context) {
            val i = Intent(context, ZoyaListenService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i) else context.startService(i)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ZoyaListenService::class.java))
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var stopped = false
    private var failures = 0
    private var lastHeard = ""
    private val listenRunnable = Runnable { listen() }
    private var sessionStartedAt = 0L
    private var gotCallback = false
    /** The recognizer sometimes never answers (audio focus taken by another
     *  app, a call, Zoya's own voice); then Zoya went quiet forever. */
    private val watchdog = Runnable {
        if (stopped) return@Runnable
        if (!gotCallback) {
            Log.w(TAG, "recognizer stuck, recreating")
            recreateRecognizer()
            restart(300)
        }
    }

    private fun recreateRecognizer() {
        try { recognizer?.cancel() } catch (_: Exception) { }
        try { recognizer?.destroy() } catch (_: Exception) { }
        recognizer = null
    }

    private fun inPhoneCall(): Boolean {
        val am = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        return am.mode == android.media.AudioManager.MODE_IN_CALL || am.mode == android.media.AudioManager.MODE_IN_COMMUNICATION
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { setUserStopped(this, true); stopSelf(); return START_NOT_STICKY }
        if (!startInForeground()) {
            // Android refused the mic in the background; don't crash the app
            // (that also killed screen control and the ball). Open Zoya instead.
            running = false
            stopSelf()
            try {
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) { }
            return START_NOT_STICKY
        }
        instance = this
        if (!running) {
            running = true
            stopped = false
            ZoyaScreenService.instance?.setGlow(true)
            ZoyaMood.listening(false)
            main.post(listenRunnable)
        }
        return START_NOT_STICKY
    }

    /** Close the mic now (Zoya starts talking). */
    fun pauseMic() = main.post {
        main.removeCallbacks(listenRunnable)
        main.removeCallbacks(watchdog)
        stopVad()
        try { recognizer?.cancel() } catch (_: Exception) { }
        // Zoya's own voice plays on the media sound: never keep it muted.
        BeepMute.unmute(this)
        if (ZoyaMood.state != ZoyaMood.State.SPEAKING) ZoyaMood.idle()
    }

    /** Open the mic again shortly after Zoya finished. */
    fun resumeMic(delayMs: Long) { if (!stopped) main.post { restart(delayMs) } }

    /** Restart recognition right now (fresh session) after a ball tap. */
    fun listenNow() = main.post {
        if (stopped) return@post
        conversationAt = System.currentTimeMillis()
        awaitingReplyUntil = 0
        stopVad()
        try { recognizer?.cancel() } catch (_: Exception) { }
        main.removeCallbacks(listenRunnable)
        main.post(listenRunnable)
    }

    private fun startInForeground(): Boolean {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Zoya screen control", NotificationManager.IMPORTANCE_LOW))
        }
        val stopPi = PendingIntent.getService(
            this, 1, Intent(this, ZoyaListenService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val openPi = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        val n = b.setContentTitle("Zoya sun rahi hai")
            .setContentText("Bolo: neeche scroll karo, ___ par click karo, peeche jao")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .setContentIntent(openPi)
            .addAction(Notification.Action.Builder(null, "Stop", stopPi).build())
            .build()
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIF_ID, n)
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "startForeground refused: ${e.message}")
            false
        }
    }

    private fun listen() {
        if (stopped) return
        // Never open the mic while Zoya talks or while her reply is on its way:
        // she would hear herself, and starting the mic cuts her voice on many phones.
        if (zoyaTalking) { restart(500); return }
        val now = System.currentTimeMillis()
        if (awaitingReplyUntil > 0) {
            if (now < awaitingReplyUntil) { restart(500); return }
            awaitingReplyUntil = 0
            ZoyaMood.idle()
            toast("Jawab nahi aa paya. Internet ya API key check karo, phir ball dabakar dobara bolo.")
        }
        val wait = muteUntil - now
        if (wait > 0) { restart(minOf(wait, 2000L) + 100); return }
        // During a phone call the mic belongs to the call; check again shortly.
        if (inPhoneCall()) { stopVad(); recreateRecognizer(); restart(2500); return }
        // Quiet time: don't restart Google's recognizer every few seconds
        // (each restart played the "ting... tong" beep, like a train signal).
        // A silent voice gate (VadRecorder) waits and opens the mic only when
        // someone actually speaks.
        if (!vadTrigger && vadFailures < 3 &&
            !conversationActive(now, followUpUntil, conversationAt, activeAt, awaitingReplyUntil)) {
            startVadGate(); return
        }
        vadSession = vadTrigger
        vadTrigger = false
        try {
            if (recognizer == null) {
                if (!SpeechRecognizer.isRecognitionAvailable(this)) {
                    toast("Is phone par voice recognition nahi mila"); stopSelf(); return
                }
                recognizer = SpeechRecognizer.createSpeechRecognizer(this).also { it.setRecognitionListener(listener) }
            }
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
                .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1100L)
                .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1100L)
            gotCallback = false
            sessionStartedAt = System.currentTimeMillis()
            BeepMute.init(this)
            BeepMute.muteForMicStart(this)
            recognizer?.startListening(i)
            main.removeCallbacks(watchdog)
            main.postDelayed(watchdog, 15000)
        } catch (e: Exception) {
            Log.e(TAG, "listen failed: ${e.message}")
            restart(1500)
        }
    }

    private var vad: VadRecorder? = null
    private var vadFailures = 0
    /** The next listen() was asked for by the voice gate (someone started talking). */
    private var vadTrigger = false
    /** The current recognizer session was opened by the voice gate. */
    private var vadSession = false

    private fun startVadGate() {
        if (vad != null) return
        // Only one microphone owner at a time: the recognizer is idle here.
        BeepMute.unmute(this)
        if (ZoyaMood.state != ZoyaMood.State.SPEAKING) ZoyaMood.idle()
        val r = VadRecorder()
        vad = r
        val ok = try {
            r.start(
                onSpeechStart = {
                    if (vad === r && !stopped) {
                        stopVad()
                        if (!zoyaTalking) {
                            vadTrigger = true
                            // Let AudioRecord release the mic before the recognizer takes it.
                            main.removeCallbacks(listenRunnable)
                            main.postDelayed(listenRunnable, 120)
                        } else restart(500)
                    }
                },
                onSpeechEnd = { },
                onError = { msg ->
                    if (vad === r) {
                        vad = null
                        vadFailures++
                        Log.w(TAG, "voice gate failed ($vadFailures): $msg")
                        restart(600)
                    }
                }
            )
        } catch (e: Exception) { Log.w(TAG, "voice gate start: ${e.message}"); false }
        if (!ok) { vad = null; vadFailures++; restart(600) }
        else vadFailures = 0
    }

    // ---- Interrupting Zoya by talking over her (barge-in) ----
    private var bargeVad: VadRecorder? = null
    /** When the user last cut Zoya off by talking. */
    private var bargedAt = 0L
    /** Cut-offs where nobody was really talking (her own echo): after 2 it is turned off. */
    private var falseBarges = 0
    private val bargeRunnable = Runnable { startBargeIn() }

    fun startBargeInSoon() = main.post {
        main.removeCallbacks(bargeRunnable)
        // Give her voice a moment to start so the gate can learn how loud it is.
        main.postDelayed(bargeRunnable, 400)
    }

    private fun startBargeIn() {
        if (stopped || !zoyaTalking || bargeVad != null || falseBarges >= 2 || inPhoneCall()) return
        stopVad()
        val r = VadRecorder(
            config = VadConfig(frameMs = 30, minSpeechMs = 360, hangoverMs = 300),
            multiplier = 2.6, calibrateMs = 900, echoCancel = true
        )
        bargeVad = r
        val ok = try {
            r.start(
                onSpeechStart = {
                    if (bargeVad === r && zoyaTalking && !stopped) {
                        Log.i(TAG, "barge-in: user talked over Zoya")
                        stopBargeIn()
                        bargedAt = System.currentTimeMillis()
                        ZoyaQuickReply.stop()
                        MainActivity.stopSpeakingFromOutside()
                        ZoyaMood.doneSpeaking()
                        // Listen to what the user is saying right now, no "Zoya" needed.
                        val now = System.currentTimeMillis()
                        muteUntil = 0
                        conversationAt = now
                        followUpUntil = now + 12_000
                        main.removeCallbacks(listenRunnable)
                        main.postDelayed({ if (!stopped) listenNow() }, 150)
                    }
                },
                onSpeechEnd = { },
                onError = { msg -> if (bargeVad === r) { bargeVad = null; Log.w(TAG, "barge-in gate: $msg") } }
            )
        } catch (e: Exception) { Log.w(TAG, "barge-in start: ${e.message}"); false }
        if (!ok) bargeVad = null
    }

    fun stopBargeIn() {
        main.removeCallbacks(bargeRunnable)
        val r = bargeVad ?: return
        bargeVad = null
        try { r.stop() } catch (_: Exception) { }
    }

    /** After a cut-off, nothing real was heard: it was probably her own voice. */
    private fun noteBargeResult(realSpeech: Boolean) {
        if (bargedAt == 0L || System.currentTimeMillis() - bargedAt > 10_000) { bargedAt = 0; return }
        bargedAt = 0
        if (!realSpeech) {
            falseBarges++
            Log.i(TAG, "false barge-in ($falseBarges)")
        } else falseBarges = 0
    }

    private fun stopVad() {
        val r = vad ?: return
        vad = null
        try { r.stop() } catch (_: Exception) { }
    }

    private fun restart(delayMs: Long) {
        if (stopped) return
        main.removeCallbacks(listenRunnable)
        main.postDelayed(listenRunnable, delayMs)
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            // Sound stays muted until the session ends, so the end beep is swallowed too.
            // Quiet "Zoya" wake-word listening keeps the ball calm; it shows
            // listening only right after a tap or while talking with Zoya.
            if (followUpUntil > System.currentTimeMillis()) ZoyaMood.listening(false) else ZoyaMood.idle()
            // Ready: give the user up to 20 s more to finish speaking.
            main.removeCallbacks(watchdog); main.postDelayed(watchdog, 20000)
        }
        override fun onBeginningOfSpeech() {
            if (followUpUntil > System.currentTimeMillis()) ZoyaMood.listening(true)
            main.removeCallbacks(watchdog); main.postDelayed(watchdog, 25000)
        }
        override fun onRmsChanged(rmsdB: Float) { ZoyaMood.level(rmsdB) }
        override fun onBufferReceived(buffer: ByteArray?) { }
        override fun onEndOfSpeech() { if (followUpUntil > System.currentTimeMillis()) ZoyaMood.listening(false) else ZoyaMood.idle() }
        override fun onPartialResults(partialResults: Bundle?) { }
        override fun onEvent(eventType: Int, params: Bundle?) { }

        override fun onError(error: Int) {
            BeepMute.unmute(this@ZoyaListenService, 450)
            gotCallback = true
            main.removeCallbacks(watchdog)
            if (stopped) return
            noteBargeResult(false)
            // No match / silence / timeout are normal: listen again.
            failures = if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) 0 else failures + 1
            if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                toast("Mic permission chahiye, Zoya kholkar allow karein"); stopSelf(); return
            }
            Log.i(TAG, "recognizer error $error (failures=$failures)")
            // Busy / client / audio / server-disconnected errors leave the
            // recognizer broken; a fresh one fixes it. Never give up.
            if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) recreateRecognizer()
            restart(when {
                failures == 0 -> 250
                failures <= 3 -> 600
                failures <= 10 -> 2000
                else -> 5000
            })
        }

        override fun onResults(results: Bundle?) {
            BeepMute.unmute(this@ZoyaListenService, 450)
            gotCallback = true
            main.removeCallbacks(watchdog)
            if (stopped) return
            val rawTexts = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            val texts = if (vadSession) rawTexts.map { restoreClippedWake(it) } else rawTexts
            if (texts.any { it.isNotBlank() }) activeAt = System.currentTimeMillis()
            // Zoya's own voice from the speaker: ignore it (this caused endless talking to herself).
            if (zoyaTalking || echoOfZoya(texts)) { noteBargeResult(false); Log.i(TAG, "ignored echo $texts"); restart(400); return }
            noteBargeResult(texts.any { it.isNotBlank() })
            lastHeard = texts.firstOrNull().orEmpty().replace(wakeWord, " ").trim()
            failures = 0
            val first = texts.firstOrNull().orEmpty()
            // While the AI phone agent works, only "stop / band karo" is heard.
            if (ZoyaPhoneAgent.running) {
                if (texts.any { ScreenCommand.parse(it) is ScreenCommand.Stop }) { ZoyaPhoneAgent.stop(); toast("Kaam rok rahi hoon") }
                restart(400); return
            }
            // Phone routines: "Zoya, subah routine chalao", "routine banao gym: ...".
            val routineCmd = texts.asSequence().mapNotNull { RoutineCommand.parse(it) }.firstOrNull()
            if (routineCmd != null) {
                val (_, msg) = RoutineStore.handle(this@ZoyaListenService, routineCmd)
                toast(msg)
                restart(700); return
            }
            // "Zoya agent WhatsApp kholo aur Rahul ko hi bhejo" or
            // "Zoya, YouTube kholo aur Arijit ke gaane chalao" -> AI phone agent.
            // Fast built-in actions (call, YouTube/Google search, messages) win over the slower AI agent.
            val fastCmd = texts.asSequence().mapNotNull { ScreenCommand.parse(it) }.firstOrNull()
                ?.takeIf { it is ScreenCommand.Call || it is ScreenCommand.AppSearch || it is ScreenCommand.SendMessage }
            val agentGoal = texts.asSequence().mapNotNull { AgentTrigger.explicitGoal(it) }.firstOrNull()
                ?: if (fastCmd != null) null else texts.firstOrNull {
                    (wakeWord.containsMatchIn(it) || followUpUntil > System.currentTimeMillis()) && AgentTrigger.looksLikeMultiStep(it)
                }
                    ?.replace(wakeWord, " ")?.trim()
            if (!agentGoal.isNullOrBlank() && ScreenCommand.parse(first) !is ScreenCommand.Stop) {
                val err = ZoyaPhoneAgent.start(this@ZoyaListenService, agentGoal)
                toast(err ?: "Theek hai, kar rahi hoon: $agentGoal")
                restart(700); return
            }
            val cmd = texts.asSequence().mapNotNull { ScreenCommand.parse(it) }.firstOrNull()
            Log.i(TAG, "heard=$texts cmd=$cmd")
            val followUp = followUpUntil > System.currentTimeMillis()
            // A ball tap (followUp) counts as talking to Zoya, like saying "Zoya ...".
            val woke = texts.any { wakeWord.containsMatchIn(it) }
            if ((cmd is ScreenCommand.SendMessage || cmd is ScreenCommand.Call) && !followUp && !woke) {
                // Never send a message or call because of TV/background talk: it needs "Zoya ..." or a ball tap.
                toast("Iske liye ball tap karo ya 'Zoya' bolkar shuru karo")
            } else if (cmd is ScreenCommand.Click) {
                // Try every version the recognizer heard ("राहुल", "Rahul", "Rahul ki").
                val targets = listOf(cmd.target) + texts.mapNotNull { (ScreenCommand.parse(it) as? ScreenCommand.Click)?.target }
                val svc = ZoyaScreenService.instance
                if (svc == null) toast("Settings > Accessibility mein Zoya Screen Control ON karein")
                else svc.clickAny(targets.distinct()) { ok, msg ->
                    if (!ok) { toast(msg); ZoyaQuickReply.ack(this@ZoyaListenService, "fail") }
                    else { Log.i(TAG, msg); ZoyaQuickReply.ack(this@ZoyaListenService, "click") }
                }
            } else if (cmd != null) handle(cmd)
            else {
                val woken = texts.firstOrNull { wakeWord.containsMatchIn(it) }
                // Ball tap / "Zoya ..." + any phone task ("wifi on karo", "insta pe reels dikhao"): the AI agent does it.
                val task = (woken?.replace(wakeWord, " ")?.trim() ?: first.trim().takeIf { followUp })
                    ?.takeIf { AgentTrigger.looksLikeAction(it) }
                if (task != null && ZoyaScreenService.instance != null) {
                    val err = ZoyaPhoneAgent.start(this@ZoyaListenService, task)
                    if (err == null) { followUpUntil = 0; toast("Theek hai, kar rahi hoon: $task"); restart(700); return }
                    Log.i(TAG, "agent unavailable: $err")
                }
                when {
                    woken != null -> askZoya(woken.replace(wakeWord, " ").trim(), false)
                    // Answer to Zoya's question ("haan", "nahi") without saying "Zoya".
                    followUp && first.isNotBlank() -> { followUpUntil = 0; askZoya(first.trim(), false) }
                }
            }
            restart(if (cmd != null) 700 else 250)
        }
    }

    // "Zoya, Rahul ko call karo" from inside any app goes to the full assistant.
    private val wakeWord = Regex("^\\s*(?:hey\\s+|ok\\s+|hi\\s+)?(?:zoya|joya|जोया|ज़ोया|ज़ोया)[\\s,।]*", RegexOption.IGNORE_CASE)

    private fun askZoya(question: String, withScreen: Boolean) {
        if (question.isBlank()) return
        val screen = if (withScreen) ZoyaScreenService.instance?.screenText().orEmpty() else ""
        conversationAt = System.currentTimeMillis()
        followUpUntil = 0
        // Mic waits (no beeping restarts) until Zoya's reply starts; gives up after 30 s.
        awaitingReplyUntil = System.currentTimeMillis() + 30000
        ZoyaMood.feelUser(question)
        ZoyaMood.thinking()
        // In another app: answer right here, fast, looking at the screen.
        if (!ZoyaBall.appOnScreen && ZoyaQuickReply.canAnswer(this)) {
            val seen = if (withScreen) screen else ZoyaScreenService.instance?.screenText().orEmpty()
            ZoyaQuickReply.ask(this, question, seen)
            return
        }
        if (!MainActivity.askFromBackground(question, screen)) {
            // Zoya's screen was closed by Android: open it, it answers this question when ready.
            MainActivity.pendingAsk = question
            val opened = try { ZoyaScreenService.launch(this, Intent(this, MainActivity::class.java)) } catch (_: Exception) { false }
            if (!opened) {
                awaitingReplyUntil = 0
                ZoyaMood.idle()
                toast("Zoya app band hai, ek baar Zoya kholo")
            }
        }
    }

    private fun handle(cmd: ScreenCommand) {
        when (cmd) {
            is ScreenCommand.ReadScreen -> {
                if (ZoyaScreenService.instance == null) toast("Settings > Accessibility mein Zoya Screen Control ON karein")
                else askZoya(lastHeard.ifBlank { "Screen par kya hai?" }, true)
            }
            is ScreenCommand.Stop -> {
                ZoyaQuickReply.stop()
                if (ZoyaPhoneAgent.running) { ZoyaPhoneAgent.stop(); toast("Kaam rok rahi hoon") }
                else { toast("Zoya ne sunna band kiya"); setUserStopped(this, true); stopSelf() }
            }
            is ScreenCommand.OpenApp -> {
                if (AppLauncher.open(this, cmd.name)) { toast("${cmd.name} khol rahi hoon"); ZoyaQuickReply.ack(this, "open", cmd.name); return }
                // Not an app: maybe a name/button on screen ("Rahul kholo", "Downloads kholo").
                val svc = ZoyaScreenService.instance
                if (svc == null) { toast("${cmd.name} app nahi mila"); return }
                svc.clickAny(listOf(cmd.name)) { ok, _ ->
                    if (!ok) { toast("\"${cmd.name}\" na app mila, na screen par"); ZoyaQuickReply.ack(this, "fail") }
                    else ZoyaQuickReply.ack(this, "click")
                }
            }
            is ScreenCommand.Call -> PhoneActions.call(this, cmd.contact, cmd.video) { toast(it) }
            is ScreenCommand.AppSearch -> {
                // Speak first, then the video/song starts (she never talks over it).
                if (cmd.play) ZoyaQuickReply.ack(this, "play")
                PhoneActions.search(this, cmd.app, cmd.query, cmd.play) { toast(it) }
            }
            is ScreenCommand.SendMessage, is ScreenCommand.SearchOpen, is ScreenCommand.OpenIn -> {
                val svc = ZoyaScreenService.instance
                if (svc == null) { toast("Settings > Accessibility mein Zoya Screen Control ON karein"); return }
                svc.execute(cmd) { ok, msg -> toast(msg); Log.i(TAG, "$cmd -> $ok $msg") }
            }
            else -> {
                val svc = ZoyaScreenService.instance
                if (svc == null) { toast("Settings > Accessibility mein Zoya Screen Control ON karein"); return }
                svc.execute(cmd) { ok, msg ->
                    if (!ok) { toast(msg); if (cmd is ScreenCommand.ClickNth) ZoyaQuickReply.ack(this, "fail") }
                    else {
                        Log.i(TAG, msg)
                        if (cmd is ScreenCommand.ClickNth) ZoyaQuickReply.ack(this, "click")
                    }
                }
            }
        }
    }

    private fun toast(msg: String) = main.post { Toast.makeText(this, "Zoya: $msg", Toast.LENGTH_SHORT).show() }

    override fun onDestroy() {
        stopped = true
        running = false
        if (instance === this) instance = null
        main.removeCallbacks(listenRunnable)
        main.removeCallbacks(watchdog)
        stopVad()
        stopBargeIn()
        BeepMute.unmute(this)
        recreateRecognizer()
        ZoyaScreenService.instance?.setGlow(false)
        ZoyaMood.idle()
        super.onDestroy()
    }
}

/** Opens an installed app by its name ("chrome", "instagram"). */
object AppLauncher {
    fun open(context: Context, name: String): Boolean {
        val want = name.lowercase().trim()
        val pm = context.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = try { pm.queryIntentActivities(main, 0) } catch (_: Exception) { emptyList() }
        val best = apps.map { it to ScreenMatch.score(it.loadLabel(pm).toString(), want) }
            .filter { it.second > 0 }.maxByOrNull { it.second }?.first ?: return false
        val launch = pm.getLaunchIntentForPackage(best.activityInfo.packageName) ?: return false
        return try { ZoyaScreenService.launch(context, launch) } catch (_: Exception) { false }
    }
}
