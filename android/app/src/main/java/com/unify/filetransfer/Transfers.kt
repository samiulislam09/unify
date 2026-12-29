package com.unify.filetransfer

import android.content.*
import android.net.Uri
import android.provider.*
import com.unify.core.Unify
import com.unify.protocol.*
import com.unify.storage.Record
import com.unify.transport.Link
import java.io.*
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okhttp3.*
import okio.BufferedSink
import org.json.JSONObject

data class Item(
    val id: String,
    val peer: String,
    val name: String,
    val size: Long,
    val sha: String,
    val uri: Uri? = null,
    val state: String = "Review",
    val done: Long = 0,
    val start: Long = now(),
)

class Transfers(val app: Unify) {
    val items = MutableStateFlow<Map<String, Item>>(emptyMap())
    private val calls = mutableMapOf<String, Call>()
    private val resolver = app.contentResolver
    private val scope = app.scope

    private fun add(j: Item) {
        items.update { it + (j.id to j) }
        scope.launch {
            delay(180000)
            if (items.value[j.id]?.state in listOf("Review", "Offered", "Accepted")) cancel(j.id)
        }
    }

    private fun finish(id: String, status: String) {
        val j = items.value[id] ?: return
        items.update { it - id }
        calls.remove(id)
        scope.launch {
            app.db.record(Record(id, j.name, status, now()))
            app.db.prune()
        }
    }

    fun disconnect(peer: String) {
        items.value.values.filter { it.peer == peer }.forEach { cancel(it.id) }
    }

    fun cancel(id: String) {
        val item = items.value[id] ?: return
        app.links[item.peer]?.send("file.cancel", obj("id" to id))
        calls[id]?.cancel()
        finish(id, "Canceled")
    }

    fun accept(id: String) {
        val j = items.value[id] ?: return
        if (j.state != "Review") return
        if (app.links[j.peer]?.send("file.accept", obj("id" to id)) == true)
            items.update { it + (id to j.copy(state = "Accepted")) }
    }

    private fun validName(n: String) =
        n.isNotBlank() &&
            n.toByteArray().size <= 200 &&
            !n.startsWith('.') &&
            n.none { it == '/' || it == '\\' || it == ':' || it.isISOControl() }

    fun offer(peer: String, uris: List<Uri>) {
        scope.launch {
            for (uri in uris.take(24)) {
                val link = app.links[peer] ?: return@launch
                if (!link.ready || !link.peer.files || items.value.size >= 24) return@launch
                runCatching {
                        app.note("Checking file…")
                        val j =
                            withContext(Dispatchers.IO) {
                                require(
                                    uri.scheme == "content" &&
                                        !uri.authority.orEmpty().startsWith("com.unify")
                                )
                                val name =
                                    resolver
                                        .query(
                                            uri,
                                            arrayOf(OpenableColumns.DISPLAY_NAME),
                                            null,
                                            null,
                                            null,
                                        )
                                        ?.use { if (it.moveToFirst()) it.getString(0) else null }
                                        ?: error("name")
                                require(validName(name))
                                val digest = MessageDigest.getInstance("SHA-256")
                                var size = 0L
                                resolver.openInputStream(uri)!!.use { input ->
                                    val buf = ByteArray(131072)
                                    while (true) {
                                        val n = input.read(buf)
                                        if (n < 0) break
                                        size += n
                                        require(size <= 21474836480L)
                                        digest.update(buf, 0, n)
                                    }
                                }
                                Item(uid(), peer, name, size, b64(digest.digest()), uri, "Offered")
                            }
                        check(
                            link.peer.files &&
                                link.send(
                                    "file.offer",
                                    obj(
                                        "id" to j.id,
                                        "name" to j.name,
                                        "size" to j.size,
                                        "sha" to j.sha,
                                    ),
                                )
                        )
                        add(j)
                        app.note("File offered")
                    }
                    .onFailure { app.note("Could not offer this file") }
            }
        }
    }

    fun event(l: Link, kind: String, d: JSONObject) {
        val id = d.getString("id")
        if (java.util.UUID.fromString(id).toString() != id) return
        val item = items.value[id]
        if (kind == "file.offer") {
            if (item != null || items.value.size >= 24) return
            val j = Item(id, l.id, d.getString("name"), d.getLong("size"), d.getString("sha"))
            if (!validName(j.name) || j.size !in 0..21474836480L || decode(j.sha).size != 32) return
            add(j)
            app.note("Incoming file from " + l.peer.name)
            if (l.peer.auto) accept(id)
            return
        }
        if (item == null || item.peer != l.id) return
        when (kind) {
            "file.cancel",
            "file.reject" -> {
                calls[id]?.cancel()
                finish(id, "Canceled")
            }
            "file.accept" -> {
                val token = d.getString("ticket")
                if (
                    item.state !in listOf("Offered", "Accepted") ||
                        !token.matches(Regex("[0-9a-f-]{72}"))
                )
                    return
                val j = item.copy(state = "Transferring", start = now())
                items.update { it + (id to j) }
                val request =
                    Request.Builder()
                        .url("https://unify.local:" + (l.peer.port + 1) + "/file/" + id)
                        .header("Authorization", "Bearer " + token)
                if (j.uri != null)
                    request.put(
                        object : RequestBody() {
                            override fun contentType(): MediaType? = null

                            override fun contentLength() = j.size

                            override fun writeTo(sink: BufferedSink) {
                                resolver.openInputStream(j.uri)!!.use {
                                    copy(j, it, sink.outputStream())
                                }
                            }
                        }
                    )
                val call = l.http.newCall(request.build())
                calls[id] = call
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            call.execute().use { r ->
                                check(r.isSuccessful)
                                if (j.uri == null) {
                                    val body = r.body!!
                                    check(body.contentLength() == j.size)
                                    download(j, body.byteStream())
                                }
                            }
                        }
                        if (j.uri == null) l.send("file.complete", obj("id" to id))
                        finish(id, "Complete")
                    } catch (_: Exception) {
                        l.send("file.cancel", obj("id" to id))
                        finish(id, "Failed")
                    }
                }
            }
        }
    }

    private fun copy(j: Item, input: InputStream, out: OutputStream) {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(131072)
        var n = 0L
        var last = 0L
        while (true) {
            if (!items.value.containsKey(j.id)) throw IOException("canceled")
            val count = input.read(buf)
            if (count < 0) break
            n += count
            if (n > j.size) throw IOException("size")
            digest.update(buf, 0, count)
            out.write(buf, 0, count)
            if (now() > last + 150 || n == j.size) {
                items.update { if (it.containsKey(j.id)) it + (j.id to j.copy(done = n)) else it }
                last = now()
            }
        }
        if (n != j.size || b64(digest.digest()) != j.sha) throw IOException("integrity")
    }

    private fun download(j: Item, input: InputStream) {
        val v =
            ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, j.name)
                put(MediaStore.Downloads.RELATIVE_PATH, "Download/Unify/")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
        val uri =
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: error("destination")
        try {
            resolver.openOutputStream(uri)!!.use { copy(j, input, it) }
            check(j.id in items.value)
            v.clear()
            v.put(MediaStore.Downloads.IS_PENDING, 0)
            check(resolver.update(uri, v, null, null) == 1)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }
}
