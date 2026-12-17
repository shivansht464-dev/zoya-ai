package com.zoya.ai

import android.Manifest
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fast, AI-free phone actions for ball-tap commands: calling a contact and
 * searching/playing in YouTube, Google, Play Store, Maps or Spotify.
 */
object PhoneActions {
    private const val TAG = "ZoyaActions"
    private const val YT = "com.google.android.youtube"

    private fun has(ctx: Context, perm: String) =
        Build.VERSION.SDK_INT < 23 || ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED

    private fun installed(ctx: Context, pkg: String) = ctx.packageManager.getLaunchIntentForPackage(pkg) != null

    private fun open(ctx: Context, intent: Intent): Boolean =
        try { ZoyaScreenService.launch(ctx, intent) } catch (e: Exception) { Log.e(TAG, "launch: ${e.message}"); false }

    /** Digits in "98765 43210" or "plus 91 ..." when the user speaks a number. Pure; unit tested. */
    fun spokenNumber(s: String): String? {
        val d = s.filter { it.isDigit() || it == '+' }
        return if (d.count { it.isDigit() } >= 6 && s.filter { it.isLetter() }.length <= 4) d else null
    }

    fun call(ctx: Context, contact: String, video: Boolean, cb: (String) -> Unit) {
        val number = spokenNumber(contact)
        var name = contact
        var sure = number != null
        var phone = number
        if (phone == null) {
            if (!has(ctx, Manifest.permission.READ_CONTACTS)) {
                cb("Contacts permission nahi hai. Zoya app mein ek baar 'Rahul ko call karo' bolkar permission do"); return
            }
            val c = MessageSender.findContact(ctx, contact)
            if (c == null) {
                open(ctx, Intent(Intent.ACTION_DIAL))
                cb("Contacts mein \"$contact\" nahi mila, dialer khol diya"); return
            }
            name = c.name; phone = c.phone; sure = c.score >= 55
        }
        if (video) {
            val err = ZoyaPhoneAgent.start(ctx, "WhatsApp kholo, '$name' ki chat kholo aur video call button dabao")
            cb(err ?: "$name ko WhatsApp video call laga rahi hoon"); return
        }
        val tel = Uri.parse("tel:" + Uri.encode(phone))
        if (sure && has(ctx, Manifest.permission.CALL_PHONE) && open(ctx, Intent(Intent.ACTION_CALL, tel))) {
            cb("$name ko call kar rahi hoon"); return
        }
        open(ctx, Intent(Intent.ACTION_DIAL, tel))
        cb(if (sure) "$name ka number dial par hai, call button dabao" else "$name ka number mila, sahi ho to call dabao")
    }

    fun search(ctx: Context, app: String, query: String, play: Boolean, cb: (String) -> Unit) {
        when (app) {
            "youtube" -> {
                val inApp = installed(ctx, YT)
                fun go(url: String) {
                    val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    if (inApp) i.setPackage(YT)
                    if (!open(ctx, i) && inApp) open(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }
                if (!play) { go(YoutubeResolver.searchUrl(query)); cb("YouTube par \"$query\" dhoondh rahi hoon"); return }
                cb("YouTube par \"$query\" chala rahi hoon")
                Thread {
                    val id = try {
                        val c = URL(YoutubeResolver.fetchUrl(query)).openConnection() as HttpURLConnection
                        c.connectTimeout = 5000; c.readTimeout = 6000
                        c.setRequestProperty("User-Agent", YoutubeResolver.USER_AGENT)
                        c.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                        val html = c.inputStream.bufferedReader().use { it.readText() }
                        c.disconnect()
                        YoutubeResolver.firstVideoId(html)
                    } catch (e: Exception) { Log.e(TAG, "yt: ${e.message}"); null }
                    go(if (id != null) YoutubeResolver.watchUrl(id) else YoutubeResolver.searchUrl(query))
                }.start()
            }
            "spotify" -> {
                val ok = open(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:" + Uri.encode(query))))
                if (!ok) { search(ctx, "youtube", query, play, cb); return }
                cb("Spotify par \"$query\" khol rahi hoon")
            }
            "playstore" -> {
                open(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=" + Uri.encode(query))))
                cb("Play Store par \"$query\" dhoondh rahi hoon")
            }
            "maps" -> {
                open(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(query))))
                cb("Maps par \"$query\" dhoondh rahi hoon")
            }
            else -> {
                val ok = open(ctx, Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, query)) ||
                    open(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(query))))
                cb(if (ok) "Google par \"$query\" dhoondh rahi hoon" else "Search nahi khul paya")
            }
        }
    }
}
