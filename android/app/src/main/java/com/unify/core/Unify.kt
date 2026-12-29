package com.unify.core

import android.app.Application
import android.content.*
import android.media.RingtoneManager
import android.net.*
import android.os.*
import androidx.room.Room
import com.unify.clipboard.*
import com.unify.discovery.Discovery
import com.unify.filetransfer.Transfers
import com.unify.pairing.invitation
import com.unify.protocol.*
import com.unify.security.Identity
import com.unify.storage.*
import com.unify.transport.Link
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

data class State(
    val peers: List<Peer> = emptyList(),
    val online: Set<String> = emptySet(),
    val nearby: Map<String, String> = emptyMap(),
    val status: Map<String, String> = emptyMap(),
    val message: String = "",
    val active: Boolean = false,
    val revision: Int = 0,
)

class Unify : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val ui = MutableStateFlow(State())
    val links = mutableMapOf<String, Link>()
    val prefs by lazy { getSharedPreferences("preferences", MODE_PRIVATE) }
    val db by lazy { Room.databaseBuilder(this, Database::class.java, "unify.db").build().data() }
    val files by lazy { Transfers(this) }
    val cm by lazy { getSystemService(ClipboardManager::class.java) }
    private val net by lazy { getSystemService(ConnectivityManager::class.java) }
    private val discovery by lazy {
        Discovery(this) { id, ip, port ->
            scope.launch {
                if (
                    ui.value.active &&
                        (ui.value.nearby.size < 48 || ui.value.nearby.containsKey(id))
                ) {
                    found[id] = ip to port
                    ui.value = ui.value.copy(nearby = ui.value.nearby + (id to ip))
                    connect(id)
                }
            }
        }
    }
    private var clock = ClipClock()
    private val pending = mutableMapOf<String, JSONObject>()
    private val found = mutableMapOf<String, Pair<String, Int>>()
    private val failures = mutableMapOf<String, Int>()
    private val retries = mutableMapOf<String, Job>()
    lateinit var identity: Identity
    private val copies = CopyWindow()
    private var focused = false
    private var focusCheck: Job? = null
    var initialized = false
    private val listener = ClipboardManager.OnPrimaryClipChangedListener { capture() }
    private val network =
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) {
                scope.launch {
                    if (!ui.value.active) return@launch
                    found.clear()
                    ui.value = ui.value.copy(nearby = emptyMap())
                    discovery.stop()
                    delay(700)
                    if (ui.value.active) {
                        discovery.start()
                        ui.value.peers.forEach { connect(it.id) }
                    }
                }
            }
        }

    override fun onCreate() {
        super.onCreate()
        scope.launch {
            try {
                identity = withContext(Dispatchers.IO) { Identity() }
                val peers = db.peers()
                peers.forEach { copies.permission(it.id, it.clipboard, 0) }
                ui.value = ui.value.copy(peers = peers)
                initialized = true
                refresh()
                if (ui.value.active) ui.value.peers.forEach { connect(it.id) }
            } catch (_: Exception) {
                note("Could not open device identity or storage")
            }
        }
    }

    fun flag(key: String) = prefs.getBoolean(key, key == "filter" || key == "clipboard")

    fun toggle(key: String) {
        prefs.edit().putBoolean(key, !flag(key)).apply()
        if (key == "clipboard" || key == "filter") {
            pending.clear()
            copies.start(now())
        }
        refresh()
    }

    fun refresh() {
        ui.value = ui.value.copy(revision = ui.value.revision + 1)
    }

    fun note(s: String) {
        ui.value = ui.value.copy(message = s)
    }

    fun start() {
        if (ui.value.active) return
        ui.value = ui.value.copy(active = true)
        copies.start(now())
        cm.addPrimaryClipChangedListener(listener)
        net.registerDefaultNetworkCallback(network)
        if (net.activeNetwork == null) discovery.start()
        ui.value.peers.forEach { connect(it.id) }
    }

    fun stop() {
        ui.value =
            ui.value.copy(
                active = false,
                online = emptySet(),
                nearby = emptyMap(),
                status = emptyMap(),
            )
        runCatching { net.unregisterNetworkCallback(network) }
        focusCheck?.cancel()
        cm.removePrimaryClipChangedListener(listener)
        discovery.stop()
        links.values.forEach {
            it.stop()
            files.disconnect(it.id)
        }
        links.clear()
        retries.values.forEach { it.cancel() }
        retries.clear()
        pending.clear()
        found.clear()
    }

    fun pair(raw: String, host: String) {
        runCatching {
                require(initialized && ui.value.active)
                val (p, secret) = invitation(raw, host)
                require(
                    p.id != identity.id &&
                        links[p.id] == null &&
                        ui.value.peers.none { it.id == p.id }
                )
                val link = Link(this, p, secret)
                links[p.id] = link
                link.start()
                note("Approve this phone on ${p.name}")
            }
            .onFailure {
                note(
                    "Check the code, network and sync service. Already paired devices reconnect automatically."
                )
            }
    }

    fun connect(id: String) {
        if (!initialized || !ui.value.active || id in links) return
        var p = ui.value.peers.find { it.id == id } ?: return
        found[id]?.let {
            if ((failures[id] ?: 0) % 2 == 0) p = p.copy(host = it.first, port = it.second)
        }
        val link = Link(this, p)
        links[id] = link
        link.start()
    }

    fun connected(l: Link) {
        failures.remove(l.id)
        save(l.peer)
        ui.value =
            ui.value.copy(online = ui.value.online + l.id, message = "Connected to ${l.peer.name}")
    }

    fun lost(id: String) {
        links.remove(id)
        files.disconnect(id)
        val p = ui.value.peers.find { it.id == id }
        if (p == null) {
            note("Pairing failed or declined. Request a fresh code.")
            return
        }
        if (id in ui.value.online) save(p.copy(seen = now()))
        ui.value =
            ui.value.copy(
                online = ui.value.online - id,
                status = ui.value.status - id,
                message = "Reconnecting to ${p.name}…",
            )
        val n = failures[id] ?: 0
        failures[id] = n + 1
        retries.remove(id)?.cancel()
        retries[id] =
            scope.launch {
                delay(backoff(n))
                connect(id)
            }
    }

    fun save(p: Peer) {
        copies.permission(p.id, p.clipboard, now())
        ui.value = ui.value.copy(peers = ui.value.peers.filterNot { it.id == p.id } + p)
        links[p.id]?.peer = p
        if (!p.clipboard) pending.remove(p.id)
        if (!p.files) files.disconnect(p.id)
        scope.launch { db.save(p) }
    }

    fun remove(id: String) {
        copies.permission(id, false, now())
        links.remove(id)?.apply {
            send("device.revoke")
            stop()
        }
        retries.remove(id)?.cancel()
        pending.remove(id)
        files.disconnect(id)
        ui.value =
            ui.value.copy(
                peers = ui.value.peers.filterNot { it.id == id },
                online = ui.value.online - id,
                status = ui.value.status - id,
                message = "Device removed",
            )
        scope.launch { db.remove(id) }
    }

    fun windowFocusChanged(hasFocus: Boolean) {
        focused = hasFocus
        focusCheck?.cancel()
        if (!hasFocus) return
        refresh()
        // Android does not replay callbacks missed while another app held focus.
        // Give the window manager time to grant clipboard access before checking.
        focusCheck =
            scope.launch {
                delay(120)
                if (focused) capture(recovering = true)
            }
    }

    private fun capture(recovering: Boolean = false) {
        if (
            !ui.value.active ||
                !flag("clipboard") ||
                ui.value.peers.none { it.clipboard } ||
                access(focused, isKeyboard(this)) == Access.ReceiveOnly
        )
            return
        val clip =
            runCatching {
                    val description = cm.primaryClipDescription ?: return
                    if (recovering && !copies.fresh(description.timestamp, now())) return
                    if (!description.canForward()) {
                        pending.clear()
                        return
                    }
                    cm.primaryClip
                }
                .getOrNull() ?: return
        // The clipboard may have changed between the metadata check and read.
        val t = clip.description.timestamp.takeIf { it > 0 } ?: if (recovering) return else now()
        if (!copies.fresh(t, now())) return
        copies.observed(t)
        val targets = ui.value.peers.filter { it.clipboard && copies.eligible(it.id, t) }
        if (targets.isEmpty()) return
        val s = clip.plainText()
        if (!clip.description.canForward() || s == null || !allowed(s, flag("filter"))) {
            pending.clear()
            if (recovering) note("Clipboard skipped by privacy or text rules")
            return
        }
        val key = uid()
        if (!clock.accept(t, key, s)) return
        note(
            if (targets.any { it.id in ui.value.online }) "Sending clipboard…"
            else "Clipboard waiting for a connection"
        )
        for (p in targets) {
            val e =
                event(
                    identity.id,
                    p.id,
                    "clipboard.updated",
                    obj("content" to s, "mimeType" to "text/plain", "hash" to hash(s)),
                    key,
                    t,
                )
            pending[p.id] = e
            links[p.id]?.let { retry(it) }
        }
        scope.launch {
            delay(60000)
            if (pending.entries.removeAll { it.value.optString("id") == key }) {
                note(
                    "Clipboard expired. Check the connection and clipboard permissions on both devices."
                )
            }
        }
    }

    fun retry(l: Link) {
        val e = pending[l.id] ?: return
        if (
            l.ready &&
                l.peer.clipboard &&
                flag("clipboard") &&
                e.getLong("timestamp") + 60000 > now()
        )
            l.emit(e)
    }

    fun ack(id: String, key: String) {
        if (pending[id]?.optString("id") == key) {
            pending.remove(id)
            note("Clipboard delivered")
        }
    }

    fun receive(l: Link, e: JSONObject) {
        if (!l.peer.clipboard || !flag("clipboard")) return
        val d = e.getJSONObject("payload")
        val s = d.getString("content")
        val key = e.getString("id")
        if (
            d.optString("mimeType") != "text/plain" ||
                !allowed(s, flag("filter")) ||
                hash(s) != d.optString("hash")
        )
            return
        if (clock.accept(e.getLong("timestamp"), key, s)) {
            try {
                cm.setPrimaryClip(receivedClip(s))
                pending.clear()
                note("Received clipboard text")
            } catch (_: Exception) {
                clock = ClipClock()
                note("Android denied clipboard access")
                return
            }
        }
        l.send("clipboard.ack", obj("eventId" to key))
    }

    fun remote(id: String, d: JSONObject) {
        val b = d.optInt("battery", -1)
        val label =
            if (b in 0..100) "$b%" + (if (d.optBoolean("charging")) " · Charging" else "")
            else "Online"
        ui.value = ui.value.copy(status = ui.value.status + (id to label))
    }

    fun status(): JSONObject {
        val bat = getSystemService(BatteryManager::class.java)
        val cap = net.getNetworkCapabilities(net.activeNetwork)
        val type =
            when {
                cap?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "Wi-Fi"
                cap?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "Ethernet"
                cap?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "Cellular"
                else -> "Other"
            }
        return obj(
            "battery" to bat.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY),
            "charging" to bat.isCharging,
            "network" to type,
        )
    }

    fun ring() {
        scope.launch {
            runCatching {
                val r =
                    RingtoneManager.getRingtone(
                        this@Unify,
                        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                    )
                r.play()
                delay(9000)
                r.stop()
            }
        }
    }
}
