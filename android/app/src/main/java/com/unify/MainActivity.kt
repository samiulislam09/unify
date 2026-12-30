package com.unify

import android.content.*
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import com.unify.core.Unify
import com.unify.ui.Home

class ShareSelection : ViewModel() {
    val text = mutableStateOf("")
    val files = mutableStateOf<List<Uri>>(emptyList())
}

class MainActivity : ComponentActivity() {
    private val app
        get() = application as Unify

    private val selection by viewModels<ShareSelection>()
    var sharedText: String
        get() = selection.text.value
        set(value) {
            selection.text.value = value
        }

    var shared: List<Uri>
        get() = selection.files.value
        set(value) {
            selection.files.value = value
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) receive(intent)
        setContent { Home(this, app) }
    }

    override fun onResume() {
        super.onResume()
        app.releases.check()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    @Suppress("DEPRECATION")
    private fun receive(i: Intent) {
        if (i.action !in listOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE)) return
        shared = emptyList()
        sharedText = ""
        runCatching {
                shared = sharedUris(i)
                if (shared.isEmpty() && i.type?.startsWith("text/") == true) {
                    val text =
                        (i.getCharSequenceExtra(Intent.EXTRA_TEXT)
                                ?: i.clipData?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.text)
                            ?.toString()
                            .orEmpty()
                    if (com.unify.protocol.allowed(text, app.flag("filter"))) sharedText = text
                }
                if (shared.isEmpty() && sharedText.isEmpty())
                    app.note("Choose files or non-sensitive text to share")
            }
            .onFailure { app.note("Choose up to 24 accessible files") }
    }

    override fun onWindowFocusChanged(focus: Boolean) {
        super.onWindowFocusChanged(focus)
        app.windowFocusChanged(focus, recover = shared.isEmpty() && sharedText.isEmpty())
    }
}

@Suppress("DEPRECATION")
fun sharedUris(i: Intent): List<Uri> {
    val uris = linkedSetOf<Uri>()
    if (i.action == Intent.ACTION_SEND_MULTIPLE) {
        i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { uris.addAll(it) }
    } else if (i.action == Intent.ACTION_SEND) {
        i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let { uris.add(it) }
    } else return emptyList()
    i.clipData?.let { data ->
        require(data.itemCount <= 24)
        for (index in 0 until data.itemCount) data.getItemAt(index).uri?.let { uris.add(it) }
    }
    require(
        uris.size <= 24 &&
            uris.all { it.scheme == "content" && it.authority?.startsWith("com.unify") == false }
    )
    return uris.toList()
}
