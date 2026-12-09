package com.camperhub.app.server

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.util.Log
import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.SocketException
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.jmdns.JmDNS
import javax.jmdns.ServiceInfo

internal enum class LinkKind { WIFI, HOTSPOT }
internal data class LocalLink(val network: Network?, val interfaceName: String, val address: Inet4Address, val kind: LinkKind)

internal fun selectLocalLink(wifi: List<LocalLink>, interfaces: List<LocalLink>): LocalLink? {
    val wifiNames = wifi.map { it.interfaceName }.toSet()
    val hotspots = interfaces.filter {
        it.kind == LinkKind.HOTSPOT && it.interfaceName !in wifiNames
    }
    return if (hotspots.size == 1) hotspots.single() else if (hotspots.isEmpty()) wifi.firstOrNull() else null
}

internal fun localLink(connectivity: ConnectivityManager): LocalLink? {
    val wifi = connectivity.allNetworks.asSequence()
        .filter { connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
        .flatMap { network ->
            val properties = connectivity.getLinkProperties(network)
            val interfaceName = properties?.interfaceName
            (properties?.linkAddresses?.asSequence() ?: emptySequence())
                .map { it.address }
                .filterIsInstance<Inet4Address>()
                .filter { interfaceName != null && !it.isLoopbackAddress && !it.isLinkLocalAddress }
                .map { LocalLink(network, requireNotNull(interfaceName), it, LinkKind.WIFI) }
        }.toList()
    val interfaces = try {
        Collections.list(NetworkInterface.getNetworkInterfaces()).asSequence()
            .filter { it.isUp && !it.isLoopback && HOTSPOT_INTERFACE.matches(it.name) }
            .flatMap { networkInterface ->
                Collections.list(networkInterface.inetAddresses).asSequence()
                    .filterIsInstance<Inet4Address>()
                    .filter { it.isSiteLocalAddress && !it.isLinkLocalAddress }
                    .map { LocalLink(null, networkInterface.name, it, LinkKind.HOTSPOT) }
            }.toList()
    } catch (error: SocketException) {
        Log.e("LocalDiscovery", "Could not inspect local network interfaces", error)
        emptyList()
    }
    val selected = selectLocalLink(wifi, interfaces)
    if (selected == null && interfaces.size > 1) {
        Log.w("LocalDiscovery", "Multiple possible hotspot interfaces; no address selected")
    }
    return selected
}

// Android 12 does not expose tethered interface names to ordinary apps; match Pixel/AOSP Wi-Fi interfaces.
private val HOTSPOT_INTERFACE = Regex("(?:wlan\\d+|softap\\d+|ap_br_(?:wlan|softap)\\d+)")

internal class LocalDiscovery(context: Context, private val port: Int) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
    private val executor = Executors.newSingleThreadScheduledExecutor()
    private var responder: JmDNS? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    @Volatile private var published: Published? = null
    @Volatile private var failedResponder: JmDNS? = null
    @Volatile var status: String = "mDNS starting"
        private set

    private data class Published(val link: LocalLink, val responder: JmDNS)

    fun start() {
        executor.scheduleWithFixedDelay({ refresh() }, 0, 5, TimeUnit.SECONDS)
    }

    fun hostnameFor(link: LocalLink?): String? {
        val current = published ?: return null
        return if (current.link == link && current.responder !== failedResponder)
            current.responder.hostName.trimEnd('.') else null
    }

    private fun refresh() {
        val link = localLink(connectivity)
        if (link == published?.link && published?.responder !== failedResponder) {
            return
        }
        closeResponder()
        if (link == null) {
            status = "mDNS waiting for Wi-Fi or hotspot"
            return
        }
        status = "mDNS starting"
        try {
            multicastLock = wifi.createMulticastLock("CamperHub-mDNS").apply {
                setReferenceCounted(false)
                acquire()
            }
            val dns = JmDNS.create(link.address, "camperhub")
            responder = dns
            dns.setDelegate { failed, _ ->
                Log.e(TAG, "mDNS could not recover from an I/O error; will retry")
                failedResponder = failed
                status = "mDNS unavailable; retrying"
            }
            dns.registerService(ServiceInfo.create("_http._tcp.local.", "CamperHub", port, "path=/"))
            if (failedResponder === dns) throw IOException("mDNS responder failed during registration")
            published = Published(link, dns)
            status = "mDNS advertising"
        } catch (error: IOException) {
            Log.e(TAG, "Could not start mDNS; will retry", error)
            closeResponder()
            status = "mDNS unavailable; retrying"
        } catch (error: SecurityException) {
            Log.e(TAG, "Could not start mDNS; permission denied", error)
            closeResponder()
            status = "mDNS unavailable; permission denied"
        }
    }

    private fun closeResponder() {
        published = null
        failedResponder = null
        try {
            responder?.close()
        } catch (error: IOException) {
            Log.e(TAG, "Could not close mDNS responder", error)
        } finally {
            responder = null
            multicastLock?.let { if (it.isHeld) it.release() }
            multicastLock = null
        }
    }

    fun stop() {
        executor.execute { closeResponder() }
        executor.shutdown()
    }

    companion object {
        private const val TAG = "LocalDiscovery"
    }
}
