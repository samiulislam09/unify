package com.unify.ui

import android.Manifest.permission.*
import android.content.*
import android.content.pm.PackageManager
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.journeyapps.barcodescanner.*
import com.unify.MainActivity
import com.unify.clipboard.*
import com.unify.core.*
import com.unify.notifications.Mirror
import com.unify.protocol.now
import com.unify.services.SyncService
import java.util.Date
import kotlinx.coroutines.launch

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
            content = content,
        )
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun Hint(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
}

@Composable
private fun Option(name: String, on: Boolean, toggle: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = { toggle() })
    }
}

@Composable
fun Home(a: MainActivity, app: Unify) {
    val state by app.ui.collectAsStateWithLifecycle()
    val jobs by app.files.items.collectAsStateWithLifecycle()
    val history by
        remember { app.db.history() }.collectAsStateWithLifecycle(initialValue = emptyList())
    var page by rememberSaveable { mutableIntStateOf(0) }
    var host by rememberSaveable { mutableStateOf("") }
    var target by rememberSaveable { mutableStateOf("") }
    var expanded by rememberSaveable { mutableStateOf("") }
    var remove by remember { mutableStateOf("") }
    val intent = Intent(a, SyncService::class.java)
    fun start() {
        runCatching { a.startForegroundService(intent) }
            .onFailure { app.note("Sync service unavailable") }
    }
    fun settings(action: String) {
        runCatching { a.startActivity(Intent(action)) }
            .onFailure { app.note("Open Android settings manually") }
    }
    fun granted(permission: String) =
        a.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    val perms =
        rememberLauncherForActivityResult(RequestPermission()) {
            app.refresh()
            if (state.active) start()
        }
    val scan =
        rememberLauncherForActivityResult(ScanContract()) { r ->
            r.contents?.let { app.pair(it, host) }
        }
    val picker =
        rememberLauncherForActivityResult(OpenMultipleDocuments()) { uris ->
            app.files.offer(target, uris)
        }
    LaunchedEffect(a.shared) { if (a.shared.isNotEmpty()) page = 1 }
    val dark = isSystemInDarkTheme()
    val colors =
        if (dark)
            darkColorScheme(
                primary = Color(0xff74dfc3),
                background = Color(0xff101817),
                surface = Color(0xff1b2523),
            )
        else
            lightColorScheme(
                primary = Color(0xff006b5d),
                background = Color(0xfff1f5f4),
                surface = Color.White,
            )
    MaterialTheme(colorScheme = colors) {
        Scaffold(
            bottomBar = {
                NavigationBar(containerColor = colors.surface) {
                    listOf("Devices", "Files", "Sync", "Settings").forEachIndexed { i, s ->
                        NavigationBarItem(
                            page == i,
                            { page = i },
                            icon = {
                                NavIcon(
                                    i,
                                    if (page == i) colors.primary else colors.onSurfaceVariant,
                                )
                            },
                            label = { Text(s) },
                            colors =
                                NavigationBarItemDefaults.colors(
                                    indicatorColor = colors.primary.copy(alpha = .12f),
                                    selectedTextColor = colors.primary,
                                ),
                        )
                    }
                }
            }
        ) { padding ->
            key(page) {
                Column(
                    Modifier.padding(padding)
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Unify",
                            fontSize = 32.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            if (!state.active) "Paused" else "${state.online.size} online",
                            color = colors.primary,
                        )
                    }
                    if (state.message.isNotEmpty()) Hint(state.message)
                    if (!state.active)
                        Panel {
                            if (state.peers.isEmpty()) Continuity()
                            Heading(
                                if (state.peers.isEmpty()) "Connect your devices" else "Resume sync"
                            )
                            Hint(
                                "Use your local network to share files and clipboard text. A visible service keeps your connections open."
                            )
                            Button(onClick = { start() }) { Text("Start sync") }
                        }
                    when (page) {
                        0 -> {
                            if (state.active && state.peers.isNotEmpty()) {
                                Panel {
                                    Heading("Phone to computer")
                                    val automatic = isKeyboard(a)
                                    Hint(
                                        when {
                                            !app.flag("clipboard") -> "Text sync is off."
                                            state.peers.none { it.clipboard } ->
                                                "Allow clipboard access in Device permissions."
                                            automatic ->
                                                "Unify Keyboard is selected. Copies can sync in the background."
                                            else ->
                                                "Copy text, then open Unify within a minute to sync it. Your current keyboard keeps background copies private."
                                        }
                                    )
                                    TextButton(onClick = { page = 2 }) {
                                        Text(
                                            if (automatic) "Clipboard settings"
                                            else "Set up background sync"
                                        )
                                    }
                                }
                            }
                            if (state.active)
                                Panel {
                                    Heading("Pair a computer")
                                    Hint(
                                        "In Unify on your computer, choose Add device. Scan its code and approve this phone."
                                    )
                                    Button(
                                        onClick = {
                                            scan.launch(
                                                ScanOptions()
                                                    .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                                    .setPrompt("Scan the Unify code")
                                                    .setBeepEnabled(false)
                                                    .setOrientationLocked(false)
                                            )
                                        },
                                        enabled = app.initialized,
                                    ) {
                                        Text("Scan QR code")
                                    }
                                    Hint("${state.nearby.size} nearby  ·  Same network required")
                                    state.nearby.forEach { (id, ip) ->
                                        TextButton(onClick = { host = ip }) {
                                            Text(id.take(7) + "   " + ip)
                                        }
                                    }
                                    OutlinedTextField(
                                        host,
                                        { host = it.trim() },
                                        label = { Text("Optional local IP override") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            state.peers.forEach { p ->
                                Panel {
                                    Heading(p.name)
                                    Hint(
                                        p.os +
                                            "  ·  " +
                                            if (p.id in state.online) state.status[p.id] ?: "Online"
                                            else "Last seen " + Date(p.seen)
                                    )
                                    TextButton(
                                        onClick = { expanded = if (expanded == p.id) "" else p.id }
                                    ) {
                                        Text("Device permissions")
                                    }
                                    if (expanded == p.id) {
                                        Option("Clipboard", p.clipboard) {
                                            app.save(p.copy(clipboard = !p.clipboard))
                                        }
                                        Option("Files", p.files) {
                                            app.save(p.copy(files = !p.files))
                                        }
                                        if (p.files)
                                            Option("Auto-accept files", p.auto) {
                                                app.save(p.copy(auto = !p.auto))
                                            }
                                        Option("Notifications and replies", p.alerts) {
                                            app.save(p.copy(alerts = !p.alerts))
                                        }
                                        Option("Call state", p.calls) {
                                            app.save(p.copy(calls = !p.calls))
                                        }
                                        Option("Ring this phone", p.ring) {
                                            app.save(p.copy(ring = !p.ring))
                                        }
                                        Hint("Identity  " + p.id)
                                        TextButton(onClick = { remove = p.id }) {
                                            Text("Remove device", color = colors.error)
                                        }
                                    }
                                }
                            }
                            if (remove.isNotEmpty())
                                AlertDialog(
                                    onDismissRequest = { remove = "" },
                                    title = { Text("Remove device?") },
                                    text = {
                                        Text(
                                            "Remove this phone on the computer too before pairing again."
                                        )
                                    },
                                    confirmButton = {
                                        TextButton(
                                            onClick = {
                                                app.remove(remove)
                                                remove = ""
                                            }
                                        ) {
                                            Text("Remove")
                                        }
                                    },
                                    dismissButton = {
                                        TextButton(onClick = { remove = "" }) { Text("Cancel") }
                                    },
                                )
                        }
                        1 -> {
                            Panel {
                                Heading("Send files")
                                Hint(
                                    if (a.shared.isEmpty())
                                        "Choose a connected computer. Downloads go to Download/Unify."
                                    else "Share ${a.shared.size} files with a connected computer."
                                )
                                state.peers
                                    .filter { it.id in state.online && it.files }
                                    .forEach { p ->
                                        Button(
                                            onClick = {
                                                if (a.shared.isEmpty()) {
                                                    target = p.id
                                                    picker.launch(arrayOf("*/*"))
                                                } else {
                                                    app.files.offer(p.id, a.shared)
                                                    a.shared = emptyList()
                                                }
                                            }
                                        ) {
                                            Text(p.name)
                                        }
                                    }
                                if (a.shared.isNotEmpty())
                                    TextButton(onClick = { a.shared = emptyList() }) {
                                        Text("Clear selection")
                                    }
                            }
                            jobs.values.forEach { j ->
                                Panel {
                                    Heading(j.name)
                                    Hint(j.state + " · " + j.size + " bytes")
                                    if (j.state == "Review")
                                        Button(onClick = { app.files.accept(j.id) }) {
                                            Text("Accept")
                                        }
                                    if (j.state == "Transferring") {
                                        LinearProgressIndicator(
                                            progress = { j.done.toFloat() / maxOf(j.size, 1L) }
                                        )
                                        val speed = j.done * 1000 / maxOf(1L, now() - j.start)
                                        Hint(
                                            "${speed/1024} KB/s · ${(j.size-j.done)/maxOf(1L,speed)} s remaining"
                                        )
                                    }
                                    TextButton(onClick = { app.files.cancel(j.id) }) {
                                        Text(if (j.state == "Review") "Decline" else "Cancel")
                                    }
                                }
                            }
                            Heading("Transfer history")
                            if (history.isNotEmpty())
                                TextButton(
                                    onClick = { app.scope.launch { app.db.clearHistory() } }
                                ) {
                                    Text("Clear history")
                                }
                            if (history.isEmpty()) Hint("No transfers yet")
                            history.forEach { r ->
                                Panel {
                                    Text(r.name)
                                    Hint(r.status + " · " + Date(r.at))
                                }
                            }
                        }
                        2 -> {
                            Panel {
                                Heading("Universal clipboard")
                                Option("Sync text", app.flag("clipboard")) {
                                    app.toggle("clipboard")
                                }
                                Option("Filter likely secrets", app.flag("filter")) {
                                    app.toggle("filter")
                                }
                                Hint(
                                    if (isKeyboard(a))
                                        "Unify Keyboard is selected. Automatic background sending is available while sync is running."
                                    else
                                        "Keep your usual keyboard and return to Unify within a minute of copying. Tap the running notification to open it. For background sending, select Unify Keyboard below."
                                )
                                Heading("Enhanced clipboard")
                                Hint(
                                    "Optional basic Latin keyboard. It replaces your usual keyboard while selected. It does not record keystrokes. Use Switch to change back. Shizuku is unsupported."
                                )
                                TextButton(
                                    onClick = { settings(Settings.ACTION_INPUT_METHOD_SETTINGS) }
                                ) {
                                    Text("1   Enable Unify Keyboard")
                                }
                                TextButton(
                                    onClick = {
                                        a.getSystemService(InputMethodManager::class.java)
                                            .showInputMethodPicker()
                                    }
                                ) {
                                    Text("2   Choose keyboard")
                                }
                            }
                            Panel {
                                Heading("Notifications")
                                Option("Forward notifications", app.flag("alerts")) {
                                    app.toggle("alerts")
                                }
                                if (app.flag("alerts")) {
                                    Hint(
                                        if (Mirror.current == null) "Notification access required"
                                        else
                                            "Access granted. Enable alerts for a paired device and select apps below."
                                    )
                                    TextButton(
                                        onClick = {
                                            settings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                        }
                                    ) {
                                        Text("Notification access")
                                    }
                                    Option("Include previews", app.flag("preview")) {
                                        app.toggle("preview")
                                    }
                                    Option("Include private notifications", app.flag("private")) {
                                        app.toggle("private")
                                    }
                                    Option("Send during Do Not Disturb", app.flag("dndOverride")) {
                                        app.toggle("dndOverride")
                                    }
                                    val apps = remember {
                                        a.packageManager
                                            .queryIntentActivities(
                                                Intent(Intent.ACTION_MAIN)
                                                    .addCategory(Intent.CATEGORY_LAUNCHER),
                                                0,
                                            )
                                            .distinctBy { it.activityInfo.packageName }
                                            .filter { it.activityInfo.packageName != a.packageName }
                                            .sortedBy { it.loadLabel(a.packageManager).toString() }
                                    }
                                    apps.forEach { info ->
                                        val key = "app." + info.activityInfo.packageName
                                        Option(
                                            info.loadLabel(a.packageManager).toString(),
                                            app.flag(key),
                                        ) {
                                            app.toggle(key)
                                        }
                                    }
                                }
                            }
                            Panel {
                                Heading("Phone calls")
                                Option("Share call state", app.flag("calls")) {
                                    app.toggle("calls")
                                    if (state.active) start()
                                }
                                if (app.flag("calls") && !granted(READ_PHONE_STATE))
                                    Button(onClick = { perms.launch(READ_PHONE_STATE) }) {
                                        Text("Allow phone state")
                                    }
                                Hint(
                                    "Ringing, active and ended only. Enable call state per device. Call audio, controls and SMS are unavailable."
                                )
                            }
                        }
                        else -> {
                            Panel {
                                Heading("Background sync")
                                Option("Keep service running", state.active) {
                                    if (state.active) a.stopService(intent) else start()
                                }
                                if (
                                    android.os.Build.VERSION.SDK_INT >= 33 &&
                                        !granted(POST_NOTIFICATIONS)
                                )
                                    TextButton(onClick = { perms.launch(POST_NOTIFICATIONS) }) {
                                        Text("Allow service notifications")
                                    }
                                Hint(
                                    "If sync stops when locked, check battery optimization. Start sync again after a reboot."
                                )
                                TextButton(
                                    onClick = {
                                        settings(
                                            Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS
                                        )
                                    }
                                ) {
                                    Text("Battery settings")
                                }
                            }
                            Panel {
                                Heading("Security & diagnostics")
                                Hint(
                                    "Only accept codes shown on your own computers. Remove a device under Devices to end its access."
                                )
                                Hint("Android ${android.os.Build.VERSION.RELEASE} · Protocol 1")
                                if (app.initialized) Hint("Identity  " + app.identity.id)
                                Hint(
                                    "Discovered ${state.nearby.size}  ·  Trusted ${state.peers.size}  ·  Online ${state.online.size}"
                                )
                                Hint(
                                    "No cloud account. Clipboard text stays in memory for up to a minute while awaiting delivery."
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
