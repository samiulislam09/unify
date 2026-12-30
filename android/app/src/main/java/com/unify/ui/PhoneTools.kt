package com.unify.ui

import android.app.Activity
import android.content.*
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.unify.core.Unify
import com.unify.phone.*
import com.unify.storage.Peer

@Composable
fun PhoneTools(app: Unify, p: Peer) {
    val state by app.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val active = app.projection
    val ready = app.links[p.id]?.phone == true && p.id in state.online
    var mode by rememberSaveable { mutableStateOf("") }
    var dialog by rememberSaveable { mutableStateOf(false) }
    var typing by rememberSaveable { mutableStateOf(false) }
    var gestures by rememberSaveable { mutableStateOf(false) }
    val picker =
        rememberLauncherForActivityResult(OpenDocumentTree()) { uri ->
            if (uri != null)
                runCatching { app.folders.choose(p.id, mode, uri) }
                    .onFailure { app.note("Please choose an accessible folder on this device.") }
        }
    val capture =
        rememberLauncherForActivityResult(StartActivityForResult()) { result ->
            if (
                result.resultCode == Activity.RESULT_OK &&
                    result.data != null &&
                    app.projection == null
            ) {
                runCatching {
                        context.startForegroundService(
                            Intent(context, ScreenService::class.java)
                                .putExtra("peer", p.id)
                                .putExtra("result", result.data)
                                .putExtra("control", gestures)
                                .putExtra("typing", typing)
                        )
                    }
                    .onFailure { app.note("Could not start screen sharing") }
            } else app.note("Screen sharing canceled")
            gestures = false
        }
    var confirmCamera by remember { mutableStateOf(false) }
    fun webcam() {
        context.startActivity(Intent(context, Webcam::class.java).putExtra("peer", p.id))
    }
    val camera =
        rememberLauncherForActivityResult(RequestPermission()) {
            if (it) webcam() else app.note("Camera permission denied")
        }
    if (ready && active == null)
        Row {
            OutlinedButton(
                onClick = {
                    dialog = true
                    gestures = false
                    typing = false
                }
            ) {
                Text("Mirror screen")
            }
            TextButton(onClick = { confirmCamera = true }) { Text("Webcam") }
        }
    if (confirmCamera)
        AlertDialog(
            onDismissRequest = { confirmCamera = false },
            title = { Text("Share camera with " + p.name + "?") },
            text = {
                Text(
                    "The live video is visible on this computer until you leave the camera screen. Audio is off."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmCamera = false
                        camera.launch(android.Manifest.permission.CAMERA)
                    }
                ) {
                    Text("Share camera")
                }
            },
            dismissButton = { TextButton(onClick = { confirmCamera = false }) { Text("Cancel") } },
        )
    if (p.files) {
        for (type in listOf(FOLDER, SHOTS, SYNC)) {
            val shot = type == SHOTS
            val label = remember(state.revision, p.id, type) { app.folders.label(p.id, type) }
            val title =
                if (shot) "Screenshot sync"
                else if (type == SYNC) "Sync new files" else "Folder browsing"
            Text(title + (if (label != null) " · " + label else ""))
            Hint(
                if (shot)
                    "Choose your Screenshots folder. New screenshot files are offered to " +
                        p.name +
                        " while connected. They can include private information."
                else if (type == SYNC)
                    "Offer new files in this folder to " +
                        p.name +
                        " while connected. Existing files, edits, deletions and subfolders are skipped."
                else
                    "Allow " +
                        p.name +
                        " to browse and download files in one folder and its subfolders."
            )
            Row {
                TextButton(
                    onClick = {
                        mode = type
                        picker.launch(null)
                    }
                ) {
                    Text(if (label == null) "Choose folder" else "Change folder")
                }
                if (label != null)
                    TextButton(onClick = { app.folders.choose(p.id, type, null) }) {
                        Text("Stop sharing")
                    }
            }
        }
    }
    if (dialog)
        AlertDialog(
            onDismissRequest = { dialog = false },
            title = { Text("Mirror to " + p.name + "?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "This computer can see your shared screen, including any private details shown. Stop from the sharing notification or this app."
                    )
                    if (app.flag("typing." + p.id)) {
                        Option("Allow typing this session", typing) { typing = !typing }
                        Hint(
                            "Typing shares the entire screen and can enter text in the focused app with Unify Keyboard."
                        )
                    }
                    if (TouchService.current != null) {
                        Option("Allow taps and swipes", gestures) { gestures = !gestures }
                        Hint(
                            "Control shares the entire display and lets this computer operate your phone until you stop sharing."
                        )
                    } else {
                        Hint(
                            "For optional tap control, enable Unify gestures in Accessibility, then allow taps for this session. Gestures can interact with other apps."
                        )
                        TextButton(
                            onClick = {
                                dialog = false
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                    )
                                }
                            }
                        ) {
                            Text("Accessibility settings")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        dialog = false
                        runCatching { capture.launch(captureIntent(context, gestures || typing)) }
                            .onFailure { app.note("Screen capture unavailable") }
                    }
                ) {
                    Text("Continue")
                }
            },
            dismissButton = { TextButton(onClick = { dialog = false }) { Text("Cancel") } },
        )
}

@Composable
fun ExtraPermissions(app: Unify, p: Peer) {
    val context = LocalContext.current
    val state by app.ui.collectAsStateWithLifecycle()
    val answer =
        rememberLauncherForActivityResult(RequestPermission()) { granted ->
            if (
                granted &&
                    !app.flag("controlCalls." + p.id) &&
                    app.ui.value.peers.any { it.calls && it.id == p.id }
            )
                app.toggle("controlCalls." + p.id)
            else if (!granted) app.note("Answer permission denied")
        }
    key(state.revision) {
        Option("Media controls", app.flag("media." + p.id)) { app.toggle("media." + p.id) }
        if (app.flag("media." + p.id) && com.unify.notifications.Mirror.current == null)
            TextButton(
                onClick = {
                    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }
            ) {
                Text("Allow notification access for playback")
            }
        Option("Remote typing", app.flag("typing." + p.id)) { app.toggle("typing." + p.id) }
        Hint("Allow text in the active field while mirroring with Unify Keyboard selected.")
        if (p.calls) {
            Option("Answer, reject and end calls", app.flag("controlCalls." + p.id)) {
                if (app.flag("controlCalls." + p.id)) app.toggle("controlCalls." + p.id)
                else answer.launch(android.Manifest.permission.ANSWER_PHONE_CALLS)
            }
        }
    }
    val saved = app.prefs.getString("vpn." + p.id, "").orEmpty()
    var ip by remember(saved) { mutableStateOf(saved) }
    OutlinedTextField(
        ip,
        { ip = it.trim() },
        label = { Text("Private VPN address") },
        singleLine = true,
    )
    Hint(
        "For use away from home, connect both devices to your VPN and enter this computer’s VPN IP. Clear it to use local discovery."
    )
    TextButton(
        onClick = {
            runCatching { app.route(p.id, ip) }
                .onFailure { app.note("Enter a private numeric IP address") }
        }
    ) {
        Text("Apply address")
    }
}
