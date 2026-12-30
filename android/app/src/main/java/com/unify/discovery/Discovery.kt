package com.unify.discovery

import android.content.Context
import android.net.nsd.*
import com.unify.security.localAddress

@Suppress("DEPRECATION")
class Discovery(ctx: Context, val onError: () -> Unit, val onFound: (String, String, Int) -> Unit) :
    NsdManager.DiscoveryListener {
    private val m = ctx.getSystemService(NsdManager::class.java)
    private val queue = java.util.concurrent.ConcurrentLinkedQueue<NsdServiceInfo>()
    private val busy = java.util.concurrent.atomic.AtomicBoolean()

    fun start() {
        runCatching { m.discoverServices("_unify._tcp.", NsdManager.PROTOCOL_DNS_SD, this) }
            .onFailure { onError() }
    }

    fun stop() {
        queue.clear()
        runCatching { m.stopServiceDiscovery(this) }
    }

    override fun onDiscoveryStarted(t: String) {}

    override fun onDiscoveryStopped(t: String) {}

    override fun onStartDiscoveryFailed(t: String, c: Int) {
        onError()
        stop()
    }

    override fun onStopDiscoveryFailed(t: String, c: Int) {}

    override fun onServiceLost(s: NsdServiceInfo) {}

    override fun onServiceFound(s: NsdServiceInfo) {
        if (queue.size < 32) {
            queue.add(s)
            next()
        }
    }

    private fun next() {
        if (!busy.compareAndSet(false, true)) return
        val item =
            queue.poll()
                ?: run {
                    busy.set(false)
                    return
                }
        fun done() {
            busy.set(false)
            next()
        }
        runCatching {
                m.resolveService(
                    item,
                    object : NsdManager.ResolveListener {
                        override fun onResolveFailed(s: NsdServiceInfo, c: Int) = done()

                        override fun onServiceResolved(s: NsdServiceInfo) {
                            runCatching {
                                val id = s.attributes["id"]?.decodeToString() ?: return@runCatching
                                val host = s.host?.hostAddress ?: return@runCatching
                                localAddress(host)
                                if (id.length == 44 && s.port in 1..65534) onFound(id, host, s.port)
                            }
                            done()
                        }
                    },
                )
            }
            .onFailure { done() }
    }
}
