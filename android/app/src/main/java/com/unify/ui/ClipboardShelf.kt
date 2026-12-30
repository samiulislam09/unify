package com.unify.ui

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.unify.clipboard.*
import com.unify.core.Unify
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.*

@Composable
fun ShareNames(files: List<Uri>) {
    val resolver = LocalContext.current.contentResolver
    var names by remember(files) { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(files) {
        names =
            withContext(Dispatchers.IO) {
                files.map { uri ->
                    runCatching {
                            resolver
                                .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                                ?.use { if (it.moveToFirst()) it.getString(0) else null }
                        }
                        .getOrNull() ?: "Shared file"
                }
            }
    }
    names.forEach { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

@Composable
fun ClipboardShelf(app: Unify) {
    val context = LocalContext.current
    val state by app.ui.collectAsStateWithLifecycle()
    val rev by app.vault.revision.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val on = remember(state.revision) { app.flag("history") }
    val clips by
        produceState<List<SavedClip>>(emptyList(), on, rev) {
            value =
                if (!on) emptyList()
                else
                    try {
                        withContext(Dispatchers.IO) { app.vault.list(value) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        app.note("Could not open encrypted history")
                        emptyList()
                    }
        }
    Panel {
        Option("Clipboard history", on) { if (on) confirm = "disable" else app.toggle("history") }
        Hint(
            "Keep 20 recent copies and up to 20 pins encrypted on this phone. Copying from history only changes this device."
        )
        if (on) {
            if (!state.active || !app.flag("clipboard"))
                Hint("Start sync and enable Clipboard sync to save new copies.")
            OutlinedTextField(
                query,
                { query = it },
                label = { Text("Search history") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            val matches = clips.filter { it.text.contains(query.trim(), ignoreCase = true) }
            if (matches.isEmpty())
                Hint(if (clips.isEmpty()) "No saved copies yet" else "No matching copies")
            matches.forEach { clip ->
                HorizontalDivider()
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    clip.thumbnail?.let {
                        Image(it.asImageBitmap(), "Image preview", Modifier.size(68.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(clip.text.take(240), maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Hint(
                            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                .format(Date(clip.time))
                        )
                    }
                }
                val action = remember(clip.id) { smartAction(clip.text) }
                if (action != null)
                    TextButton(
                        onClick = {
                            if (action == Smart.CODE) app.restoreClip(clip.id, true)
                            else
                                runCatching {
                                        val target =
                                            when (action) {
                                                Smart.DIAL ->
                                                    Intent(
                                                        Intent.ACTION_DIAL,
                                                        Uri.fromParts(
                                                            "tel",
                                                            clip.text.filter {
                                                                it.isDigit() || it == '+'
                                                            },
                                                            null,
                                                        ),
                                                    )
                                                Smart.ADDRESS ->
                                                    Intent(
                                                        Intent.ACTION_VIEW,
                                                        Uri.parse(
                                                            "geo:0,0?q=" + Uri.encode(clip.text)
                                                        ),
                                                    )
                                                else ->
                                                    Intent(Intent.ACTION_VIEW, Uri.parse(clip.text))
                                            }
                                        context.startActivity(target)
                                    }
                                    .onFailure { app.note("No app available for that action.") }
                        }
                    ) {
                        Text(action.label)
                    }
                Row {
                    TextButton(onClick = { app.restoreClip(clip.id) }) { Text("Copy") }
                    TextButton(onClick = { app.pinClip(clip.id) }) {
                        Text(if (clip.pinned) "Unpin" else "Pin")
                    }
                    TextButton(onClick = { app.forgetClip(clip.id) }) { Text("Delete") }
                }
            }
            if (clips.isNotEmpty())
                TextButton(onClick = { confirm = "clear" }) {
                    Text("Clear history", color = MaterialTheme.colorScheme.error)
                }
        }
    }
    if (confirm.isNotEmpty())
        AlertDialog(
            onDismissRequest = { confirm = "" },
            title = { Text("Delete all saved copies?") },
            text = {
                Text(
                    if (confirm == "disable") "History will also turn off."
                    else "This clears history on this phone only."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (confirm == "disable") app.toggle("history") else app.forgetClip()
                        query = ""
                        confirm = ""
                    }
                ) {
                    Text("Delete all")
                }
            },
            dismissButton = { TextButton(onClick = { confirm = "" }) { Text("Cancel") } },
        )
}
