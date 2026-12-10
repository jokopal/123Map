package app.map123

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import java.util.ArrayDeque

/**
 * Finds the team's other phones on the same Wi-Fi or hotspot with DNS-SD (R3), no internet needed. Each phone
 * announces "_m123team._tcp" with its id and the team hash; matching ones are dialled through [TeamHub.connect].
 * Some hotspots block multicast: then members connect by address (the team dialog shows it).
 */
class TeamNsd(context: Context, private val hub: TeamHub, private val selfId: String) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private var registration: NsdManager.RegistrationListener? = null
    private var discovery: NsdManager.DiscoveryListener? = null
    private val queue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    fun start(port: Int) {
        stop()
        val nsd = nsd ?: return
        val info = NsdServiceInfo().apply {
            serviceName = "123Map-${selfId.take(8)}"
            serviceType = SERVICE_TYPE
            this.port = port
            setAttribute("i", selfId)
            setAttribute("t", hub.teamTag)
        }
        val reg = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) { Log.w(TAG, "register failed $code") }
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) = Unit
        }
        val disc = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, code: Int) { Log.w(TAG, "discovery failed $code") }
            override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
            override fun onServiceLost(info: NsdServiceInfo) = Unit
            override fun onServiceFound(info: NsdServiceInfo) {
                if (info.serviceName.endsWith(selfId.take(8))) return
                synchronized(queue) { queue.add(info) }
                resolveNext()
            }
        }
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, reg); registration = reg }
        runCatching { nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, disc); discovery = disc }
    }

    /** The old resolve API takes one service at a time. */
    @Suppress("DEPRECATION")
    private fun resolveNext() {
        val nsd = nsd ?: return
        val next = synchronized(queue) {
            if (resolving) return
            queue.poll()?.also { resolving = true }
        } ?: return
        runCatching {
            nsd.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, code: Int) = done()
                override fun onServiceResolved(info: NsdServiceInfo) {
                    val attrs = info.attributes
                    val team = attrs["t"]?.toString(Charsets.UTF_8)
                    val id = attrs["i"]?.toString(Charsets.UTF_8)
                    val host = info.host?.hostAddress
                    if (team == hub.teamTag && id != null && id != selfId && host != null) hub.connect(host, info.port, id)
                    done()
                }
            })
        }.onFailure { done() }
    }

    private fun done() {
        synchronized(queue) { resolving = false }
        resolveNext()
    }

    fun stop() {
        val nsd = nsd ?: return
        registration?.let { runCatching { nsd.unregisterService(it) } }
        discovery?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        registration = null
        discovery = null
        synchronized(queue) { queue.clear(); resolving = false }
    }

    private companion object {
        const val SERVICE_TYPE = "_m123team._tcp."
        const val TAG = "TeamNsd"
    }
}
