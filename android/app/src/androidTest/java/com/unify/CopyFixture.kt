package com.unify

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager

/** Installed only in the instrumentation APK on a disposable test device. */
class CopyFixture : Activity() {
    private var copied = false

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || copied) return
        copied = true
        getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("test", "Android বাংলা 🟢"))
        window.decorView.postDelayed({ finish() }, 4200)
    }
}
