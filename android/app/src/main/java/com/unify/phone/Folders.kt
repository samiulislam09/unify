package com.unify.phone

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract as Docs
import android.provider.DocumentsContract.Document as Doc
import com.unify.core.Unify
import com.unify.protocol.*
import com.unify.transport.Link
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

const val FOLDER = "browse"
const val SYNC = "sync"
const val SHOTS = "screenshots"

data class Entry(
    val uri: Uri,
    val name: String,
    val folder: Boolean,
    val size: Long,
    val at: Long,
    val mime: String,
)

fun screenshot(name: String, mime: String): Boolean {
    val n = name.lowercase().replace(Regex("[ _-]"), "")
    return mime in setOf("image/png", "image/jpeg", "image/webp") &&
        (n.startsWith("screenshot") || n.startsWith("screencapture")) &&
        name.substringAfterLast('.').lowercase() in setOf("png", "jpg", "jpeg", "webp")
}

class Folders(val app: Unify) {
    private val resolver = app.contentResolver
    private val sessions = mutableMapOf<String, Session>()

    private fun key(peer: String, mode: String) = "tree.$mode.$peer"

    fun tree(peer: String, mode: String) =
        app.prefs.getString(key(peer, mode), null)?.let { Uri.parse(it) }

    fun label(peer: String, mode: String) =
        tree(peer, mode)?.let {
            Docs.getTreeDocumentId(it).substringAfterLast('/').substringAfterLast(':').ifEmpty {
                "Shared folder"
            }
        }

