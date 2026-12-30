package com.unify.telephony

import android.content.pm.PackageManager
import android.telephony.*
import com.unify.core.Unify
import com.unify.protocol.*

@Suppress("DEPRECATION")
class Calls(val app: Unify) : PhoneStateListener() {
    private var previous = 0
    private val tm = app.getSystemService(TelephonyManager::class.java)

    fun listen(on: Boolean) {
        val permission =
            app.checkSelfPermission(android.Manifest.permission.READ_PHONE_STATE) ==
                PackageManager.PERMISSION_GRANTED
        runCatching {
            tm?.listen(
                this,
                if (on && permission && app.flag("calls")) LISTEN_CALL_STATE else LISTEN_NONE,
            )
        }
    }

    override fun onCallStateChanged(state: Int, number: String?) {
        if (previous == state) return
        previous = state
        app.actions.callState = state
        if (!app.flag("calls")) return
        val kind =
            when (state) {
                1 -> "call.incoming"
                2 -> "call.active"
                else -> "call.ended"
            }
        app.links.values.filter { it.peer.calls }.forEach { it.send(kind) }
    }
}
