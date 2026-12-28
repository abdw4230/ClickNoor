package com.clicknoor.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import java.io.FileInputStream
import java.io.FileOutputStream
import android.net.ConnectivityManager
import android.net.DnsResolver
import android.net.Network
import android.net.NetworkCapabilities
import android.os.CancellationSignal
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import java.nio.ByteBuffer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * DNS-only filtering VPN. It routes only ClickNoor's synthetic DNS resolver
 * address into the TUN; ordinary app traffic remains on the current network.
 * It intentionally does not pretend to be an upstream VPN or hide the public IP.
 */
class ClickNoorDnsVpnService : VpnService() {
    companion object {
        const val ACTION_START = "com.clicknoor.app.action.DNS_VPN_START"
        const val ACTION_STOP = "com.clicknoor.app.action.DNS_VPN_STOP"
        const val CHANNEL_ID = "clicknoor_dns_filter"
        const val NOTIFICATION_ID = 62021
        private const val DNS_IP = "10.111.0.1"
        // Use several independent public resolvers so a single blocked or
        // unreachable DNS endpoint cannot make ordinary apps/sites appear offline.
        private val UPSTREAM_DNS = listOf("1.1.1.1", "8.8.8.8", "1.0.0.1", "8.8.4.4", "9.9.9.9")
        private val DNS_OVER_TLS_NAMES = mapOf(
            "1.1.1.1" to "cloudflare-dns.com", "1.0.0.1" to "cloudflare-dns.com",
            "8.8.8.8" to "dns.google", "8.8.4.4" to "dns.google",
            "9.9.9.9" to "dns.quad9.net"
        )
        // Keep the list scoped to advertising/tracking hostnames. Do not block
        // broad platform/service domains (for example unity3d.com or applovin.com),
        // because apps may use those domains for login, content, updates or APIs.
        private val BLOCKED = setOf(
            "doubleclick.net", "googleadservices.com", "googlesyndication.com",
            "adservice.google.com", "adnxs.com", "adsystem.com", "adform.net",
            "taboola.com", "outbrain.com", "app-measurement.com",
            "pagead2.googlesyndication.com", "securepubads.g.doubleclick.net",
            "ads.pubmatic.com", "adserver.com", "ads.yahoo.com",
            "a.applovin.com", "d.applovin.com", "ads.ironsrc.com", "ads.ironsource.com"
        )
    }

