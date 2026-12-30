package com.unify.services

import android.app.*
import android.content.Intent
import android.os.IBinder
import com.unify.MainActivity
import com.unify.core.Unify
import com.unify.telephony.Calls

class SyncService : Service() {
    private val app
        get() = application as Unify

    private val calls by lazy { Calls(app) }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (i?.action == "stop") {
            app.prefs.edit().putBoolean("running", false).apply()
            stopSelf()
            return START_NOT_STICKY
        }
        val m = getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(
            NotificationChannel("sync", "Device connection", NotificationManager.IMPORTANCE_LOW)
        )
        val open =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE,
            )
        val end =
            PendingIntent.getService(
                this,
                1,
                Intent(this, SyncService::class.java).setAction("stop"),
                PendingIntent.FLAG_IMMUTABLE,
            )
        val n =
            Notification.Builder(this, "sync")
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("Unify is running")
                .setContentText("Local device sync is enabled")
                .setOngoing(true)
                .setContentIntent(open)
                .addAction(
                    Notification.Action.Builder(
                            null as android.graphics.drawable.Icon?,
                            "Stop",
                            end,
                        )
                        .build()
                )
                .build()
        startForeground(7, n)
        app.prefs.edit().putBoolean("running", true).apply()
        app.start()
        calls.listen(true)
        return START_STICKY
    }

    override fun onDestroy() {
        calls.listen(false)
        app.stop()
        super.onDestroy()
    }
}

class BootReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: android.content.Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext as Unify
        if (app.flag("boot") && app.flag("running")) {
            runCatching { context.startForegroundService(Intent(context, SyncService::class.java)) }
                .onFailure { app.note("Android blocked restart. Tap Start sync.") }
        }
    }
}
