package com.unify

import android.content.*
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import com.unify.core.Unify
import com.unify.ui.Home

class MainActivity : ComponentActivity() {
    private val app
        get() = application as Unify

    var shared by mutableStateOf<List<Uri>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) receive(intent)
        setContent { Home(this, app) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    private fun receive(i: Intent) {
        if (i.action !in listOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE)) return
        val clip = i.clipData ?: return
        shared =
            (0 until minOf(clip.itemCount, 24))
                .mapNotNull { clip.getItemAt(it).uri }
                .filter { it.scheme == "content" }
        if (shared.isEmpty()) app.note("Choose a file to share")
    }

    override fun onWindowFocusChanged(focus: Boolean) {
        super.onWindowFocusChanged(focus)
        app.focused = focus
        if (focus) app.refresh()
    }
}