    fun choose(peer: String, mode: String, tree: Uri?) {
        require(mode in listOf(FOLDER, SHOTS, SYNC))
        val old = this.tree(peer, mode)
        if (tree != null) {
            require(
                app.ui.value.peers.any { it.id == peer && it.files } &&
                    Docs.isTreeUri(tree) &&
                    tree.scheme == "content"
            )
            resolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        app.prefs.edit().putString(key(peer, mode), tree?.toString()).apply()
        if (
            old != null &&
                app.prefs.all.none { it.key.startsWith("tree.") && it.value == old.toString() }
        ) {
            runCatching {
                resolver.releasePersistableUriPermission(old, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        disconnect(peer)
        app.links[peer]?.let { connect(it) }
        app.refresh()
    }

    fun forget(peer: String) {
        disconnect(peer)
        for (mode in listOf(FOLDER, SHOTS, SYNC)) if (tree(peer, mode) != null)
            choose(peer, mode, null)
    }

    fun disconnect(peer: String) {
        sessions.remove(peer)?.close()
    }

    fun connect(link: Link) {
        disconnect(link.id)
        if (link.ready && link.peer.files) {
            val s = Session(link)
            sessions[link.id] = s
            s.start()
        }
    }

    fun request(link: Link, kind: String, data: JSONObject) {
        sessions[link.id]?.takeIf { it.link === link }?.handle(kind, data)
    }

    private fun root(tree: Uri) = Docs.buildDocumentUriUsingTree(tree, Docs.getTreeDocumentId(tree))

    private suspend fun children(
        folder: Uri,
        offset: Int,
        limit: Int,
        onlyShots: Boolean = false,
    ): List<Entry> =
        withContext(Dispatchers.IO) {
            val list = Docs.buildChildDocumentsUriUsingTree(folder, Docs.getDocumentId(folder))
            val cols =
                arrayOf(
                    Doc.COLUMN_DOCUMENT_ID,
                    Doc.COLUMN_DISPLAY_NAME,
                    Doc.COLUMN_MIME_TYPE,
                    Doc.COLUMN_SIZE,
                    Doc.COLUMN_LAST_MODIFIED,
                )
            val result = mutableListOf<Entry>()
            val cursor = resolver.query(list, cols, null, null, null) ?: error("Unavailable folder")
            cursor.use {
                if (offset > 0) it.moveToPosition(offset - 1)
                while (result.size < limit && it.moveToNext()) {
                    ensureActive()
                    val name = it.getString(1) ?: continue
                    val mime = it.getString(2).orEmpty()
                    if (onlyShots && !screenshot(name, mime)) continue
                    val uri = Docs.buildDocumentUriUsingTree(folder, it.getString(0))
                    result.add(
                        Entry(
                            uri,
                            name,
                            mime == Doc.MIME_TYPE_DIR,
                            if (it.isNull(3)) -1 else it.getLong(3),
                            it.getLong(4),
                            mime,
                        )
                    )
                }
            }
            result
        }

    private inner class Session(val link: Link) {
        val peer = link.id
        val folder = tree(peer, FOLDER)
        val shots = tree(peer, SHOTS)
        val handles = linkedMapOf<String, Entry>()
        var listJob: Job? = null
        var watcher: Job? = null
        val offers = mutableSetOf<Job>()
        var lastRequest = 0L
        private var reading = 0
        val browsing = mutableSetOf<Job>()

        fun valid() = sessions[peer] === this && link.ready && link.peer.files

        fun close() {
            watcher?.cancel()
            listJob?.cancel()
            browsing.toList().forEach { it.cancel() }
            offers.toList().forEach { it.cancel() }
            app.files.cancelFolderOffers(peer)
            if (link.phone) link.send("folder.closed")
        }

        fun start() {
            watcher =
                app.scope.launch {
                    shots?.let { launch { watch(it, true) } }
                    tree(peer, SYNC)?.takeIf { it != shots }?.let { launch { watch(it, false) } }
                }
        }

        suspend fun watch(path: Uri, images: Boolean) = coroutineScope {
            val since = now()
            var previous: Set<Uri>? = null
            var settling = emptyMap<Uri, Long>()
            var warned = false
            while (isActive && valid()) {
                try {
                    val entries = children(root(path), 0, 20001, images)
                    require(entries.size <= 20000)
                    val ready =
                        entries.filter {
                            !it.folder &&
                                it.size in 1..(if (images) 32L * 1024 * 1024 else 21474836480L)
                        }
                    val baseline = previous
                    val seen = mutableSetOf<Uri>()
                    val next = mutableMapOf<Uri, Long>()
                    for (file in ready) {
                        if (baseline == null || file.uri in baseline || file.at < since - 1000) {
                            seen.add(file.uri)
                        } else if (
                            settling[file.uri] == file.size &&
                                offers.size < 8 &&
                                app.files.items.value.size + offers.size < 23
                        ) {
                            send(file.uri, "")
                            seen.add(file.uri)
                        } else next[file.uri] = file.size
                    }
                    settling = next
                    previous = seen
                    warned = false
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (!warned)
                        app.note("Cannot check shared folder. Choose a smaller, accessible folder.")
                    warned = true
                }
                val awake = app.getSystemService(android.os.PowerManager::class.java).isInteractive
                delay(if (settling.isNotEmpty() || awake) 6000L else 30000L)
            }
        }

        fun send(uri: Uri, request: String) {
            if (!valid() || offers.size >= 12) return
            val job = app.files.offer(peer, listOf(uri), scoped = true, request = request)
            offers.add(job)
            job.invokeOnCompletion { offers.remove(job) }
        }

        private suspend fun search(root: Uri, query: String): List<Entry> {
            val todo = ArrayDeque<Uri>()
            val seen = mutableSetOf<Uri>()
            val result = mutableListOf<Entry>()
            todo.add(root)
            var budget = 5000
            while (todo.isNotEmpty() && seen.size < 100 && budget > 0 && result.size < 80) {
                val dir = todo.removeFirst()
                if (!seen.add(dir)) continue
                for (file in children(dir, 0, budget)) {
                    budget--
                    if (file.folder) todo.add(file.uri)
                    if (file.name.contains(query, ignoreCase = true)) result.add(file)
                    if (result.size >= 80) break
                }
            }
            return result
        }

        fun handle(kind: String, data: JSONObject) {
            val req = data.optString("request")
            if (
                !valid() ||
                    !link.phone ||
                    runCatching { java.util.UUID.fromString(req).toString() == req }
                        .getOrDefault(false)
                        .not()
            )
                return
            fun error(message: String) {
                link.send("folder.result", obj("request" to req, "error" to message))
            }
            if (folder == null) {
                error("On the phone, choose a shared folder under Devices.")
                return
            }
            val token = data.optString("token")
            val entry = handles[token]
            if (kind == "folder.read") {
                val offset = data.optLong("offset", -1)
                val length = data.optInt("length", -1)
                if (
                    entry == null ||
                        entry.folder ||
                        offset < 0 ||
                        offset >= entry.size ||
                        length !in 1..196608 ||
                        reading >= 3
                ) {
                    error("File unavailable")
                    return
                }
                reading++
                val job =
                    app.scope.launch {
                        try {
                            val content =
                                withContext(Dispatchers.IO) {
                                    val stream =
                                        app.contentResolver.openInputStream(entry.uri)
                                            ?: throw java.io.IOException()
                                    stream.use { input ->
                                        var left = offset
                                        while (left > 0) {
                                            ensureActive()
                                            val n = input.skip(left)
                                            check(n > 0)
                                            left -= n
                                        }
                                        val buf =
                                            ByteArray(
                                                minOf(length.toLong(), entry.size - offset).toInt()
                                            )
                                        val count = input.read(buf)
                                        check(count > 0)
                                        b64(if (count == buf.size) buf else buf.copyOf(count))
                                    }
                                }
                            if (valid())
                                link.send(
                                    "folder.result",
                                    obj("request" to req, "content" to content),
                                )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            error("File unavailable")
                        } finally {
                            reading--
                        }
                    }
                browsing.add(job)
                job.invokeOnCompletion { browsing.remove(job) }
                return
            }
            if (kind == "folder.get") {
                if (entry == null || entry.folder) {
                    error("Refresh the folder before downloading.")
                    return
                }
                send(entry.uri, req)
                return
            }
            val offset = data.optInt("offset", 0)
            if (offset !in 0..1000000 || (token.isNotEmpty() && entry?.folder != true)) {
                error("Open the shared folder again.")
                return
            }
            if (now() - lastRequest < 12) {
                error("Please refresh.")
                return
            }
            lastRequest = now()
            listJob?.cancel()
            listJob =
                app.scope.launch {
                    try {
                        val query = data.optString("query").trim().take(120)
                        val items =
                            if (query.isEmpty()) children(entry?.uri ?: root(folder), offset, 81)
                            else search(root(folder), query)
                        if (!valid()) return@launch
                        val rows = JSONArray()
                        items.take(80).forEach { file ->
                            val handle = uid()
                            handles[handle] = file
                            rows.put(
                                obj(
                                    "token" to handle,
                                    "name" to file.name.take(255),
                                    "directory" to file.folder,
                                    "size" to file.size,
                                    "modified" to file.at,
                                )
                            )
                        }
                        while (handles.size > 2048) handles.remove(handles.keys.first())
                        link.send(
                            "folder.result",
                            obj(
                                "request" to req,
                                "root" to label(peer, FOLDER)?.take(255),
                                "entries" to rows,
                                "more" to (items.size > 80),
                            ),
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        error("Phone folder unavailable. Select it again on the phone.")
                    }
                }
        }
    }
}
