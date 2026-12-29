package com.unify.transport

import com.unify.core.*
import com.unify.protocol.*
import com.unify.security.*
import com.unify.storage.*
import kotlinx.coroutines.*
import okhttp3.*
import org.json.*

class Link(val app: Unify, var peer: Peer, private var token: String = "") : WebSocketListener() {
    val id = peer.id
    private val scope = app.scope
    lateinit var http: OkHttpClient
    private var socket: WebSocket? = null
    private var last = now()
    private var heartbeat: Job? = null
    private val recent = linkedSetOf<String>()
    private var challenged = false
    private var burst = 0
    private var window = now()
    var ready = false
        private set

    fun start() {
        scope.launch {
            try {
                http = withContext(Dispatchers.IO) { client(peer) }
                if (app.links[id] !== this@Link) return@launch
                socket =
                    http.newWebSocket(
                        Request.Builder().url("wss://unify.local:${peer.port}/ws").build(),
                        this@Link,
                    )
                heartbeat =
                    scope.launch {
                        while (isActive) {
                            delay(15000)
                            if (now() - last > if (ready) 50000 else 80000) {
                                failed()
                                break
                            }
                            if (ready) {
                                send("connection.ping")
                                send("device.status", app.status())
                                app.retry(this@Link)
                            }
                        }
                    }
            } catch (_: Exception) {
                failed()
            }
        }
    }

    fun emit(e: JSONObject): Boolean {
        val s = e.toString()
        return s.toByteArray().size <= 524288 && socket?.send(s) == true
    }

    fun send(kind: String, payload: JSONObject = JSONObject()) =
        ready && emit(event(app.identity.id, id, kind, payload))

    fun stop() {
        heartbeat?.cancel()
        ready = false
        socket?.cancel()
        token = ""
    }

    private fun failed() {
        if (app.links[id] !== this) return
        stop()
        app.lost(id)
    }

    override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
        scope.launch { failed() }
    }

    override fun onClosing(ws: WebSocket, code: Int, reason: String) {
        scope.launch { failed() }
    }

    override fun onMessage(ws: WebSocket, text: String) {
        if (text.length > 524288) {
            ws.cancel()
            return
        }
        scope.launch {
            if (app.links[id] !== this@Link) return@launch
            try {
                if (now() > window + 1000) {
                    window = now()
                    burst = 0
                }
                require(++burst <= 50 && text.toByteArray().size <= 524288)
                val e = JSONObject(text)
                val me = app.identity
                require(valid(e, id, if (challenged) me.id else "*"))
                last = now()
                val kind = e.getString("type")
                val data = e.getJSONObject("payload")
                if (!challenged) {
                    require(kind == "device.hello")
                    val nonce = data.getString("nonce")
                    require(nonce.length in 1..80)
                    val sig = withContext(Dispatchers.IO) { me.sign(nonce, id) }
                    challenged = true
                    val hello =
                        obj(
                            "key" to me.key,
                            "signature" to sig,
                            "os" to "Android",
                            "name" to android.os.Build.MODEL,
                            "caps" to
                                JSONArray(
                                    listOf("clipboard", "files", "status", "notifications", "calls")
                                ),
                            "token" to token,
                        )
                    check(
                        emit(
                            event(
                                me.id,
                                id,
                                if (token.isEmpty()) "device.hello" else "device.pair.request",
                                hello,
                            )
                        )
                    )
                    token = ""
                } else if (!ready) {
                    require(kind == "device.pair.accept")
                    peer = peer.copy(seen = now())
                    ready = true
                    app.connected(this@Link)
                    send("device.status", app.status())
                    app.retry(this@Link)
                } else {
                    val key = e.getString("id")
                    if (!recent.add(key) && kind != "clipboard.updated") return@launch
                    if (recent.size > 512) recent.remove(recent.first())
                    when (kind) {
                        "connection.ping" -> send("connection.pong")
                        "device.revoke" -> app.remove(id)
                        "device.status" -> app.remote(id, data)
                        "device.ring" -> if (peer.ring) app.ring()
                        "clipboard.updated" -> app.receive(this@Link, e)
                        "clipboard.ack" -> app.ack(id, data.getString("eventId"))
                        "file.offer",
                        "file.accept",
                        "file.cancel",
                        "file.complete",
                        "file.reject" -> if (peer.files) app.files.event(this@Link, kind, data)
                        "notification.dismissed",
                        "notification.reply" ->
                            if (peer.alerts && app.flag("alerts"))
                                com.unify.notifications.Mirror.current?.action(kind, data)
                    }
                }
            } catch (_: Exception) {
                failed()
            }
        }
    }
}
