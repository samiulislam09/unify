package com.unify.clipboard

import android.app.*
import android.content.*
import android.os.*
import android.service.quicksettings.TileService
import android.widget.Toast
import com.unify.core.Unify

class SendTile : TileService() {
    @Suppress("DEPRECATION")
    override fun onClick() {
        super.onClick()
        val action = Runnable {
            val i =
                Intent(this, SendCopy::class.java)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                    )
            if (Build.VERSION.SDK_INT >= 34)
                startActivityAndCollapse(
                    PendingIntent.getActivity(
                        this,
                        6,
                        i,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    )
                )
            else startActivityAndCollapse(i)
        }
        if (isLocked) unlockAndRun(action) else action.run()
    }
}

class SendCopy : Activity() {
    private var handled = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        title = "Unify · Send Clipboard"
    }

    override fun onWindowFocusChanged(focus: Boolean) {
        super.onWindowFocusChanged(focus)
        if (!focus || handled) return
        handled = true
        window.decorView.postDelayed(
            {
                if (hasWindowFocus()) {
                    val app = application as Unify
                    val message =
                        when {
                            !app.ui.value.active || !app.flag("clipboard") ->
                                "Start clipboard sync in Unify first"
                            app.ui.value.peers.none {
                                it.clipboard && it.id in app.ui.value.online
                            } -> "Connect a computer with clipboard access"
                            else -> app.sendFromTile()
                        }
                    Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                }
                finish()
            },
            180,
        )
    }
}
