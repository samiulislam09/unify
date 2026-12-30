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
    val diagnostics: Map<String, String> = emptyMap(),
    val network: String = "",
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
    val actions by lazy { com.unify.phone.Actions(this) }
    val folders by lazy { com.unify.phone.Folders(this) }
    var projection: com.unify.phone.ScreenService? = null

    fun detach(id: String) {
        if (actions.prompt.value?.peer == id) actions.prompt.value = null
        folders.disconnect(id)
        projection?.disconnect(id)
    }

    val cm by lazy { getSystemService(ClipboardManager::class.java) }
    private val net by lazy { getSystemService(ConnectivityManager::class.java) }
    private var discovery: Discovery? = null
    private var refreshNetwork: Job? = null
    private var networkId: Network? = null
    private var addresses = emptySet<String>()

    private fun scan() {
        discovery?.stop()
        lateinit var current: Discovery
        current =
            Discovery(
                this,
                {
                    scope.launch {
                        if (discovery === current)
                            note(
                                "Discovery unavailable. Retrying saved addresses. Check local network access."
                            )
                    }
                },
            ) { id, ip, port ->
                scope.launch {
                    if (
                        discovery !== current ||
                            !ui.value.active ||
                            (id !in found && found.size >= 48)
                    )
                        return@launch
                    val changed = found.put(id, ip to port) != (ip to port)
                    ui.value = ui.value.copy(nearby = ui.value.nearby + (id to ip))
                    if (changed && !prefs.contains("vpn.$id")) {
                        failures.remove(id)
                        connect(id)
                    }
                }
            }
        discovery = current
        current.start()
    }

    val releases by lazy { Releases(this) }
    val vault by lazy { Vault(this) }
    private val vaultIO = Dispatchers.IO.limitedParallelism(1)
    private var clock = ClipClock()
    private var generation = 0L
    private var processing: Job? = null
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

    private fun networkChanged(n: Network?, ips: Set<String>) {
        if (!ui.value.active || (n == networkId && ips == addresses)) return
        val initial = networkId == null
        networkId = n
        addresses = ips
        refreshNetwork?.cancel()
        discovery?.stop()
        discovery = null
        found.clear()
        failures.clear()
        retries.values.forEach { it.cancel() }
        retries.clear()
        // A different default route invalidates existing sockets. Do not interrupt
        // a QR handshake when the first callback arrives after Start sync.
        if (!initial) {
            for ((id, l) in links.toMap()) {
                l.stop()
                links.remove(id)
                detach(id)
                files.disconnect(id)
            }
        }
        ui.value =
            ui.value.copy(
                nearby = emptyMap(),
                network = if (n == null) "No network" else status().optString("network"),
                diagnostics = emptyMap(),
                online = if (initial) ui.value.online else emptySet(),
                status = if (initial) ui.value.status else emptyMap(),
                message =
                    if (n == null) "Waiting for a network"
                    else if (!initial) "Network changed. Reconnecting…" else ui.value.message,
            )
        if (n != null)
            refreshNetwork =
                scope.launch {
                    delay(450)
                    scan()
                    ui.value.peers.forEach { connect(it.id) }
                }
    }

    private fun localIps(props: LinkProperties?) =
        props
            ?.linkAddresses
            .orEmpty()
            .mapNotNull { it.address.takeIf { ip -> ip.isSiteLocalAddress }?.hostAddress }
            .toSet()

    private val network =
        object : ConnectivityManager.NetworkCallback() {
            override fun onLinkPropertiesChanged(n: Network, props: LinkProperties) {
                scope.launch { if (net.activeNetwork == n) networkChanged(n, localIps(props)) }
            }

            override fun onLost(n: Network) {
                scope.launch { if (n == networkId) networkChanged(null, emptySet()) }
            }
        }

    fun retryNow(id: String) {
        if (!ui.value.active || id in ui.value.online) return
        if (networkId == null) {
            note("Join your computer’s network first.")
            return
        }
        failures.remove(id)
        links.remove(id)?.stop()
        scan()
        connect(id)
    }

    override fun onCreate() {
        super.onCreate()
        scope.launch {
            try {
                identity = withContext(Dispatchers.IO) { Identity() }
                withContext(Dispatchers.IO) { files.pruneParts() }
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
        if (key == "history" && !flag("history")) forgetClip()
        if (key in listOf("clipboard", "filter", "images", "history")) {
            generation++
            processing?.cancel()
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
        val n = net.activeNetwork
        if (n != null) networkChanged(n, localIps(net.getLinkProperties(n)))
        else ui.value = ui.value.copy(network = "No network")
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
        generation++
        processing?.cancel()
        focusCheck?.cancel()
        cm.removePrimaryClipChangedListener(listener)
        refreshNetwork?.cancel()
        networkId = null
        addresses = emptySet()
        discovery?.stop()
        discovery = null
        failures.clear()
        ui.value = ui.value.copy(diagnostics = emptyMap(), network = "", message = "")
        links.values.forEach {
            detach(it.id)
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
        if (!initialized || !ui.value.active || networkId == null || id in links) return
        var p = ui.value.peers.find { it.id == id } ?: return
        found[id]?.let {
            if ((failures[id] ?: 0) % 2 == 0) p = p.copy(host = it.first, port = it.second)
        }
        prefs
            .getString("vpn." + id, null)
            ?.takeIf { it.isNotBlank() }
            ?.let { p = p.copy(host = it) }
        retries.remove(id)?.cancel()
        ui.value =
            ui.value.copy(diagnostics = ui.value.diagnostics + (id to "Connecting to ${p.host}…"))
        val link = Link(this, p)
        links[id] = link
        link.start()
    }

    fun route(id: String, ip: String) {
        if (ip.isNotBlank()) com.unify.security.localAddress(ip)
        prefs.edit().putString("vpn." + id, ip.ifBlank { null }).apply()
        links[id]?.let {
            it.stop()
            lost(id)
        }
        if (ui.value.active) connect(id)
        refresh()
    }

    fun connected(l: Link) {
        failures.remove(l.id)
        retries.remove(l.id)?.cancel()
        ui.value = ui.value.copy(diagnostics = ui.value.diagnostics - l.id)
        val saved = ui.value.peers.firstOrNull { it.id == l.id }
        if (saved != null && prefs.contains("vpn." + l.id)) l.peer = l.peer.copy(host = saved.host)
        save(l.peer)
        folders.connect(l)
        ui.value =
            ui.value.copy(online = ui.value.online + l.id, message = "Connected to ${l.peer.name}")
    }

    fun lost(
        id: String,
        reason: String = "Connection closed. Check that Unify is running on your computer.",
    ) {
        detach(id)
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
        failures[id] = (n + 1).coerceAtMost(32)
        val wait = backoff(n)
        ui.value =
            ui.value.copy(
                diagnostics = ui.value.diagnostics + (id to "$reason Retrying automatically.")
            )
        retries.remove(id)?.cancel()
        retries[id] =
            scope.launch {
                delay(wait)
                connect(id)
            }
    }

    fun save(p: Peer) {
        copies.permission(p.id, p.clipboard, now())
        ui.value = ui.value.copy(peers = ui.value.peers.filterNot { it.id == p.id } + p)
        val link = links[p.id]
        val changed = link != null && link.peer.files != p.files
        link?.peer = p
        if (changed && link != null) folders.connect(link)
        if (!p.clipboard) pending.remove(p.id)
        if (!p.files) files.disconnect(p.id)
        if (!p.calls) prefs.edit().remove("controlCalls." + p.id).apply()
        scope.launch { db.save(p) }
    }

    fun remove(id: String) {
        copies.permission(id, false, now())
        links.remove(id)?.apply {
            send("device.revoke")
            stop()
        }
        detach(id)
        folders.forget(id)
        prefs
            .edit()
            .remove("typing." + id)
            .remove("controlCalls." + id)
            .remove("media." + id)
            .remove("vpn." + id)
            .apply()
        retries.remove(id)?.cancel()
        pending.remove(id)
        files.disconnect(id)
        ui.value =
            ui.value.copy(
                peers = ui.value.peers.filterNot { it.id == id },
                online = ui.value.online - id,
                status = ui.value.status - id,
                diagnostics = ui.value.diagnostics - id,
                message = "Device removed",
            )
        scope.launch { db.remove(id) }
    }

    fun windowFocusChanged(hasFocus: Boolean, recover: Boolean = true) {
        focused = hasFocus
        focusCheck?.cancel()
        if (!hasFocus) return
        refresh()
        if (!recover) return
        // Android does not replay callbacks missed while another app held focus.
        // Give the window manager time to grant clipboard access before checking.
        focusCheck =
            scope.launch {
                delay(120)
                if (focused) capture(recovering = true)
            }
    }

    fun sendFromTile(): String {
        val was = focused
        val before = processing
        focused = true
        try {
            capture(recovering = true)
        } finally {
            focused = was
        }
        return if (before !== processing) "Checking the latest copy in Unify"
        else "No eligible new copy from the last minute"
    }

    private fun capture(recovering: Boolean = false) {
        if (
            !ui.value.active ||
                !flag("clipboard") ||
                (!flag("history") && ui.value.peers.none { it.clipboard }) ||
                access(focused, isKeyboard(this)) == Access.ReceiveOnly
        )
            return
        val clip =
            runCatching {
                    val description = cm.primaryClipDescription ?: return
                    if (recovering && !copies.fresh(description.timestamp, now())) return
                    if (!description.canForward()) {
                        processing?.cancel()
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
        if (!clip.description.canForward() || clip.itemCount != 1) return
        val image = clip.description.hasMimeType("image/*") && clip.getItemAt(0).uri != null
        processing?.cancel()
        if (clip.getItemAt(0).uri?.authority == ImageProvider.AUTHORITY) return
        ImageProvider.clear()
        pending.clear()
        if (image && !flag("images")) return
        val session = generation
        processing =
            scope.launch {
                val value =
                    if (image) {
                        val uri = clip.getItemAt(0).uri
                        try {
                            withContext(Dispatchers.IO) { imageFromUri(this@Unify, uri) }
                        } catch (_: CancellationException) {
                            return@launch
                        } catch (_: Exception) {
                            note("Image is unavailable. Try sharing it as a file.")
                            return@launch
                        }
                    } else {
                        val text = clip.plainText()
                        if (text == null || !allowed(text, flag("filter"))) {
                            pending.clear()
                            if (recovering) note("Clipboard skipped by privacy or text rules")
                            return@launch
                        }
                        ClipValue("text/plain", text)
                    }
                if (session == generation && ui.value.active && flag("clipboard")) publish(value, t)
            }
    }

    private fun rememberClip(value: ClipValue) {
        if (!flag("history")) return
        scope.launch {
            runCatching { withContext(vaultIO) { vault.save(value) } }
                .onFailure { note("Clipboard history unavailable") }
        }
    }

    fun pinClip(id: String) {
        scope.launch {
            runCatching { withContext(vaultIO) { vault.pin(id) } }
                .onFailure { note("Pin limit reached or copy unavailable") }
        }
    }

    fun forgetClip(id: String? = null) {
        scope.launch {
            runCatching { withContext(vaultIO) { vault.remove(id) } }
                .onFailure { note("Could not clear clipboard history") }
        }
    }

    private fun applyClip(value: ClipValue) {
        val clip =
            if (value.image) ImageProvider.clip(value.bytes()) else receivedClip(value.content)
        cm.setPrimaryClip(clip)
        if (!value.image) ImageProvider.clear()
        pending.clear()
    }

    fun restoreClip(id: String, clean: Boolean = false) {
        scope.launch {
            runCatching {
                    val source = withContext(vaultIO) { vault.load(id) }
                    val v =
                        if (clean && !source.image) source.copy(content = cleanCode(source.content))
                        else source
                    if (!flag("history")) return@launch
                    processing?.cancel()
                    clock = ClipClock()
                    clock.accept(now(), uid(), v.content)
                    applyClip(v)
                    note("Copied from history")
                }
                .onFailure { note("Could not restore clipboard") }
        }
    }

    private fun publish(v: ClipValue, t: Long) {
        val key = uid()
        if (!clock.accept(t, key, v.content)) return
        rememberClip(v)
        pending.clear()
        val targets = ui.value.peers.filter { it.clipboard && copies.eligible(it.id, t) }
        if (targets.isEmpty()) return
        note(
            if (targets.any { it.id in ui.value.online }) "Sending clipboard…"
            else "Clipboard waiting for a connection"
        )
        val payload = obj("mimeType" to v.mime, "content" to v.content, "hash" to hash(v.content))
        for (p in targets) {
            val link = links[p.id]
            if (v.image && link?.ready == true && !link.images) {
                note("Update the computer for image sync")
                continue
            }
            pending[p.id] = event(identity.id, p.id, "clipboard.updated", payload, key, t)
            link?.let { retry(it) }
        }
        scope.launch {
            delay((t + 60000 - now()).coerceAtLeast(1))
            if (pending.entries.removeAll { it.value.optString("id") == key })
                note("Clipboard expired. Check sync settings on both devices.")
        }
    }

    fun quickText(peer: String, text: String): Boolean {
        val link = links[peer] ?: return false
        if (
            !link.ready ||
                !link.peer.clipboard ||
                !flag("clipboard") ||
                !allowed(text, flag("filter"))
        )
            return false
        val key = uid()
        val e = ClipValue("text/plain", text).eventFor(identity.id, peer, key, now())
        pending[peer] = e
        retry(link)
        note("Sending to " + link.peer.name)
        scope.launch {
            delay(60000)
            if (pending[peer] === e) {
                pending.remove(peer)
                note("Clipboard delivery expired")
            }
        }
        return true
    }

    fun pendingImage(l: Link, e: JSONObject) =
        l.peer.clipboard &&
            flag("images") &&
            flag("clipboard") &&
            pending[l.id] === e &&
            e.getLong("timestamp") + 60000 > now()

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
        val v = ClipValue(d.getString("mimeType"), d.getString("content"))
        val key = e.getString("id")
        val t = e.getLong("timestamp")
        if (v.image && (!flag("images") || !l.images || v.content.length > 16 * PIECE)) return
        if (!v.image && (v.mime != "text/plain" || !allowed(v.content, flag("filter")))) return
        val session = generation
        scope.launch {
            try {
                if (v.image)
                    withContext(Dispatchers.Default) {
                        require(hash(v.content) == d.optString("hash"))
                        verifyImage(v.bytes())
                    }
                else if (hash(v.content) != d.optString("hash")) return@launch
                if (session != generation || !l.ready || !l.peer.clipboard || !flag("clipboard"))
                    return@launch
                if (clock.accept(t, key, v.content)) {
                    try {
                        applyClip(v)
                    } catch (_: Exception) {
                        clock = ClipClock()
                        note("Android denied clipboard access")
                        return@launch
                    }
                    rememberClip(v)
                    note(if (v.image) "Received clipboard image" else "Received clipboard text")
                }
                l.send("clipboard.ack", obj("eventId" to key))
            } catch (_: Exception) {
                note("Invalid clipboard image")
            }
        }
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
