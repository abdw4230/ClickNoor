package com.clicknoor.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread
import java.util.concurrent.atomic.AtomicLong

/** Privacy-preserving aggregate connectivity probes; no browsing URLs or app contents are stored. */
object ClickNoorNetworkDiagnostics {
    @Volatile private var monitor: Thread? = null
    @Volatile private var active = false
    private val blockedDnsMatches = AtomicLong(0)
    private val forwardedDnsQueries = AtomicLong(0)
    private val dnsPacketsReceived = AtomicLong(0)
    private val dnsForwardFailures = AtomicLong(0)
    private val tunPacketsRead = AtomicLong(0)
    private val tunPacketErrors = AtomicLong(0)
    private val tunIpv4Packets = AtomicLong(0)
    private val tunIpv6Packets = AtomicLong(0)
    private val tunUdpPackets = AtomicLong(0)
    private val tunUdp53Packets = AtomicLong(0)
    private val tunOtherProtocolPackets = AtomicLong(0)
    private val tunMalformedPackets = AtomicLong(0)
    private val tunDnsOtherDestinationPackets = AtomicLong(0)
    private val tunIpv6TcpPackets = AtomicLong(0)
    private val tunIpv6IcmpPackets = AtomicLong(0)
    private val tunIpv6OtherPackets = AtomicLong(0)
    private val tunIpv6ExtensionHeaderPackets = AtomicLong(0)
    private val tunIpv6Udp53Packets = AtomicLong(0)

    fun currentDnsPacketsReceived(): Long = dnsPacketsReceived.get()
    fun currentBlockedDomainMatches(): Long = blockedDnsMatches.get()
    fun currentForwardedDnsQueries(): Long = forwardedDnsQueries.get()
    fun recordTunPacketRead() { tunPacketsRead.incrementAndGet() }
    fun recordTunPacketError() { tunPacketErrors.incrementAndGet() }

    /** Classifies TUN frames before the DNS parser, so unsupported packet types are visible. */
    fun recordTunPacketShape(packet: ByteArray, length: Int) {
        if (length < 1) { tunMalformedPackets.incrementAndGet(); return }
        when ((packet[0].toInt() ushr 4) and 0x0f) {
            4 -> {
                tunIpv4Packets.incrementAndGet()
                if (length < 20) { tunMalformedPackets.incrementAndGet(); return }
                val ihl = (packet[0].toInt() and 0x0f) * 4
                if (ihl < 20 || length < ihl) { tunMalformedPackets.incrementAndGet(); return }
                when (packet[9].toInt() and 0xff) {
                    17 -> {
                        tunUdpPackets.incrementAndGet()
                        if (length >= ihl + 8 && (((packet[ihl + 2].toInt() and 0xff) shl 8) or (packet[ihl + 3].toInt() and 0xff)) == 53) {
                            tunUdp53Packets.incrementAndGet()
                            val expected = byteArrayOf(10, 111, 0, 1)
                            if (!(packet[16] == expected[0] && packet[17] == expected[1] && packet[18] == expected[2] && packet[19] == expected[3])) {
                                tunDnsOtherDestinationPackets.incrementAndGet()
                            }
                        }
                    }
                    else -> tunOtherProtocolPackets.incrementAndGet()
                }
            }
            6 -> {
                tunIpv6Packets.incrementAndGet()
                if (length < 40) {
                    tunMalformedPackets.incrementAndGet()
                    return
                }
                var nextHeader = packet[6].toInt() and 0xff
                var offset = 40
                var extensionCount = 0
                // Walk standard IPv6 extension headers to identify the actual transport protocol.
                while (extensionCount < 8) {
                    val extensionLength = when (nextHeader) {
                        0, 43, 60, 135, 139, 140 -> {
                            if (length < offset + 2) { tunMalformedPackets.incrementAndGet(); return }
                            ((packet[offset + 1].toInt() and 0xff) + 1) * 8
                        }
                        44 -> 8 // Fragment
                        51 -> {
                            if (length < offset + 2) { tunMalformedPackets.incrementAndGet(); return }
                            ((packet[offset + 1].toInt() and 0xff) + 2) * 4
                        }
                        else -> 0
                    }
                    if (extensionLength == 0) break
                    if (length < offset + extensionLength) { tunMalformedPackets.incrementAndGet(); return }
                    nextHeader = packet[offset].toInt() and 0xff
                    offset += extensionLength
                    extensionCount++
                    tunIpv6ExtensionHeaderPackets.incrementAndGet()
                }
                when (nextHeader) {
                    17 -> {
                        tunUdpPackets.incrementAndGet()
                        if (length >= offset + 8 &&
                            (((packet[offset + 2].toInt() and 0xff) shl 8) or (packet[offset + 3].toInt() and 0xff)) == 53
                        ) {
                            tunUdp53Packets.incrementAndGet()
                            tunIpv6Udp53Packets.incrementAndGet()
                        }
                    }
                    6 -> { tunIpv6TcpPackets.incrementAndGet(); tunOtherProtocolPackets.incrementAndGet() }
                    58 -> { tunIpv6IcmpPackets.incrementAndGet(); tunOtherProtocolPackets.incrementAndGet() }
                    else -> { tunIpv6OtherPackets.incrementAndGet(); tunOtherProtocolPackets.incrementAndGet() }
                }
            }
            else -> tunMalformedPackets.incrementAndGet()
        }
    }

