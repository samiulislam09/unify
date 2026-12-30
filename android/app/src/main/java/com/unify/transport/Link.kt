package com.unify.transport

import com.unify.clipboard.*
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
    var images = false
        private set

    var phone = false
        private set

    fun writable() = ready && (socket?.queueSize() ?: Long.MAX_VALUE) < 400000

    private val assembly = PictureAssembly()
    private var sending: Job? = null
    private var socket: WebSocket? = null
    private var last = now()
    private var lastStatus = ""

    private fun report() {
        val data = app.status()
        if (data.toString() != lastStatus && send("device.status", data))
            lastStatus = data.toString()
    }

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
                            assembly.expire()
                            if (now() - last > if (ready) 50000 else 80000) {
                                failed(java.net.SocketTimeoutException())
                                break
                            }
                            if (ready) {
                                send("connection.ping")
                                report()
                                app.retry(this@Link)
                            }
                        }
                    }
            } catch (e: Exception) {
                failed(e)
            }
        }
    }

    fun emit(e: JSONObject): Boolean {
        if (
            e.optString("type") == "clipboard.updated" &&
                e.optJSONObject("payload")?.optString("mimeType") == PNG
        ) {
            if (!images || !ready) return false
            sending?.cancel()
            sending =
                scope.launch {
                    for (part in imageParts(e)) {
                        val frame = withContext(Dispatchers.Default) { part.toString() }
                        if (
                            !ready ||
                                !app.pendingImage(this@Link, e) ||
                                frame.length > 524288 ||
                                socket?.send(frame) != true
                        )
                            break
                    }
                }
            return true
        }
        val s = e.toString()
        return s.toByteArray().size <= 524288 && socket?.send(s) == true
    }

    fun send(kind: String, payload: JSONObject = JSONObject()) =
        ready && emit(event(app.identity.id, id, kind, payload))

    fun stop() {
        heartbeat?.cancel()
        sending?.cancel()
        assembly.reset()
        ready = false
        socket?.cancel()
        token = ""
    }

    private fun failed(error: Throwable? = null) {
        if (app.links[id] !== this) return
        stop()
        app.lost(
            id,
            when (error) {
                is javax.net.ssl.SSLException,
                is java.security.cert.CertificateException ->
                    "Could not verify the computer. Check its address, identity and clock."
                is java.net.SocketTimeoutException ->
                    "No response. Wake your computer and check the firewall."
                is java.net.ConnectException ->
                    "Cannot reach Unify. Check the network and desktop app."
                is IllegalArgumentException ->
                    "Invalid session. Check both clocks and app versions."
                else -> "Connection closed. Check that both devices are on the same network."
            },
        )
    }

    override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
        scope.launch { failed(t) }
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
                    if (app.links[id] !== this@Link) return@launch
                    challenged = true
                    val hello =
                        obj(
                            "key" to me.key,
                            "signature" to sig,
                            "os" to "Android",
                            "name" to android.os.Build.MODEL,
                            "caps" to
                                JSONArray(
                                    listOf(
                                        "clipboard",
                                        PNG_CAP,
                                        "files",
                                        "phone.v1",
                                        "status",
                                        "notifications",
                                        "calls",
                                    )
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
                    val caps = data.optJSONArray("caps") ?: JSONArray()
                    phone = (0 until caps.length()).any { caps.optString(it) == "phone.v1" }
                    images = (0 until caps.length()).any { caps.optString(it) == PNG_CAP }
                    peer = peer.copy(seen = now())
                    ready = true
                    app.connected(this@Link)
                    report()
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
                        "clipboard.updated" ->
                            if (data.optString("mimeType") == "text/plain")
                                app.receive(this@Link, e)
                        "clipboard.image" ->
                            if (
                                images &&
                                    peer.clipboard &&
                                    app.flag("clipboard") &&
                                    app.flag("images")
                            ) {
                                runCatching { assembly.part(e) }
                                    .onFailure { assembly.reset() }
                                    .getOrNull()
                                    ?.let { app.receive(this@Link, it) }
                            } else assembly.reset()
                        "clipboard.ack" -> app.ack(id, data.getString("eventId"))
                        "phone.media",
                        "phone.link",
                        "phone.call" -> if (phone) app.actions.handle(this@Link, kind, data)
                        "folder.read",
                        "folder.list",
                        "folder.get" ->
                            if (peer.files && phone) app.folders.request(this@Link, kind, data)
                        "screen.type",
                        "screen.stop",
                        "screen.watch",
                        "screen.gesture" ->
                            if (phone) {
                                app.projection?.command(this@Link, kind, data)
                                com.unify.phone.Webcam.current?.command(this@Link, kind, data)
                            }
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
            } catch (e: Exception) {
                failed(e)
            }
        }
    }
}
