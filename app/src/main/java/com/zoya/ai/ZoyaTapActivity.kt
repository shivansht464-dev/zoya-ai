package com.zoya.ai

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast

/**
 * Invisible, instant activity opened by a tap on the floating ball.
 *
 * Android 11+ only gives the microphone to a foreground service that was
 * started while the app was visible, and Android 14+ crashes the whole app
 * if it is started from the background. A tap on the overlay does not count
 * as "visible", so the ball opens this see-through screen for a moment,
 * starts listening from here, and closes again. The user stays in their app.
 */
class ZoyaTapActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val micOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!micOk) {
            // Ask inside Zoya where the mic permission prompt lives.
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish(); return
        }
        ZoyaListenService.setUserStopped(this, false)
        ZoyaListenService.muteUntil = 0
        ZoyaListenService.followUpUntil = System.currentTimeMillis() + 12000
        ZoyaListenService.conversationAt = System.currentTimeMillis()
        ZoyaListenService.awaitingReplyUntil = 0
        ZoyaMood.listening(false)
        try {
            ZoyaListenService.start(this)
            Toast.makeText(this, "Zoya: Haan, bolo…", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Log.e("ZoyaTap", "listen start failed: ${e.message}")
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        // Stay visible a moment so Android lets the service take the mic.
        Handler(Looper.getMainLooper()).postDelayed({ finish(); overridePendingTransition(0, 0) }, 700)
    }

    override fun onPause() { super.onPause(); overridePendingTransition(0, 0) }
}
