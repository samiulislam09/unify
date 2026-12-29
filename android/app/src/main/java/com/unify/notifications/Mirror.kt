package com.unify.notifications

import android.app.*
import android.content.Intent
import android.service.notification.*
import com.unify.core.Unify
import com.unify.protocol.*
import org.json.JSONObject

class Mirror : NotificationListenerService() {
    companion object {
        var current: Mirror? = null
    }

    private val app
        get() = application as Unify

    private val hashes = linkedMapOf<String, String>()
    private val manager by lazy { getSystemService(NotificationManager::class.java) }

    override fun onListenerConnected() {
        current = this
        app.refresh()
    }

    override fun onListenerDisconnected() {
        current = null
        hashes.clear()
        app.refresh()
    }

    private fun enabled(pkg: String) =
        pkg != packageName &&
            app.flag("alerts") &&
            app.flag("app." + pkg) &&
            app.ui.value.active &&
            (!app.flag("dndOverride") &&
                manager.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL ||
                app.flag("dndOverride"))

    private fun actionFor(n: Notification) =
        n.actions?.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }

    override fun onNotificationPosted(s: StatusBarNotification) {
        val n = s.notification
        if (
            !enabled(s.packageName) ||
                s.isOngoing ||
                n.visibility == Notification.VISIBILITY_SECRET ||
                n.category in listOf("call", "alarm", "transport", "sys", "service") ||
                n.flags and Notification.FLAG_GROUP_SUMMARY != 0
        )
            return
        if (n.visibility != Notification.VISIBILITY_PUBLIC && !app.flag("private")) return
        val title = n.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = n.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (!allowed(title + " " + text)) return
        val label =
            runCatching {
                    packageManager
                        .getApplicationLabel(packageManager.getApplicationInfo(s.packageName, 0))
                        .toString()
                }
                .getOrDefault(s.packageName)
        val body =
            if (app.flag("preview"))
                listOf(title, text).filter { it.isNotBlank() }.joinToString(" · ").take(360)
            else "New notification"
        val key = hash(s.key)
        val old = hashes.put(key, hash(body))
        if (old == hash(body)) return
        if (hashes.size > 128) hashes.remove(hashes.keys.first())
        val payload =
            obj(
                "key" to key,
                "app" to label,
                "body" to body,
                "reply" to (actionFor(n) != null),
                "at" to s.postTime,
            )
        app.links.values
            .filter { it.peer.alerts }
            .forEach {
                it.send(
                    if (old == null) "notification.created" else "notification.updated",
                    payload,
                )
            }
    }

    override fun onNotificationRemoved(s: StatusBarNotification) {
        val key = hash(s.key)
        if (hashes.remove(key) != null && app.flag("alerts"))
            app.links.values
                .filter { it.peer.alerts }
                .forEach { it.send("notification.dismissed", obj("key" to key)) }
    }

    fun action(kind: String, data: JSONObject) {
        val id = data.optString("key")
        if (id !in hashes) return
        val s = activeNotifications?.find { hash(it.key) == id } ?: return
        if (
            !enabled(s.packageName) ||
                s.notification.visibility == Notification.VISIBILITY_SECRET ||
                (s.notification.visibility != Notification.VISIBILITY_PUBLIC &&
                    !app.flag("private"))
        )
            return
        if (kind == "notification.dismissed") {
            cancelNotification(s.key)
            return
        }
        val text = data.optString("text")
        if (text.isBlank() || text.length > 1024) return
        val a = actionFor(s.notification) ?: return
        if (android.os.Build.VERSION.SDK_INT >= 31 && a.isAuthenticationRequired) return
        val input = a.remoteInputs.first { it.allowFreeFormInput }
        val intent = Intent()
        RemoteInput.addResultsToIntent(
            arrayOf(input),
            intent,
            android.os.Bundle().apply { putCharSequence(input.resultKey, text) },
        )
        runCatching { a.actionIntent.send(this, 0, intent) }
    }
}
