package com.unify.clipboard

import android.content.*
import android.os.PersistableBundle
import android.provider.Settings

enum class Access {
    Focused,
    Keyboard,
    ShizukuUnavailable,
    ReceiveOnly,
}

fun access(focused: Boolean, defaultKeyboard: Boolean): Access =
    when {
        defaultKeyboard -> Access.Keyboard
        focused -> Access.Focused
        else -> Access.ReceiveOnly
    }

fun isKeyboard(context: Context) =
    ComponentName(context, UnifyKeyboard::class.java) ==
        Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.let { ComponentName.unflattenFromString(it) }

private const val REMOTE = "com.unify.clipboard.RECEIVED"

fun receivedClip(text: String) = ClipData.newPlainText("Unify", text).markReceived()

fun ClipData.markReceived() = apply {
    description.extras = PersistableBundle().apply { putBoolean(REMOTE, true) }
}

fun ClipDescription.canForward(): Boolean =
    extras?.getBoolean("android.content.extra.IS_SENSITIVE") != true &&
        extras?.getBoolean(REMOTE) != true &&
        (hasMimeType("text/plain") || hasMimeType("text/html") || hasMimeType("image/*"))

fun ClipData.plainText(): String? = if (itemCount == 1) getItemAt(0).text?.toString() else null

// Bound recovery by the OS copy time, never by when Unify was reopened.
class CopyWindow {
    private var since = Long.MAX_VALUE
    private var lastObserved = 0L
    private val allowedSince = mutableMapOf<String, Long>()

    fun start(time: Long) {
        since = time
        lastObserved = 0
    }

    fun permission(id: String, enabled: Boolean, time: Long) {
        if (enabled) allowedSince.putIfAbsent(id, time) else allowedSince.remove(id)
    }

    fun eligible(id: String, copied: Long): Boolean =
        allowedSince[id]?.let { copied > it && copied > since } == true

    fun fresh(copied: Long, now: Long): Boolean =
        copied > since && copied > lastObserved && copied in (now - 59999)..now

    fun observed(copied: Long) {
        lastObserved = maxOf(lastObserved, copied)
    }
}
