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
    private val tunTcpPackets = AtomicLong(0)
    private val tunTcp443Packets = AtomicLong(0)
    private val tunTcp853Packets = AtomicLong(0)
    private val tunUdp853Packets = AtomicLong(0)
    private val dnsStageCounters = java.util.concurrent.ConcurrentHashMap<String, AtomicLong>()
    private val selfTestHostStages = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.ConcurrentHashMap<String, AtomicLong>>()
    fun recordSelfTestDnsStage(host: String, stage: String) {
        if (!host.startsWith("clicknoor-selftest-", ignoreCase = true)) return
        val stages = selfTestHostStages.computeIfAbsent(host.lowercase()) { java.util.concurrent.ConcurrentHashMap() }
        stages.computeIfAbsent(stage) { AtomicLong(0) }.incrementAndGet()
    }
    fun selfTestDnsEvidence(host: String): Map<String, Long> =
        selfTestHostStages[host.lowercase()]?.mapValues { it.value.get() } ?: emptyMap()
    fun recordDnsStage(stage: String) { dnsStageCounters.computeIfAbsent(stage) { AtomicLong(0) }.incrementAndGet() }
    fun currentDnsStageCount(stage: String): Long = dnsStageCounters[stage]?.get() ?: 0L

    fun currentDnsPacketsReceived(): Long = dnsPacketsReceived.get()
    fun currentBlockedDomainMatches(): Long = blockedDnsMatches.get()
    fun currentForwardedDnsQueries(): Long = forwardedDnsQueries.get()
    fun currentDnsForwardFailures(): Long = dnsForwardFailures.get()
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
                        if (length >= ihl + 8) {
                            val port = packetU16(packet, ihl + 2)
                            if (port == 53) {
                                tunUdp53Packets.incrementAndGet()
                                val expected = byteArrayOf(10, 111, 0, 1)
                                if (!(packet[16] == expected[0] && packet[17] == expected[1] && packet[18] == expected[2] && packet[19] == expected[3])) tunDnsOtherDestinationPackets.incrementAndGet()
                            }
                            if (port == 853) tunUdp853Packets.incrementAndGet()
                        }
                    }
                    6 -> {
                        tunTcpPackets.incrementAndGet()
                        if (length >= ihl + 4) {
                            val port = packetU16(packet, ihl + 2)
                            if (port == 443) tunTcp443Packets.incrementAndGet()
                            if (port == 853) tunTcp853Packets.incrementAndGet()
                        }
                        tunOtherProtocolPackets.incrementAndGet()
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
                        if (length >= offset + 8) {
                            val port = packetU16(packet, offset + 2)
                            if (port == 53) { tunUdp53Packets.incrementAndGet(); tunIpv6Udp53Packets.incrementAndGet() }
                            if (port == 853) tunUdp853Packets.incrementAndGet()
                        }
                    }
                    6 -> {
                        tunIpv6TcpPackets.incrementAndGet(); tunTcpPackets.incrementAndGet(); tunOtherProtocolPackets.incrementAndGet()
                        if (length >= offset + 4) {
                            val port = packetU16(packet, offset + 2)
                            if (port == 443) tunTcp443Packets.incrementAndGet()
                            if (port == 853) tunTcp853Packets.incrementAndGet()
                        }
                    }
                    58 -> { tunIpv6IcmpPackets.incrementAndGet(); tunOtherProtocolPackets.incrementAndGet() }
                    else -> { tunIpv6OtherPackets.incrementAndGet(); tunOtherProtocolPackets.incrementAndGet() }
                }
            }
            else -> tunMalformedPackets.incrementAndGet()
        }
    }

    private val tunPacketSamples = AtomicLong(0)

    /** Captures a small, bounded sample of packet headers to identify why frames enter TUN. */
    fun recordTunPacketSample(context: Context, packet: ByteArray, length: Int) {
        if (tunPacketSamples.incrementAndGet() > 24 || length < 1) return
        val version = (packet[0].toInt() ushr 4) and 0x0f
        val detail = try {
            when (version) {
                4 -> {
                    if (length < 20) "v=4; malformed=short_header; len=$length"
                    else {
                        val ihl = (packet[0].toInt() and 15) * 4
                        val protocol = packet[9].toInt() and 255
                        val src = (12..15).joinToString(".") { (packet[it].toInt() and 255).toString() }
                        val dst = (16..19).joinToString(".") { (packet[it].toInt() and 255).toString() }
                        val ports = if (protocol == 17 && length >= ihl + 8)
                            "; srcPort=${packetU16(packet, ihl)}; dstPort=${packetU16(packet, ihl + 2)}" else ""
                        "v=4; proto=$protocol; src=$src; dst=$dst; len=$length$ports"
                    }
                }
                6 -> {
                    if (length < 40) "v=6; malformed=short_header; len=$length"
                    else {
                        var next = packet[6].toInt() and 255
                        var offset = 40
                        val chain = ArrayList<Int>()
                        var n = 0
                        while (n < 8 && next in setOf(0, 43, 44, 51, 60, 135, 139, 140)) {
                            if (offset + 2 > length) break
                            val current = next
                            val size = when (current) {
                                44 -> 8
                                51 -> ((packet[offset + 1].toInt() and 255) + 2) * 4
                                else -> ((packet[offset + 1].toInt() and 255) + 1) * 8
                            }
                            if (offset + size > length) break
                            chain.add(current)
                            next = packet[offset].toInt() and 255
                            offset += size
                            n++
                        }
                        fun addr(start: Int) = (start until start + 16).joinToString("") {
                            "%02x".format(packet[it].toInt() and 255)
                        }
                        val icmp = if (next == 58 && offset + 2 <= length)
                            "; icmpType=${packet[offset].toInt() and 255}; icmpCode=${packet[offset + 1].toInt() and 255}" else ""
                        val ports = if (next == 17 && offset + 8 <= length)
                            "; srcPort=${packetU16(packet, offset)}; dstPort=${packetU16(packet, offset + 2)}" else ""
                        "v=6; next=$next; ext=$chain; src=${addr(8)}; dst=${addr(24)}; payloadLen=${packetU16(packet,4)}; len=$length$icmp$ports"
                    }
                }
                else -> "v=$version; len=$length"
            }
        } catch (e: Exception) { "header_parse_error=${e.javaClass.simpleName}; len=$length" }
        ClickNoorDiagnostics.log(context, "network", "tun_packet_sample", detail)
    }

    private fun packetU16(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 255) shl 8) or (data[offset + 1].toInt() and 255)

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
                "; tunTcpPackets=" + tunTcpPackets.get() +
                "; tunTcp443Packets=" + tunTcp443Packets.get() +
                "; tunTcp853Packets=" + tunTcp853Packets.get() +
                "; tunUdp853Packets=" + tunUdp853Packets.get() +
                "; tunTcpPackets=" + tunTcpPackets.get() +
                "; tunTcp443Packets=" + tunTcp443Packets.get() +
                "; tunTcp853Packets=" + tunTcp853Packets.get() +
                "; tunUdp853Packets=" + tunUdp853Packets.get() +
                "; dnsStageCounters=" + dnsStageCounters.entries.sortedBy { it.key }.joinToString(",") { it.key + ":" + it.value.get() } +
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