    fun recordDnsPacketReceived() { dnsPacketsReceived.incrementAndGet() }
    fun recordDnsDecision(blocked: Boolean) { if (blocked) blockedDnsMatches.incrementAndGet() else forwardedDnsQueries.incrementAndGet() }
    fun recordDnsForwardFailure() { dnsForwardFailures.incrementAndGet() }

    /** Runs the full probe on the caller thread so before/after phases can be strictly ordered. */
    fun snapshotBlocking(context: Context, phase: String) {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val network = cm?.activeNetwork
            val caps = if (network != null) cm?.getNetworkCapabilities(network) else null
            val linkProperties = if (network != null) cm?.getLinkProperties(network) else null
            val dnsServers = linkProperties?.dnsServers?.joinToString(",") { it.hostAddress ?: "unknown" } ?: "unavailable"
            val routes = linkProperties?.routes?.joinToString(",") { it.destination.toString() + " via " + (it.gateway?.hostAddress ?: "direct") } ?: "unavailable"
            val privateDnsActive = linkProperties?.isPrivateDnsActive ?: false
            val privateDnsServer = linkProperties?.privateDnsServerName ?: "none"
            val transport = when {
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "wifi"
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "cellular"
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "ethernet"
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true -> "vpn"
                else -> "other_or_unavailable"
            }
            val internetCapability = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            val validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            val start = System.currentTimeMillis()
            val reachable = probe("https://www.cloudflare.com/cdn-cgi/trace", 5000)
            val latencyMs = if (reachable) System.currentTimeMillis() - start else -1L
            val download = transfer("https://speed.cloudflare.com/__down?bytes=262144", null)
            val upload = transfer("https://speed.cloudflare.com/__up", ByteArray(65536))
            val downMbps = if (download.first >= 0 && download.second > 0) download.first * 8.0 / download.second / 1000.0 else -1.0
            val upMbps = if (upload.first >= 0 && upload.second > 0) upload.first * 8.0 / upload.second / 1000.0 else -1.0
            val detail = "phase=" + phase + "; transport=" + transport + "; internetCapability=" + internetCapability +
                "; validated=" + validated + "; probe=" + reachable +
                "; activeDnsServers=" + dnsServers +
                "; privateDnsActive=" + privateDnsActive +
                "; privateDnsServerName=" + privateDnsServer +
                "; activeRoutes=" + routes +
                "; latencyMs=" + latencyMs +
                "; downloadMbps=" + String.format(java.util.Locale.US, "%.3f", downMbps) +
                "; uploadMbps=" + String.format(java.util.Locale.US, "%.3f", upMbps)
            ClickNoorDiagnostics.log(context, "network", "connectivity_measurement", detail)
            ClickNoorDiagnostics.log(context, "ad_filter", "dns_filter_activity",
                "phase=" + phase +
                "; dnsPacketsReceived=" + dnsPacketsReceived.get() +
                "; blockedDomainMatches=" + blockedDnsMatches.get() +
                "; forwardedDnsQueries=" + forwardedDnsQueries.get() +
                "; dnsForwardFailures=" + dnsForwardFailures.get() +
                "; tunPacketsRead=" + tunPacketsRead.get() +
                "; tunPacketErrors=" + tunPacketErrors.get() +
                "; tunIpv4Packets=" + tunIpv4Packets.get() +
                "; tunIpv6Packets=" + tunIpv6Packets.get() +
                "; tunUdpPackets=" + tunUdpPackets.get() +
                "; tunUdp53Packets=" + tunUdp53Packets.get() +
                "; tunOtherProtocolPackets=" + tunOtherProtocolPackets.get() +
                "; tunMalformedPackets=" + tunMalformedPackets.get() +
                "; tunDnsOtherDestinationPackets=" + tunDnsOtherDestinationPackets.get() +
                "; tunIpv6TcpPackets=" + tunIpv6TcpPackets.get() +
                "; tunIpv6IcmpPackets=" + tunIpv6IcmpPackets.get() +
                "; tunIpv6OtherPackets=" + tunIpv6OtherPackets.get() +
                "; tunIpv6ExtensionHeaderPackets=" + tunIpv6ExtensionHeaderPackets.get() +
                "; tunIpv6Udp53Packets=" + tunIpv6Udp53Packets.get() +
                "; appAttribution=unavailable_for_dns_only_vpn")
    }

