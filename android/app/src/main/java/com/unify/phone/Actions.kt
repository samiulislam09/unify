package com.unify.phone

import android.content.*
import android.media.session.MediaSessionManager
import android.net.Uri
import android.telecom.TelecomManager
import com.unify.core.Unify
import com.unify.notifications.Mirror
import com.unify.protocol.*
import com.unify.transport.Link
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

fun webLink(text: String): Boolean =
    runCatching {
            val u = java.net.URI(text)
            text.length <= 4096 &&
                u.scheme in listOf("http", "https") &&
                !u.host.isNullOrEmpty() &&
                u.rawUserInfo == null
        }
        .getOrDefault(false)

data class Prompt(
    val peer: String,
    val title: String,
    val value: String,
    val dial: Boolean = false,
) {
    fun open(context: Context) {
        val i =
            if (dial) Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", value, null))
            else Intent(Intent.ACTION_VIEW, Uri.parse(value)).addCategory(Intent.CATEGORY_BROWSABLE)
        context.startActivity(i)
    }
}

class Actions(val app: Unify) {
    val prompt = MutableStateFlow<Prompt?>(null)
    var callState = 0
    private val last = mutableMapOf<String, Long>()

    @Suppress("DEPRECATION")
    fun handle(link: Link, kind: String, data: JSONObject) {
        val id = link.id
        if (now() - (last[id] ?: 0) < 350) return
        last[id] = now()
        val action = data.optString("action")
        val value = data.optString("value")
        val message =
            runCatching {
                    when (kind) {
                        "phone.media" -> {
                            check(app.flag("media." + id) && Mirror.current != null)
                            val player =
                                app.getSystemService(MediaSessionManager::class.java)
                                    .getActiveSessions(ComponentName(app, Mirror::class.java))
                                    .first()
                                    .transportControls
                            when (action) {
                                "play" -> player.play()
                                "pause" -> player.pause()
                                "next" -> player.skipToNext()
                                "previous" -> player.skipToPrevious()
                                else -> error("action")
                            }
                            "Playback command sent"
                        }
                        "phone.link" -> {
                            check(link.peer.clipboard && app.flag("clipboard") && webLink(value))
                            prompt.value = Prompt(id, "Link from " + link.peer.name, value)
                            "Open Unify on the phone to review the link"
                        }
                        else -> {
                            check(app.flag("calls") && link.peer.calls)
                            if (action == "dial") {
                                require(value.matches(Regex("[+]?[0-9]{3,20}")))
                                prompt.value =
                                    Prompt(id, "Dial request from " + link.peer.name, value, true)
                                "Review the number on the phone"
                            } else {
                                check(app.flag("controlCalls." + id))
                                val tm = app.getSystemService(TelecomManager::class.java)
                                when (action) {
                                    "answer" -> {
                                        check(callState == 1)
                                        tm.acceptRingingCall()
                                    }
                                    "reject" -> {
                                        check(callState == 1 && tm.endCall())
                                    }
                                    "hangup" -> {
                                        check(callState == 2 && tm.endCall())
                                    }
                                    else -> error("action")
                                }
                                "Call command sent"
                            }
                        }
                    }
                }
                .getOrElse { "Unavailable. Check phone permissions and active session." }
        link.send("phone.message", obj("message" to message))
    }
}
