package com.zoya.ai

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.util.Log

/**
 * "Rahul ko message karo ki kal milte hain": finds Rahul in contacts, opens
 * his WhatsApp chat (or SMS) with the text and presses Send. With no contact
 * ("message bhejo ok") it sends in the chat already open on screen.
 * Only runs on the user's spoken/typed command.
 */
object MessageSender {
    private const val TAG = "ZoyaMessage"
    private val main by lazy { Handler(Looper.getMainLooper()) }

    data class Contact(val name: String, val phone: String, val score: Int)

    /** Indian numbers without country code get 91. Pure; unit tested. */
    fun waNumber(phone: String): String {
        val d = phone.filter { it.isDigit() }
        return when {
            d.length == 10 -> "91$d"
            d.length == 11 && d.startsWith("0") -> "91" + d.drop(1)
            d.length > 12 && d.startsWith("00") -> d.drop(2)
            else -> d
        }
    }

    fun findContact(ctx: Context, name: String): Contact? {
        if (Build.VERSION.SDK_INT >= 23 &&
            ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        var best: Contact? = null
        try {
            ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                null, null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    val n = c.getString(0) ?: continue
                    val p = c.getString(1) ?: continue
                    val s = ScreenMatch.score(n, name)
                    if (s > (best?.score ?: 0)) best = Contact(n, p, s)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "contacts failed: ${e.message}")
        }
        return best?.takeIf { it.score >= 30 }
    }

    private fun installed(ctx: Context, pkg: String): Boolean =
        ctx.packageManager.getLaunchIntentForPackage(pkg) != null

    fun send(svc: ZoyaScreenService, contact: String?, text: String, cb: (Boolean, String) -> Unit) {
        if (contact.isNullOrBlank()) { svc.sendHere(text, cb); return }
        val ctx = svc.applicationContext
        val found = findContact(ctx, contact)
        if (found == null) {
            // Not in contacts (or no permission): let the AI agent find the chat in WhatsApp.
            val err = ZoyaPhoneAgent.start(ctx, "WhatsApp kholo, '$contact' ki chat dhoondo aur ye message bhejo: $text")
            cb(err == null, err ?: "Contacts mein \"$contact\" nahi mila, WhatsApp mein dhoondh rahi hoon")
            return
        }
        // Weak name match: open the chat with the text, but let the user press Send.
        val sure = found.score >= 55
        val waPkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { installed(ctx, it) }
        val intent = if (waPkg != null) {
            Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=${waNumber(found.phone)}&text=" + Uri.encode(text)))
                .setPackage(waPkg)
        } else {
            Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + found.phone.filter { it.isDigit() || it == '+' }))
                .putExtra("sms_body", text)
        }
        try {
            ZoyaScreenService.launch(ctx, intent)
        } catch (e: Exception) {
            cb(false, "Message app nahi khul paya"); return
        }
        val where = if (waPkg != null) "WhatsApp" else "SMS"
        if (!sure) { cb(true, "${found.name} ki $where chat mein message likh diya. Sahi insaan hai to Send dabao."); return }
        fun press(left: Int) {
            main.postDelayed({
                val onApp = svc.appRoot()?.packageName?.toString().orEmpty()
                val inRightApp = if (waPkg != null) onApp == waPkg else onApp != ctx.packageName
                when {
                    inRightApp && svc.tapSend() -> cb(true, "${found.name} ko $where par message bhej diya")
                    left > 0 -> press(left - 1)
                    else -> cb(false, "${found.name} ki chat khul gayi, Send button nahi mila. Send dabao.")
                }
            }, if (left == 8) 2500L else 800L)
        }
        press(8)
    }
}
