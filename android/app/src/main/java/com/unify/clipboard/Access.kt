package com.unify.clipboard

import android.content.*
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

fun read(manager: ClipboardManager): String? {
    val clip = manager.primaryClip ?: return null
    if (
        clip.description.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true ||
            clip.itemCount != 1 ||
            !clip.description.hasMimeType("text/plain")
    )
        return null
    return clip.getItemAt(0).text?.toString()
}