    fun snapshot(context: Context, phase: String) {
        thread(name = "ClickNoorNetProbe-" + phase, isDaemon = true) {
            snapshotBlocking(context, phase)
        }
    }

    private fun probe(address: String, timeout: Int): Boolean {
        val c = try { URL(address).openConnection() as HttpURLConnection } catch (_: Exception) { return false }
        return try { c.connectTimeout = timeout; c.readTimeout = timeout; c.requestMethod = "GET"; c.responseCode in 200..399 }
        catch (_: Exception) { false } finally { c.disconnect() }
    }

    private fun transfer(address: String, body: ByteArray?): Pair<Long, Long> {
        val c = try { URL(address).openConnection() as HttpURLConnection } catch (_: Exception) { return -1L to -1L }
        val start = System.currentTimeMillis()
        return try {
            c.connectTimeout = 7000; c.readTimeout = 7000
            if (body == null) {
                c.requestMethod = "GET"; val buffer = ByteArray(8192); var total = 0L
                c.inputStream.use { input -> while (true) { val n = input.read(buffer); if (n < 0) break; total += n } }
                if (c.responseCode in 200..399) total to (System.currentTimeMillis() - start).coerceAtLeast(1) else -1L to -1L
            } else {
                c.requestMethod = "POST"; c.doOutput = true; c.setRequestProperty("Content-Type", "application/octet-stream")
                c.outputStream.use { it.write(body) }; val code = c.responseCode
                if (code in 200..399) body.size.toLong() to (System.currentTimeMillis() - start).coerceAtLeast(1) else -1L to -1L
            }
        } catch (_: Exception) { -1L to -1L } finally { c.disconnect() }
    }

    fun startMonitoring(context: Context) {
        if (active) return
        active = true
        monitor = thread(name = "ClickNoorNetworkMonitor", isDaemon = true) {
            // Let Android install the VPN routes and allow real applications to issue DNS
            // requests before taking the first in-tunnel sample. An immediate sample can
            // falsely report zero DNS packets simply because no app has queried yet.
            try { Thread.sleep(5000) } catch (_: InterruptedException) { return@thread }
            if (active) snapshotBlocking(context, "after_tunnel_start_settled")
            while (active) {
                try { Thread.sleep(30000) } catch (_: InterruptedException) { break }
                if (active) snapshotBlocking(context, "during_tunnel")
            }
        }
    }

    fun stopMonitoring(context: Context, reason: String) {
        val wasActive = active; active = false; monitor?.interrupt(); monitor = null
        if (wasActive) snapshot(context, "after_tunnel_stop")
        ClickNoorDiagnostics.log(context, "network", "monitor_stopped", "reason=" + reason + "; wasActive=" + wasActive)
    }
}