    private val running = AtomicBoolean(false)
    @Volatile private var tun: ParcelFileDescriptor? = null
    @Volatile private var worker: Thread? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                ClickNoorDiagnostics.log(this, "dns_filter", "stop_command_received", "startId=$startId")
                stopTunnel("action_stop", logWhenInactive = true)
                // Do not let an older STOP command terminate a newer START request.
                // stopSelf() is unconditional and can kill a tunnel restarted while
                // the STOP command was being processed; stopSelfResult is startId-safe.
                stopSelfResult(startId)
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                ClickNoorDiagnostics.log(this, "dns_filter", "start_command_received", "startId=$startId")
                startTunnel()
            }
        }
        return START_STICKY
    }

    private fun startTunnel() {
        ClickNoorDiagnostics.log(this, "dns_filter", "tunnel_start_requested")
        ClickNoorNetworkMonitor.start(this, "before_protection")
        if (running.get()) {
            getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).edit().putBoolean("clickNoorDnsVpnRunning", true).apply()
            return
        }
        getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).edit().putBoolean("clickNoorDnsVpnRunning", false).apply()
        startForeground(NOTIFICATION_ID, notification())
        // Another VPN app can revoke ClickNoor's preparation. Detect this before establish().
        if (VpnService.prepare(this) != null) {
            val reason = "reason=consent_required; ClickNoor needs Android VPN permission again"
            ClickNoorDiagnostics.log(this, "dns_filter", "tunnel_start_failed", reason)
            getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).edit()
                .putBoolean("clickNoorDnsVpnRunning", false).putBoolean("clickNoorDnsVpnEnabled", false)
                .putBoolean("vpnSwitchAdProtectionActive", false)
                .putString("clickNoorDnsVpnLastError", "VPN consent required; reopen ClickNoor DNS protection and approve Android VPN prompt")
                .commit()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        ClickNoorDiagnostics.log(this, "dns_filter", "vpn_consent_verified")
        val builder = Builder()
            .setSession("ClickNoor DNS protection")
            .setMtu(1500)
            .addAddress(DNS_IP, 32)
            .addDnsServer(DNS_IP)
            // This is a DNS-only IPv4 tunnel. Explicitly leave IPv6 app traffic
            // on Android's normal network so IPv6-only services cannot be black-holed.
            .allowFamily(OsConstants.AF_INET6)
            .addRoute(DNS_IP, 32)
        if (Build.VERSION.SDK_INT >= 29) builder.setMetered(false)
        var establishError = ""
        val fd = try { builder.establish() } catch (e: Exception) {
            establishError = e.javaClass.simpleName + ": " + (e.message ?: "")
            android.util.Log.e("ClickNoorDnsVpn", "VPN tunnel establish failed", e)
            ClickNoorDiagnostics.log(this, "dns_filter", "tunnel_start_failed", e.javaClass.simpleName + ": " + (e.message ?: ""))
            null
        }
        if (fd == null) {
            val failure = establishError.ifBlank {
                "reason=establish_returned_null; VPN permission may have been revoked during handoff"
            }
            ClickNoorDiagnostics.log(this, "dns_filter", "tunnel_start_failed", failure)
            getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).edit()
                .putBoolean("clickNoorDnsVpnRunning", false).putBoolean("clickNoorDnsVpnEnabled", false)
                .putBoolean("vpnSwitchAdProtectionActive", false)
                .putString("clickNoorDnsVpnLastError", failure).commit()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        tun = fd
        running.set(true)
        getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).edit()
            .putBoolean("clickNoorDnsVpnRunning", true).remove("clickNoorDnsVpnLastError").commit()
        ClickNoorDiagnostics.log(this, "dns_filter", "tunnel_started", "DNS-only IPv4 route active; IPv6 app traffic remains on the normal network; concurrent upstream fallback enabled")
        ClickNoorNetworkMonitor.start(this, "after_protection")
        worker = thread(name = "ClickNoorDnsTunnel", isDaemon = true) { packetLoop(fd) }
    }

    private fun packetLoop(fd: ParcelFileDescriptor) {
        val input = FileInputStream(fd.fileDescriptor)
        val output = FileOutputStream(fd.fileDescriptor)
        // A single slow upstream lookup must never stall every app's DNS requests.
        // Keep a small bounded pool: parallel lookups stay responsive without
        // allowing an unbounded queue to consume memory during network outages.
        val dnsWorkers = ThreadPoolExecutor(
            4, 4, 0L, TimeUnit.MILLISECONDS,
            ArrayBlockingQueue<Runnable>(256),
            { task -> Thread(task, "ClickNoorDnsQuery").apply { isDaemon = true } },
            ThreadPoolExecutor.CallerRunsPolicy()
        )
        val packet = ByteArray(32767)
        try {
            while (running.get()) {
                try {
                    val count = input.read(packet)
                    if (count <= 0) continue
                    val request = packet.copyOf(count)
                    dnsWorkers.execute {
                        try {
                            val reply = handleDnsPacket(request, request.size) ?: return@execute
                            if (running.get()) {
                                synchronized(output) { output.write(reply); output.flush() }
                            }
                        } catch (e: Exception) {
                            ClickNoorDiagnostics.log(this, "dns_filter", "dns_packet_processing_failed",
                                e.javaClass.simpleName + ": " + (e.message ?: ""))
                        }
                    }
                } catch (_: Exception) {
                    if (running.get()) continue else break
                }
            }
        } finally {
            dnsWorkers.shutdownNow()
        }
    }

    private fun handleDnsPacket(raw: ByteArray, length: Int): ByteArray? {
        if (length < 28 || (raw[0].toInt() ushr 4 and 0x0f) != 4) return null
        val ipHeader = (raw[0].toInt() and 0x0f) * 4
        if (ipHeader < 20 || length < ipHeader + 8 || raw[9].toInt() != 17) return null
        val udpLength = u16(raw, ipHeader + 4)
        if (udpLength < 8 || ipHeader + udpLength > length || u16(raw, ipHeader + 2) != length) return null
        val srcPort = u16(raw, ipHeader)
        val dstPort = u16(raw, ipHeader + 2)
        if (dstPort != 53) return null
        val dnsOffset = ipHeader + 8
        val dnsLength = udpLength - 8
        if (dnsLength < 17) return null
        val dnsQuery = raw.copyOfRange(dnsOffset, dnsOffset + dnsLength)
        ClickNoorDiagnostics.metric(this, "dns_queries_seen")
        val startedAt = android.os.SystemClock.elapsedRealtime()
        val host = readQuestionName(raw, dnsOffset, dnsLength)
        if (host == null) {
            ClickNoorDiagnostics.metric(this, "dns_parse_bypass")
            // Fail open for DNS wire formats we do not parse: forward the original
            // query unchanged so EDNS, compressed questions and future record types
            // do not break ordinary browsing. Filtering is applied only when the
            // queried hostname was parsed safely.
            ClickNoorDiagnostics.log(this, "dns_filter", "dns_query_parse_bypass", "Unparsed DNS question forwarded without filtering")
            val passthrough = forwardDns(dnsQuery)
            val safeAnswer = passthrough?.takeIf { validDnsResponse(dnsQuery, it) }
                ?: dnsErrorResponse(dnsQuery, 2).also { ClickNoorDiagnostics.metric(this, "dns_upstream_errors") }
            if (validDnsResponse(dnsQuery, safeAnswer)) ClickNoorDiagnostics.metric(this, "dns_forwarded")
            ClickNoorDiagnostics.metric(this, "dns_resolution_count")
            ClickNoorDiagnostics.metric(this, "dns_resolution_total_ms",
                android.os.SystemClock.elapsedRealtime() - startedAt)
            return buildIpv4UdpReply(raw, ipHeader, srcPort, safeAnswer)
        }
        val dnsResponse = if (isBlocked(host)) {
            ClickNoorDiagnostics.metric(this, "dns_blocked")
            ClickNoorDiagnostics.log(this, "dns_filter", "ad_domain_blocked", host)
            blockedResponse(dnsQuery)
        } else {
            val upstream = forwardDns(dnsQuery)
            if (upstream == null) {
                ClickNoorDiagnostics.metric(this, "dns_upstream_errors")
                ClickNoorDiagnostics.log(this, "dns_filter", "dns_upstream_failed_servfail", host)
                dnsErrorResponse(dnsQuery, 2)
            } else {
                ClickNoorDiagnostics.metric(this, "dns_forwarded")
                upstream
            }
        }
        val elapsed = android.os.SystemClock.elapsedRealtime() - startedAt
        ClickNoorDiagnostics.metric(this, "dns_resolution_count")
        ClickNoorDiagnostics.metric(this, "dns_resolution_total_ms", elapsed)
        if (elapsed >= 1500L) ClickNoorDiagnostics.log(this, "dns_filter", "dns_slow_response",
            "host=$host; elapsedMs=$elapsed")
        return buildIpv4UdpReply(raw, ipHeader, srcPort, dnsResponse)
    }

    private fun isBlocked(host: String): Boolean {
        val normalized = host.trimEnd('.').lowercase()
        return BLOCKED.any { normalized == it || normalized.endsWith(".$it") }
    }

    private fun readQuestionName(data: ByteArray, offset: Int, size: Int): String? {
        var p = offset + 12
        val end = offset + size
        val labels = ArrayList<String>()
        while (p < end) {
            val n = data[p++].toInt() and 0xff
            if (n == 0) return labels.joinToString(".")
            if (n and 0xc0 != 0 || n > 63 || p + n > end) return null
            labels.add(String(data, p, n, Charsets.US_ASCII))
            p += n
        }
        return null
    }

    // Return a standards-compliant DNS error instead of silently dropping a
    // request. Silent drops make browsers report DNS_PROBE_FINISHED_BAD_CONFIG
    // and hide the actual upstream failure from diagnostics.
    private fun dnsErrorResponse(query: ByteArray, rcode: Int): ByteArray {
        val response = query.copyOf()
        if (response.size < 12) return ByteArray(12)
        val flags = u16(response, 2)
        put16(response, 2, (flags or 0x8000 or 0x0080) and 0xfff0 or (rcode and 0x0f))
        put16(response, 6, 0)
        put16(response, 8, 0)
        put16(response, 10, 0)
        return response
    }

    private fun blockedResponse(query: ByteArray): ByteArray {
        val response = query.copyOf()
        val flags = u16(response, 2)
        put16(response, 2, (flags or 0x8000 or 0x0080) and 0xfff0 or 0x0003)
        put16(response, 6, 0); put16(response, 8, 0); put16(response, 10, 0)
        return response
    }

    /**
     * Select physical networks beneath this VPN. A resolver address read from
     * LinkProperties is not enough by itself: a raw socket can still follow the
     * wrong default route while a VPN is active. DnsResolver.query(network,...)
     * sends the raw DNS message through the selected Android Network instead.
     */
    private fun physicalNetworks(): List<Network> {
        return try {
            val manager = getSystemService(ConnectivityManager::class.java)
            // Prefer a validated physical network and avoid probing every
            // concurrently-connected network: a dead secondary network can add
            // several seconds to each DNS lookup and make browsers time out.
            manager.allNetworks.mapNotNull { network ->
                val caps = manager.getNetworkCapabilities(network) ?: return@mapNotNull null
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return@mapNotNull null
                Triple(network, caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
            }.sortedWith(compareByDescending<Triple<Network, Boolean, Boolean>> { it.second }
                .thenByDescending { it.third })
                .take(1)
                .map { it.first }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun upstreamDnsServers(): List<String> = UPSTREAM_DNS

    /**
     * Android's network-bound resolver honors the selected network's DNS and
     * Private DNS configuration. This is the primary path on Android 10+.
     */
    private fun queryDnsOnNetwork(network: Network, query: ByteArray): ByteArray? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val result = CompletableFuture<ByteArray>()
        val cancellation = CancellationSignal()
        val executor = Executors.newSingleThreadExecutor()
        return try {
            DnsResolver.getInstance().rawQuery(
                network, query, 0, executor, cancellation,
                object : DnsResolver.Callback<ByteArray> {
                    override fun onAnswer(answer: ByteArray, rcode: Int) {
                        // NXDOMAIN and other valid DNS response codes are still DNS
                        // answers; preserve them for the requesting app instead of
                        // treating them as transport failures and retrying elsewhere.
                        result.complete(answer)
                    }
                    override fun onError(error: DnsResolver.DnsException) {
                        result.completeExceptionally(error)
                    }
                }
            )
            // Keep the primary resolver attempt bounded so a stale physical
            // network cannot hold the TUN reader past the browser's DNS deadline.
            result.get(1400, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            cancellation.cancel()
            null
        } finally {
            executor.shutdownNow()
        }
    }

    private fun validDnsResponse(query: ByteArray, response: ByteArray): Boolean {
        if (response.size < 12 || query.size < 2) return false
        if (response[0] != query[0] || response[1] != query[1]) return false
        return (response[2].toInt() and 0x80) != 0
    }

    private fun forwardDns(query: ByteArray): ByteArray? {
        // First use Android's resolver bound to the actual mobile/Wi-Fi network.
        // This avoids sending DNS packets into a carrier-filtered or VPN-routed path.
        for (network in physicalNetworks()) {
            val answer = queryDnsOnNetwork(network, query)
            if (answer != null && validDnsResponse(query, answer)) {
                // Do not hand a truncated UDP answer back to Android: it may retry
                // over TCP to the synthetic DNS address, and this tunnel is UDP-only.
                // Continue through the upstream TCP/DoH paths to obtain a full answer.
                val truncated = answer.size >= 4 && (answer[2].toInt() and 0x02) != 0
                if (!truncated) {
                    ClickNoorDiagnostics.metric(this, "dns_upstream_android_network")
                    return answer
                }
                ClickNoorDiagnostics.log(this, "dns_filter", "dns_network_answer_truncated", "Retrying upstream over TCP/HTTPS")
            }
        }
        // Try HTTPS before classic DNS. Some carriers and Wi-Fi networks block
        // UDP/53, TCP/53 and DoT; waiting through every port-53 timeout first
        // makes ordinary browsing appear offline even though HTTPS is available.
        queryDnsOverHttps("1.1.1.1", "cloudflare-dns.com", query)?.let {
            if (validDnsResponse(query, it)) {
                ClickNoorDiagnostics.metric(this, "dns_upstream_doh_cloudflare")
                ClickNoorDiagnostics.log(this, "dns_filter", "upstream_doh_recovered", "Cloudflare DoH over protected HTTPS")
                return it
            }
        }
        queryDnsOverHttps("8.8.8.8", "dns.google", query)?.let {
            if (validDnsResponse(query, it)) {
                ClickNoorDiagnostics.metric(this, "dns_upstream_doh_google")
                ClickNoorDiagnostics.log(this, "dns_filter", "upstream_doh_recovered", "Google DoH over protected HTTPS")
                return it
            }
        }
        // Compatibility fallback for older Android versions or unavailable network resolver.
        for (server in upstreamDnsServers()) {
            val udpResponse = queryDnsUdp(server, query)
            if (udpResponse != null && validDnsResponse(query, udpResponse)) {
                // A truncated UDP answer must be retried over TCP per DNS standards.
                if ((udpResponse[2].toInt() and 0x02) == 0) {
                    ClickNoorDiagnostics.metric(this, "dns_upstream_udp")
                    return udpResponse
                }
                queryDnsTcp(server, query)?.let {
                if (validDnsResponse(query, it)) {
                    ClickNoorDiagnostics.metric(this, "dns_upstream_tcp")
                    return it
                }
            }
            }
            // Some mobile networks filter UDP/53. Try TCP/53 before moving on.
            queryDnsTcp(server, query)?.let {
                if (validDnsResponse(query, it)) {
                    ClickNoorDiagnostics.metric(this, "dns_upstream_tcp")
                    return it
                }
            }
            // If plaintext DNS is unavailable, use authenticated DNS-over-TLS
            // for the public resolvers that have a known TLS identity.
            val tlsName = DNS_OVER_TLS_NAMES[server]
            if (tlsName != null) {
                queryDnsOverTls(server, tlsName, query)?.let {
                    if (validDnsResponse(query, it)) {
                        ClickNoorDiagnostics.metric(this, "dns_upstream_dot")
                        return it
                    }
                }
            }
        }
        // HTTPS was attempted before the slower legacy DNS transports above.
        ClickNoorDiagnostics.log(this, "dns_filter", "upstream_dns_unavailable",
            "Network resolver, UDP, TCP, DNS-over-TLS and DNS-over-HTTPS fallbacks failed")
        return null
    }

    private fun queryDnsUdp(server: String, query: ByteArray): ByteArray? {
        var socket: DatagramSocket? = null
        return try {
            socket = DatagramSocket()
            if (!protect(socket)) return null
            socket.soTimeout = 1100
            val target = InetAddress.getByName(server)
            socket.send(DatagramPacket(query, query.size, target, 53))
            val buffer = ByteArray(4096)
            val response = DatagramPacket(buffer, buffer.size)
            socket.receive(response)
            buffer.copyOf(response.length)
        } catch (_: Exception) {
            null
        } finally {
            try { socket?.close() } catch (_: Exception) {}
        }
    }

    private fun queryDnsTcp(server: String, query: ByteArray): ByteArray? {
        var socket: Socket? = null
        return try {
            socket = Socket()
            if (!protect(socket)) return null
            socket.connect(InetSocketAddress(server, 53), 1600)
            socket.soTimeout = 1600
            val output = DataOutputStream(socket.getOutputStream())
            output.writeShort(query.size)
            output.write(query)
            output.flush()
            val input = DataInputStream(socket.getInputStream())
            val responseLength = input.readUnsignedShort()
            if (responseLength < 12 || responseLength > 4096) return null
            ByteArray(responseLength).also { input.readFully(it) }
        } catch (_: Exception) {
            null
        } finally {
            try { socket?.close() } catch (_: Exception) {}
        }
    }

    private fun queryDnsOverTls(server: String, tlsName: String, query: ByteArray): ByteArray? {
        var rawSocket: Socket? = null
        var tlsSocket: SSLSocket? = null
        return try {
            rawSocket = Socket()
            if (!protect(rawSocket)) return null
            rawSocket.connect(InetSocketAddress(server, 853), 2200)
            rawSocket.soTimeout = 2200
            // Wrap with the DNS provider hostname so SNI and certificate hostname
            // verification use the same identity (not the resolver's numeric IP).
            tlsSocket = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                .createSocket(rawSocket, tlsName, 853, true) as SSLSocket
            tlsSocket.soTimeout = 2200
            val parameters = tlsSocket.sslParameters
            parameters.endpointIdentificationAlgorithm = "HTTPS"
            parameters.serverNames = listOf(SNIHostName(tlsName))
            tlsSocket.sslParameters = parameters
            tlsSocket.startHandshake()
            val output = DataOutputStream(tlsSocket.getOutputStream())
            output.writeShort(query.size)
            output.write(query)
            output.flush()
            val input = DataInputStream(tlsSocket.getInputStream())
            val responseLength = input.readUnsignedShort()
            if (responseLength < 12 || responseLength > 4096) return null
            ByteArray(responseLength).also { input.readFully(it) }
        } catch (_: Exception) {
            null
        } finally {
            try { tlsSocket?.close() } catch (_: Exception) {}
            try { rawSocket?.close() } catch (_: Exception) {}
        }
    }

    /**
     * DNS-over-HTTPS fallback on TCP/443 for networks that block classic DNS
     * and DoT. A protected raw socket bypasses this VPN's DNS-only TUN route.
     */
    private fun queryDnsOverHttps(server: String, tlsName: String, query: ByteArray): ByteArray? {
        var rawSocket: Socket? = null
        var tlsSocket: SSLSocket? = null
        return try {
            rawSocket = Socket()
            if (!protect(rawSocket)) return null
            rawSocket.connect(InetSocketAddress(server, 443), 2500)
            rawSocket.soTimeout = 3500
            tlsSocket = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                .createSocket(rawSocket, tlsName, 443, true) as SSLSocket
            tlsSocket.soTimeout = 3500
            val parameters = tlsSocket.sslParameters
            parameters.endpointIdentificationAlgorithm = "HTTPS"
            parameters.serverNames = listOf(SNIHostName(tlsName))
            tlsSocket.sslParameters = parameters
            tlsSocket.startHandshake()

            val requestHeaders = (
                "POST /dns-query HTTP/1.1\r\n" +
                "Host: $tlsName\r\n" +
                "Content-Type: application/dns-message\r\n" +
                "Accept: application/dns-message\r\n" +
                "Content-Length: ${query.size}\r\n" +
                "Connection: close\r\n\r\n"
            ).toByteArray(Charsets.US_ASCII)
            val output = tlsSocket.getOutputStream()
            output.write(requestHeaders)
            output.write(query)
            output.flush()

            val response = tlsSocket.getInputStream().readBytes()
            val headerEnd = response.indices.firstOrNull { i ->
                i + 3 < response.size && response[i] == 13.toByte() &&
                    response[i+1] == 10.toByte() && response[i+2] == 13.toByte() &&
                    response[i+3] == 10.toByte()
            } ?: return null
            val headers = String(response, 0, headerEnd, Charsets.ISO_8859_1)
            if (!headers.startsWith("HTTP/1.1 200") && !headers.startsWith("HTTP/1.0 200")) return null
            val bodyStart = headerEnd + 4
            var body = response.copyOfRange(bodyStart, response.size)
            if (headers.contains("transfer-encoding: chunked", ignoreCase = true)) {
                val decoded = ByteArrayOutputStream()
                var p = 0
                while (p < body.size) {
                    var lineEnd = p
                    while (lineEnd + 1 < body.size &&
                        !(body[lineEnd] == 13.toByte() && body[lineEnd+1] == 10.toByte())) lineEnd++
                    if (lineEnd + 1 >= body.size) return null
                    val chunkSizeText = String(body, p, lineEnd-p, Charsets.US_ASCII).substringBefore(';')
                    val chunkSize = chunkSizeText.toIntOrNull(16) ?: return null
                    p = lineEnd + 2
                    if (chunkSize == 0) break
                    if (chunkSize < 0 || p + chunkSize + 2 > body.size) return null
                    decoded.write(body, p, chunkSize)
                    p += chunkSize + 2
                }
                body = decoded.toByteArray()
            }
            if (body.size < 12 || body.size > 4096) null else body
        } catch (_: Exception) {
            null
        } finally {
            try { tlsSocket?.close() } catch (_: Exception) {}
            try { rawSocket?.close() } catch (_: Exception) {}
        }
    }

    private fun buildIpv4UdpReply(request: ByteArray, ipHeader: Int, sourcePort: Int, dns: ByteArray): ByteArray {
        val total = 20 + 8 + dns.size
        val out = ByteArray(total)
        out[0] = 0x45; out[1] = 0
        put16(out, 2, total); put16(out, 4, 0); put16(out, 6, 0x4000)
        out[8] = 64; out[9] = 17
        // Reply source is the synthetic DNS server; destination is original app.
        byteArrayOf(10,111,0,1).copyInto(out,12)
        request.copyOfRange(12,16).copyInto(out,16)
        put16(out,10,checksum(out,0,20))
        put16(out,20,53); put16(out,22,sourcePort); put16(out,24,8+dns.size); put16(out,26,0)
        dns.copyInto(out,28)
        return out
    }

    private fun u16(b: ByteArray, p: Int): Int = ((b[p].toInt() and 255) shl 8) or (b[p+1].toInt() and 255)
    private fun put16(b: ByteArray, p: Int, v: Int) { b[p]=(v ushr 8).toByte(); b[p+1]=v.toByte() }
    private fun checksum(b: ByteArray, offset: Int, length: Int): Int {
        var sum = 0L; var i = offset
        while (i + 1 < offset + length) { sum += u16(b,i).toLong(); i += 2 }
        if (i < offset + length) sum += (b[i].toInt() and 255).toLong() shl 8
        while (sum ushr 16 != 0L) sum = (sum and 0xffff) + (sum ushr 16)
        return sum.inv().toInt() and 0xffff
    }

    private fun notification(): Notification {
        val channel = NotificationChannel(CHANNEL_ID, "ClickNoor DNS protection", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val stop = PendingIntent.getService(this, 2, Intent(this, ClickNoorDnsVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID) else Notification.Builder(this)
        return builder.setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("ClickNoor: حجب DNS يعمل")
            .setContentText("فلترة طلبات DNS فقط — لا يخفي عنوان IP")
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "إيقاف", stop).build())
            .build()
    }

    override fun onRevoke() {
        getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).edit().putBoolean("clickNoorDnsVpnEnabled", false).apply()
        stopTunnel("android_revoke", logWhenInactive = true)
        stopSelf()
        super.onRevoke()
    }

    private fun stopTunnel(reason: String, logWhenInactive: Boolean = false) {
        val wasActive = running.get() || tun != null
        if (wasActive || logWhenInactive) {
            ClickNoorDiagnostics.log(this, "dns_filter", "tunnel_stop_requested",
                "reason=$reason; wasActive=$wasActive")
        }
        running.set(false)
        ClickNoorNetworkMonitor.stop(this)
        getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).edit()
            .putBoolean("clickNoorDnsVpnRunning", false).putBoolean("clickNoorDnsVpnEnabled", false)
            .putBoolean("vpnSwitchAdProtectionActive", false).apply()
        try { tun?.close() } catch (_: Exception) {}
        tun = null
        try { worker?.interrupt() } catch (_: Exception) {}
        worker = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (wasActive) {
            ClickNoorDiagnostics.log(this, "dns_filter", "tunnel_stopped", "reason=$reason")
        }
    }

    override fun onDestroy() { stopTunnel("service_destroyed"); super.onDestroy() }
}
