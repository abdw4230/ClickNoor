package com.clicknoor.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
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
        // Keep the TUN interface's local address distinct from the synthetic DNS server.
        // Using the same address for both can prevent Android DNS traffic reaching the TUN.
        private const val TUN_IP = "10.111.0.2"
        private const val DNS_IP = "10.111.0.1"
        private const val TUN_IPV6 = "fd00:111:0:0:0:0:0:2"
        private const val DNS_IPV6 = "fd00:111:0:0:0:0:0:1"
        private const val UPSTREAM_DNS = "1.1.1.1"
        // Ad-serving and ad-SDK endpoints. Match exact domains and their subdomains;
        // do not block shared TikTok/TikTok CDN hosts or generic media delivery domains.
        private val BLOCKED = setOf(
            // Google, programmatic, native and recommendation ads.
            "doubleclick.net", "googleadservices.com", "googlesyndication.com",
            "adservice.google.com", "adnxs.com", "adsystem.com", "adform.net",
            "taboola.com", "outbrain.com", "app-measurement.com",
            // Meta Audience Network dedicated ad endpoints. Keep shared fbcdn,
            // graph and general Facebook hosts available for app content/login.
            "an.facebook.com", "ads.facebook.com", "pixel.facebook.com",
            "facebookads.com",
            // Unity, AppLovin (including the observed applvn alias) and ironSource.
            "unity3d.com", "applovin.com", "applvn.com", "ironsrc.com", "ironsource.com",
            // ByteDance / Pangle / CSJ ad delivery and SDK endpoints.
            "pangle.io", "pangle-b.io", "pangle.cn", "tiktokpangle.us",
            "pangolin-sdk-toutiao.com", "pangolin-sdk-toutiao1.com",
            "pangolin-sdk-toutiao-b.com", "pangolin-dsp-toutiao.com",
            "pangolin-dsp-toutiao-b.com", "pangolin.snssdk.com",
            "pangolin-hl.snssdk.com", "pangolin-lf.snssdk.com",
            "pangolin-lq.snssdk.com", "pglstatp-sdk-toutiao.com",
            "pglstatp-snssdk-toutiao.com", "pglstatp-toutiao.com",
            "pglstatp-toutiao-b.com", "panplayable-toutiao.com",
            "panplayable-toutiao-b.com", "ad.toutiao.com", "csjplatform.com",
            "byteadverts.com", "ads3-normal.zijieapi.com",
            "ads3-normal-hl.zijieapi.com", "ads5-normal.zijieapi.com",
            "ads5-normal-hl.zijieapi.com", "p3-ad-sign.byteimg.com",
            "p6-ad-sign.byteimg.com", "p9-ad-sign.byteimg.com",
            // Vungle SDK and ad delivery.
            "vungle.com", "vungleads.com",
            // Other dedicated mobile-ad networks and mediation providers.
            "adcolony.com", "inmobi.com", "mintegral.com", "mobvista.com",
            "mbridge.com", "chartboost.com", "fyber.com", "digitalturbine.com",
            "tapjoy.com", "startapp.com", "startappservice.com",
            "smaato.net", "pubmatic.com", "openx.net", "rubiconproject.com",
            "criteo.com", "smartadserver.com", "bidswitch.net",
            "sharethrough.com", "triplelift.com", "amazon-adsystem.com",
            // Additional established ad exchanges, DSPs, SSPs and measurement endpoints.
            "adsrvr.org", "advertising.com", "adtech.com", "adserver.com",
            "adition.com", "adzerk.net", "adkernel.com",
            "admanmedia.com", "admarvel.com", "adpushup.com", "adroll.com",
            "adscale.de", "adskeeper.co.uk", "adskeeper.com", "adskeeper.net",
            "ad-stir.com", "ad-stir.jp", "ad-survey.com", "adview.cn",
            "adverty.com", "adwhirl.com", "afy11.net", "appads.in",
            "appnext.com", "appsflyer.com", "applift.com", "appodeal.com",
            "bidmachine.io", "bidswitch.net", "bidvertiser.com", "brightcom.com",
            "casalemedia.com", "contextweb.com", "conversantmedia.com",
            "districtm.io", "e-planning.net", "emxdgt.com", "eskimi.com",
            "freewheel.tv", "gumgum.com", "growingio.com", "imrworldwide.com",
            "inmobi.com", "inmobi.net", "inner-active.mobi", "is.com",
            "loopme.com", "luponmedia.com", "madisonlogic.com", "media.net",
            "medialytics.com", "mediavine.com", "mellowads.com", "mng-ads.com",
            "nend.net", "nexage.com", "nexxen.com", "one by AOL.com",
            "onetag.com", "opera.com", "outbrain.com", "peak226.com",
            "playwire.com", "popads.net", "proper.io",
            "revcontent.com", "revjet.com", "revrtb.com", "sovrn.com",
            "spotx.tv", "sharethrough.com", "smartyads.com", "sonobi.com",
            "targetspot.com", "themediagrid.com", "undertone.com", "verve.com",
            "video.unrulymedia.com", "yieldmo.com", "yieldlove.com",
            // Dedicated ad endpoints of major social/search ad products.
            "ads-twitter.com", "ads-api.twitter.com", "ads.snapchat.com",
            "tr.snapchat.com", "ads.pinterest.com", "ads.reddit.com",
            "ads.yahoo.com", "gemini.yahoo.com", "adservice.microsoft.com",
            "bat.bing.com", "clarity.ms"
        )
    }

    private val running = AtomicBoolean(false)
    @Volatile private var tun: ParcelFileDescriptor? = null
    @Volatile private var worker: Thread? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopTunnel("action_stop", logWhenInactive = true); stopSelf(); return START_NOT_STICKY }
            ACTION_START, null -> startTunnel()
        }
        return START_STICKY
    }

    private fun startTunnel() {
        ClickNoorDiagnostics.log(this, "dns_filter", "tunnel_start_requested")
        val diagnosticStartedAt = ClickNoorDiagnostics.operationStarted(this, "dns_filter", "startTunnel")
        if (running.get()) {
            getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).edit().putBoolean("clickNoorDnsVpnRunning", true).apply()
            ClickNoorDiagnostics.operationFinished(this, "dns_filter", "startTunnel", diagnosticStartedAt, true, "already_active")
            return
        }
        getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).edit().putBoolean("clickNoorDnsVpnRunning", false).apply()
        startForeground(NOTIFICATION_ID, notification())
        // Another VPN app can revoke ClickNoor's preparation. Detect this before establish().
        if (VpnService.prepare(this) != null) {
            val reason = "reason=consent_required; ClickNoor needs Android VPN permission again"
            ClickNoorDiagnostics.log(this, "dns_filter", "tunnel_start_failed", reason)
            ClickNoorDiagnostics.operationFinished(this, "dns_filter", "startTunnel", diagnosticStartedAt, false, "vpn_consent_required")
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
        // Complete the baseline probes before establish(); otherwise the "before" sample
        // can silently run through the newly-created VPN and be mislabeled.
        thread(name = "ClickNoorBaselineThenTunnel", isDaemon = true) {
            try {
                ClickNoorNetworkDiagnostics.snapshotBlocking(this@ClickNoorDnsVpnService, "before_tunnel_start")
            } catch (e: Exception) {
                ClickNoorDiagnostics.log(this@ClickNoorDnsVpnService, "network", "baseline_probe_failed",
                    e.javaClass.simpleName + ": " + (e.message ?: ""))
            } finally {
                establishTunnel(diagnosticStartedAt)
            }
        }
    }

    private fun establishTunnel(diagnosticStartedAt: Long) {
        val builder = Builder()
            .setSession("ClickNoor DNS protection")
            .setMtu(1500)
            .addAddress(TUN_IP, 32)
            .addDnsServer(DNS_IP)
            .addRoute(DNS_IP, 32)
            .addAddress(TUN_IPV6, 128)
            .addDnsServer(InetAddress.getByName(DNS_IPV6))
            .addRoute(InetAddress.getByName(DNS_IPV6), 128)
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
            ClickNoorDiagnostics.operationFinished(this, "dns_filter", "startTunnel", diagnosticStartedAt, false, "establish_failed")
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
        ClickNoorDiagnostics.log(this, "dns_filter", "tunnel_started", "DNS-only route active; upstream fallback enabled")
        ClickNoorDiagnostics.operationFinished(this, "dns_filter", "startTunnel", diagnosticStartedAt, true, "tunnel_established")
        ClickNoorNetworkDiagnostics.startMonitoring(this)
        worker = thread(name = "ClickNoorDnsTunnel", isDaemon = true) { packetLoop(fd) }
        thread(name = "ClickNoorDnsSelfTest", isDaemon = true) { runDnsSelfTest() }
    }

    private fun packetLoop(fd: ParcelFileDescriptor) {
        val input = FileInputStream(fd.fileDescriptor)
        val output = FileOutputStream(fd.fileDescriptor)
        val packet = ByteArray(32767)
        while (running.get()) {
            try {
                val count = try { input.read(packet) } catch (e: Exception) {
                    if (running.get()) ClickNoorNetworkDiagnostics.recordDnsStage("tun_packet_read_exception_${e.javaClass.simpleName}")
                    if (running.get()) continue else break
                }
                if (count <= 0) continue
                ClickNoorNetworkDiagnostics.recordTunPacketRead()
                ClickNoorNetworkDiagnostics.recordTunPacketShape(packet, count)
                ClickNoorNetworkDiagnostics.recordTunPacketSample(this, packet, count)
                val reply = handleDnsPacket(packet, count) ?: continue
                ClickNoorNetworkDiagnostics.recordDnsStage("reply_ready_for_tun_write")
                try {
                    synchronized(output) { output.write(reply); output.flush() }
                    ClickNoorNetworkDiagnostics.recordDnsStage("reply_written_to_tun")
                    readReplyQuestionHost(reply)?.let { ClickNoorNetworkDiagnostics.recordSelfTestDnsStage(it, "reply_written") }
                } catch (e: Exception) {
                    ClickNoorNetworkDiagnostics.recordTunPacketError()
                    ClickNoorNetworkDiagnostics.recordDnsStage("tun_reply_write_exception_${e.javaClass.simpleName}")
                    if (running.get()) continue else break
                }
            } catch (e: Exception) {
                if (running.get()) {
                    ClickNoorNetworkDiagnostics.recordTunPacketError()
                    ClickNoorNetworkDiagnostics.recordDnsStage("tun_packet_loop_exception_${e.javaClass.simpleName}")
                    continue
                } else break
            }
        }
    }

    private fun handleDnsPacket(raw: ByteArray, length: Int): ByteArray? {
        if (length < 1) { ClickNoorNetworkDiagnostics.recordDnsStage("drop_empty_packet"); return null }
        return when ((raw[0].toInt() ushr 4) and 0x0f) {
            4 -> handleIpv4DnsPacket(raw, length)
            6 -> handleIpv6DnsPacket(raw, length)
            else -> { ClickNoorNetworkDiagnostics.recordDnsStage("drop_unknown_ip_version"); null }
        }
    }

    private fun handleIpv4DnsPacket(raw: ByteArray, length: Int): ByteArray? {
        if (length < 28) { ClickNoorNetworkDiagnostics.recordDnsStage("ipv4_drop_short_packet"); return null }
        val ipHeader = (raw[0].toInt() and 0x0f) * 4
        if (ipHeader < 20) { ClickNoorNetworkDiagnostics.recordDnsStage("ipv4_drop_invalid_ihl"); return null }
        if (length < ipHeader + 8) { ClickNoorNetworkDiagnostics.recordDnsStage("ipv4_drop_short_udp_header"); return null }
        if ((raw[9].toInt() and 0xff) != 17) { ClickNoorNetworkDiagnostics.recordDnsStage("ipv4_non_udp_packet"); return null }
        val udpLength = u16(raw, ipHeader + 4)
        if (udpLength < 8) { ClickNoorNetworkDiagnostics.recordDnsStage("ipv4_drop_invalid_udp_length"); return null }
        if (ipHeader + udpLength > length) { ClickNoorNetworkDiagnostics.recordDnsStage("ipv4_drop_truncated_udp_payload"); return null }
        if (u16(raw, 2) != length) { ClickNoorNetworkDiagnostics.recordDnsStage("ipv4_drop_ip_total_length_mismatch"); return null }
        val srcPort = u16(raw, ipHeader)
        val dstPort = u16(raw, ipHeader + 2)
        if (dstPort != 53) { ClickNoorNetworkDiagnostics.recordDnsStage("ipv4_udp_not_dns_port"); return null }
        ClickNoorNetworkDiagnostics.recordDnsPacketReceived()
        ClickNoorNetworkDiagnostics.recordDnsStage("ipv4_dns_udp53_received")
        val dnsOffset = ipHeader + 8
        val dnsLength = udpLength - 8
        if (dnsLength < 17) { ClickNoorNetworkDiagnostics.recordDnsStage("ipv4_drop_short_dns_message"); return null }
        val host = readQuestionName(raw, dnsOffset, dnsLength) ?: run { ClickNoorNetworkDiagnostics.recordDnsStage("ipv4_drop_dns_question_parse_failed"); return null }
        ClickNoorNetworkDiagnostics.recordDnsStage("ipv4_dns_question_parsed")
        ClickNoorNetworkDiagnostics.recordSelfTestDnsStage(host, "packet_received")
        val dnsQuery = raw.copyOfRange(dnsOffset, dnsOffset + dnsLength)
        val blocked = isBlocked(host)
        ClickNoorAdSourceTracker.recordDnsQuery(this, host, 4, blocked)
        ClickNoorNetworkDiagnostics.recordDnsStage(if (blocked) "ipv4_domain_block_match" else "ipv4_domain_allowed")
        if (blocked) {
            ClickNoorNetworkDiagnostics.recordSelfTestDnsStage(host, "blocked_match")
            ClickNoorNetworkDiagnostics.recordDnsStage("blocked_domain_response_requested")
            ClickNoorDiagnostics.log(this, "ad_filter", "blocked_domain_match", "domain=$host; ipVersion=4")
        }
        val dnsResponse = if (blocked) {
            ClickNoorNetworkDiagnostics.recordDnsDecision(true)
            ClickNoorNetworkDiagnostics.recordDnsStage("blocked_domain_response_built")
            ClickNoorNetworkDiagnostics.recordSelfTestDnsStage(host, "blocked_reply_built")
            blockedResponse(dnsQuery)
        } else {
            val forwarded = forwardDns(dnsQuery, host)
            if (forwarded == null) {
                ClickNoorNetworkDiagnostics.recordDnsForwardFailure()
                return null
            }
            ClickNoorNetworkDiagnostics.recordDnsDecision(false)
            forwarded
        }
        ClickNoorNetworkDiagnostics.recordDnsStage("ipv4_dns_response_ready")
        return buildIpv4UdpReply(raw, ipHeader, srcPort, dnsResponse)
    }

    /** Parse IPv6 extension headers and handle DNS/UDP queries to the synthetic resolver. */
    private fun handleIpv6DnsPacket(raw: ByteArray, length: Int): ByteArray? {
        if (length < 48) { ClickNoorNetworkDiagnostics.recordDnsStage("ipv6_drop_short_packet"); return null }
        val payloadLength = u16(raw, 4)
        if (payloadLength < 8) { ClickNoorNetworkDiagnostics.recordDnsStage("ipv6_drop_invalid_payload_length"); return null }
        if (40 + payloadLength > length) { ClickNoorNetworkDiagnostics.recordDnsStage("ipv6_drop_truncated_payload"); return null }
        var nextHeader = raw[6].toInt() and 0xff
        var offset = 40
        var walked = 0
        while (walked < 8) {
            val extLength = when (nextHeader) {
                0, 43, 60, 135, 139, 140 -> {
                    if (offset + 2 > length) return null
                    ((raw[offset + 1].toInt() and 0xff) + 1) * 8
                }
                44 -> {
                    if (offset + 8 > length) return null
                    val fragment = u16(raw, offset + 2)
                    if ((fragment and 0xfff8) != 0) return null
                    8
                }
                51 -> {
                    if (offset + 2 > length) return null
                    ((raw[offset + 1].toInt() and 0xff) + 2) * 4
                }
                else -> 0
            }
            if (extLength == 0) break
            if (offset + extLength > length) return null
            nextHeader = raw[offset].toInt() and 0xff
            offset += extLength
            walked++
        }
        if (nextHeader != 17) { ClickNoorNetworkDiagnostics.recordDnsStage("ipv6_non_udp_after_extensions"); return null }
        if (offset + 8 > length) { ClickNoorNetworkDiagnostics.recordDnsStage("ipv6_drop_short_udp_header"); return null }
        val srcPort = u16(raw, offset)
        val dstPort = u16(raw, offset + 2)
        val udpLength = u16(raw, offset + 4)
        if (dstPort != 53) { ClickNoorNetworkDiagnostics.recordDnsStage("ipv6_udp_not_dns_port"); return null }
        if (udpLength < 16) { ClickNoorNetworkDiagnostics.recordDnsStage("ipv6_drop_invalid_udp_length"); return null }
        if (offset + udpLength > length) { ClickNoorNetworkDiagnostics.recordDnsStage("ipv6_drop_truncated_udp_payload"); return null }
        ClickNoorNetworkDiagnostics.recordDnsPacketReceived()
        ClickNoorNetworkDiagnostics.recordDnsStage("ipv6_dns_udp53_received")
        val dnsOffset = offset + 8
        val dnsLength = udpLength - 8
        val host = readQuestionName(raw, dnsOffset, dnsLength) ?: run { ClickNoorNetworkDiagnostics.recordDnsStage("ipv6_drop_dns_question_parse_failed"); return null }
        ClickNoorNetworkDiagnostics.recordDnsStage("ipv6_dns_question_parsed")
        ClickNoorNetworkDiagnostics.recordSelfTestDnsStage(host, "packet_received")
        val query = raw.copyOfRange(dnsOffset, dnsOffset + dnsLength)
        val blocked = isBlocked(host)
        ClickNoorAdSourceTracker.recordDnsQuery(this, host, 6, blocked)
        ClickNoorNetworkDiagnostics.recordDnsStage(if (blocked) "ipv6_domain_block_match" else "ipv6_domain_allowed")
        if (blocked) {
            ClickNoorNetworkDiagnostics.recordSelfTestDnsStage(host, "blocked_match")
            ClickNoorNetworkDiagnostics.recordDnsStage("blocked_domain_response_requested")
            ClickNoorDiagnostics.log(this, "ad_filter", "blocked_domain_match", "domain=$host; ipVersion=6")
        }
        val response = if (blocked) {
            ClickNoorNetworkDiagnostics.recordDnsDecision(true)
            ClickNoorNetworkDiagnostics.recordDnsStage("blocked_domain_response_built")
            ClickNoorNetworkDiagnostics.recordSelfTestDnsStage(host, "blocked_reply_built")
            blockedResponse(query)
        } else {
            val forwarded = forwardDns(query, host)
            if (forwarded == null) {
                ClickNoorNetworkDiagnostics.recordDnsForwardFailure()
                return null
            }
            ClickNoorNetworkDiagnostics.recordDnsDecision(false)
            forwarded
        }
        val source = raw.copyOfRange(24, 40)
        val destination = raw.copyOfRange(8, 24)
        ClickNoorNetworkDiagnostics.recordDnsStage("ipv6_dns_response_ready")
        return buildIpv6UdpReply(source, destination, srcPort, response)
    }

    private fun buildIpv6UdpReply(source: ByteArray, destination: ByteArray, destinationPort: Int, dns: ByteArray): ByteArray {
        val udpLength = 8 + dns.size
        val out = ByteArray(40 + udpLength)
        out[0] = 0x60
        put16(out, 4, udpLength)
        out[6] = 17
        out[7] = 64
        source.copyInto(out, 8)
        destination.copyInto(out, 24)
        put16(out, 40, 53)
        put16(out, 42, destinationPort)
        put16(out, 44, udpLength)
        dns.copyInto(out, 48)
        put16(out, 46, ipv6UdpChecksum(source, destination, out, 40, udpLength))
        return out
    }

    /** IPv6 requires a non-zero UDP checksum, including for locally generated replies. */
    private fun ipv6UdpChecksum(source: ByteArray, destination: ByteArray, packet: ByteArray, offset: Int, length: Int): Int {
        var sum = 0L
        fun addWord(value: Int) { sum += (value and 0xffff).toLong() }
        for (i in 0 until 16 step 2) {
            addWord(((source[i].toInt() and 0xff) shl 8) or (source[i + 1].toInt() and 0xff))
            addWord(((destination[i].toInt() and 0xff) shl 8) or (destination[i + 1].toInt() and 0xff))
        }
        addWord((length ushr 16) and 0xffff)
        addWord(length and 0xffff)
        addWord(17)
        var i = offset
        while (i + 1 < offset + length) { addWord(u16(packet, i)); i += 2 }
        if (i < offset + length) addWord((packet[i].toInt() and 0xff) shl 8)
        while (sum ushr 16 != 0L) sum = (sum and 0xffff) + (sum ushr 16)
        val result = sum.inv().toInt() and 0xffff
        return if (result == 0) 0xffff else result
    }

    private fun buildDnsTestQuery(host: String): ByteArray {
        val name = java.io.ByteArrayOutputStream()
        host.split('.').forEach { label ->
            val bytes = label.toByteArray(Charsets.US_ASCII)
            name.write(bytes.size)
            name.write(bytes)
        }
        name.write(0)
        val question = name.toByteArray()
        val query = ByteArray(12 + question.size + 4)
        put16(query, 0, 0x4c4e)
        put16(query, 2, 0x0100)
        put16(query, 4, 1)
        question.copyInto(query, 12)
        put16(query, 12 + question.size, 1)
        put16(query, 14 + question.size, 1)
        return query
    }

    /**
     * Exercises the Android system resolver while this VPN is active. Unlike the local
     * synthetic response test, these lookups must travel through Android's configured
     * VPN DNS server and be observed by packetLoop before they can count as a pass.
     */
    private fun runDnsSelfTest() {
        val testNonce = java.util.UUID.randomUUID().toString().replace("-", "").take(16)
        val blockedReply = blockedResponse(buildDnsTestQuery("clicknoor-selftest-$testNonce.doubleclick.net"))
        val blockedFlags = u16(blockedReply, 2)
        val localBlockOk = (blockedFlags and 0x8000) != 0 && (blockedFlags and 0x000f) == 3
        val upstreamReply = forwardDns(buildDnsTestQuery("example.com"))
        val upstreamFlags = if (upstreamReply != null && upstreamReply.size >= 12) u16(upstreamReply, 2) else 0
        val directUpstreamOk = upstreamReply != null && upstreamReply.size >= 12 &&
            (upstreamFlags and 0x8000) != 0 && (upstreamFlags and 0x000f) == 0

        val blockedHost = "clicknoor-selftest-" + System.currentTimeMillis() + ".doubleclick.net"
        var systemResolverBlocked = false
        var blockedLookupError = ""
        try {
            InetAddress.getAllByName(blockedHost)
            blockedLookupError = "unexpected_address_returned"
        } catch (e: java.net.UnknownHostException) {
            systemResolverBlocked = true
            blockedLookupError = "unknown_host_after_block_test"
        } catch (e: Exception) {
            blockedLookupError = e.javaClass.simpleName
        }
        // Wait briefly for the packet-loop thread to publish the exact hostname's reply write.
        val blockedEvidence = awaitSelfTestEvidence(blockedHost, "reply_written", 1500L)
        val blockedPacketDelta = blockedEvidence["packet_received"] ?: 0L
        val blockedMatchDelta = blockedEvidence["blocked_match"] ?: 0L
        val blockedReplyDelta = blockedEvidence["blocked_reply_built"] ?: 0L
        val blockedWriteDelta = blockedEvidence["reply_written"] ?: 0L
        val realBlockedPathPassed = systemResolverBlocked && blockedPacketDelta > 0L &&
            blockedMatchDelta > 0L && blockedReplyDelta > 0L && blockedWriteDelta > 0L

        // Correlate each unique resolver lookup with its own TUN ingress, validated upstream
        // response (including legitimate NXDOMAIN), and successful reply write.
        var allowedLookupResolved = false
        var allowedLookupError = ""
        var allowedTestHost = ""
        var allowedAttemptCount = 0
        var allowedEvidence: Map<String, Long> = emptyMap()
        repeat(2) { attempt ->
            if ((allowedEvidence["reply_written"] ?: 0L) == 0L) {
                allowedAttemptCount++
                allowedTestHost = "clicknoor-selftest-$testNonce-$attempt.example.com"
                try {
                    allowedLookupResolved = InetAddress.getAllByName(allowedTestHost).isNotEmpty() || allowedLookupResolved
                    if (!allowedLookupResolved) allowedLookupError = "empty_address_result"
                } catch (e: java.net.UnknownHostException) {
                    allowedLookupError = "unknown_host; inspect matching upstream RCODE (NXDOMAIN can be valid)"
                } catch (e: Exception) {
                    allowedLookupError = e.javaClass.simpleName
                }
                allowedEvidence = awaitSelfTestEvidence(allowedTestHost, "reply_written", 1500L)
            }
        }
        val allowedPacketDelta = allowedEvidence["packet_received"] ?: 0L
        val allowedUpstreamReplyDelta = allowedEvidence["upstream_validated"] ?: 0L
        val allowedReplyWriteDelta = allowedEvidence["reply_written"] ?: 0L
        val allowedForwardFailureDelta = allowedEvidence["forward_failed"] ?: 0L
        val allowedRcode = allowedEvidence.entries.firstOrNull { it.key.startsWith("rcode_") }?.key?.removePrefix("rcode_")
        // Random example.com subdomains normally return NXDOMAIN. This test validates
        // forwarding and delivery, not whether the queried hostname has an address.
        val allowedLookupOk = allowedPacketDelta > 0L && allowedUpstreamReplyDelta > 0L &&
            allowedReplyWriteDelta > 0L && allowedForwardFailureDelta == 0L
        val allowedLookupOutcome = when {
            allowedLookupResolved -> "address_returned"
            allowedLookupOk && allowedRcode == "3" -> "nxdomain_expected_transport_passed"
            allowedLookupOk -> "valid_dns_response_transport_passed"
            else -> "transport_not_verified"
        }

        var httpsOk = false
        var httpsCode = -1
        try {
            val connection = (java.net.URL("https://www.cloudflare.com/cdn-cgi/trace").openConnection()
                as java.net.HttpURLConnection)
            connection.connectTimeout = 7000
            connection.readTimeout = 7000
            connection.requestMethod = "GET"
            httpsCode = connection.responseCode
            httpsOk = httpsCode in 200..399
            connection.disconnect()
        } catch (_: Exception) { }

        val readiness = when {
            realBlockedPathPassed && allowedLookupOk && httpsOk -> "ready_dns_path_verified"
            realBlockedPathPassed && allowedLookupOk -> "dns_path_verified_https_failed"
            !realBlockedPathPassed -> "not_verified_real_app_dns_path"
            else -> "not_ready_allowed_dns_failed"
        }
        ClickNoorDiagnostics.log(this, "ad_filter", "dns_filter_self_test",
            "readiness=" + readiness +
                "; localSyntheticNxDomainTest=" + localBlockOk +
                "; directUpstreamResolverTest=" + (if (directUpstreamOk) "passed" else "failed") +
                "; systemResolverBlockedTest=" + realBlockedPathPassed +
                "; blockedLookupError=" + blockedLookupError +
                "; blockedDnsPacketDelta=" + blockedPacketDelta +
                "; blockedMatchDelta=" + blockedMatchDelta +
                "; blockedReplyBuiltDelta=" + blockedReplyDelta +
                "; blockedReplyWriteDelta=" + blockedWriteDelta +
                "; systemResolverAllowedTest=" + allowedLookupOk +
                "; allowedLookupResolved=" + allowedLookupResolved +
                "; allowedLookupOutcome=" + allowedLookupOutcome +
                "; allowedTestHost=" + allowedTestHost +
                "; allowedLookupError=" + allowedLookupError +
                "; allowedDnsPacketDelta=" + allowedPacketDelta +
                "; allowedUpstreamValidatedReplyDelta=" + allowedUpstreamReplyDelta +
                "; allowedTestAttempts=" + allowedAttemptCount +
                "; allowedReplyWriteDelta=" + allowedReplyWriteDelta +
                "; allowedForwardFailureDelta=" + allowedForwardFailureDelta +
                "; allowedUpstreamRcode=" + (allowedRcode ?: "not_observed") +
                "; httpsConnectivityTest=" + httpsOk +
                "; httpsResponseCode=" + httpsCode)

    }

    private fun awaitSelfTestEvidence(host: String, stage: String, timeoutMs: Long): Map<String, Long> {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        var evidence = ClickNoorNetworkDiagnostics.selfTestDnsEvidence(host)
        while ((evidence[stage] ?: 0L) == 0L && System.nanoTime() < deadline && running.get()) {
            try { Thread.sleep(25L) } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
            evidence = ClickNoorNetworkDiagnostics.selfTestDnsEvidence(host)
        }
        return evidence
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

    private fun blockedResponse(query: ByteArray): ByteArray {
        val response = query.copyOf()
        val flags = u16(response, 2)
        put16(response, 2, (flags or 0x8000 or 0x0080) and 0xfff0 or 0x0003)
        put16(response, 6, 0); put16(response, 8, 0); put16(response, 10, 0)
        return response
    }

    private fun forwardDns(query: ByteArray, queryHost: String = ""): ByteArray? {
        for (server in listOf(UPSTREAM_DNS, "8.8.8.8")) {
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket()
                if (!protect(socket)) { ClickNoorNetworkDiagnostics.recordDnsStage("upstream_socket_protect_failed"); continue }
                ClickNoorNetworkDiagnostics.recordDnsStage("upstream_socket_protected")
                socket.soTimeout = 2200
                val target = InetAddress.getByName(server)
                socket.send(DatagramPacket(query, query.size, target, 53))
                ClickNoorNetworkDiagnostics.recordDnsStage(if (server == UPSTREAM_DNS) "upstream_primary_query_sent" else "upstream_secondary_query_sent")
                val buffer = ByteArray(4096)
                val response = DatagramPacket(buffer, buffer.size)
                socket.receive(response)
                if (response.port != 53 || response.address != target ||
                    !isValidUpstreamDnsResponse(query, buffer, response.length)) {
                    ClickNoorNetworkDiagnostics.recordDnsStage(
                        if (server == UPSTREAM_DNS) "upstream_primary_invalid_response" else "upstream_secondary_invalid_response"
                    )
                    continue
                }
                ClickNoorNetworkDiagnostics.recordDnsStage(if (server == UPSTREAM_DNS) "upstream_primary_response_received" else "upstream_secondary_response_received")
                ClickNoorNetworkDiagnostics.recordDnsStage("upstream_response_rcode_${u16(buffer, 2) and 0x000f}")
                ClickNoorNetworkDiagnostics.recordDnsStage("upstream_response_validated")
                ClickNoorNetworkDiagnostics.recordSelfTestDnsStage(queryHost, "upstream_validated")
                ClickNoorNetworkDiagnostics.recordSelfTestDnsStage(queryHost, "rcode_${u16(buffer, 2) and 0x000f}")
                return buffer.copyOf(response.length)
            } catch (_: SocketTimeoutException) {
                ClickNoorNetworkDiagnostics.recordDnsStage(if (server == UPSTREAM_DNS) "upstream_primary_timeout" else "upstream_secondary_timeout")
                // Try the secondary public resolver before dropping the request.
            } catch (e: Exception) {
                ClickNoorNetworkDiagnostics.recordDnsStage(if (server == UPSTREAM_DNS) "upstream_primary_error_${e.javaClass.simpleName}" else "upstream_secondary_error_${e.javaClass.simpleName}")
                // A resolver or network failure is isolated to this DNS request.
            } finally {
                try { socket?.close() } catch (_: Exception) {}
            }
        }
        ClickNoorNetworkDiagnostics.recordSelfTestDnsStage(queryHost, "forward_failed")
        return null
    }

    /**
     * Reject unrelated, truncated-header, non-response, or mismatched DNS datagrams.
     * A UDP receive alone is not proof that the upstream answered this query.
     */
    private fun isValidUpstreamDnsResponse(query: ByteArray, response: ByteArray, responseLength: Int): Boolean {
        if (query.size < 17 || responseLength < 17 || responseLength > response.size) return false
        if (u16(query, 0) != u16(response, 0)) return false
        val flags = u16(response, 2)
        if ((flags and 0x8000) == 0) return false
        if ((flags and 0x7800) != (u16(query, 2) and 0x7800)) return false
        if (u16(response, 4) != 1) return false
        val queryName = readQuestionName(query, 0, query.size) ?: return false
        val responseName = readQuestionName(response, 0, responseLength) ?: return false
        if (!queryName.equals(responseName, ignoreCase = true)) return false
        // Confirm QTYPE and QCLASS, not only the hostname.
        var qEnd = 12
        while (qEnd < query.size) {
            val labelLength = query[qEnd++].toInt() and 0xff
            if (labelLength == 0) break
            if (labelLength > 63 || qEnd + labelLength > query.size) return false
            qEnd += labelLength
        }
        if (qEnd + 4 > query.size || qEnd + 4 > responseLength) return false
        var rEnd = 12
        while (rEnd < responseLength) {
            val labelLength = response[rEnd++].toInt() and 0xff
            if (labelLength == 0) break
            if (labelLength > 63 || rEnd + labelLength > responseLength) return false
            rEnd += labelLength
        }
        if (rEnd + 4 > responseLength) return false
        return u16(query, qEnd) == u16(response, rEnd) &&
            u16(query, qEnd + 2) == u16(response, rEnd + 2)
    }

    private fun readReplyQuestionHost(packet: ByteArray): String? {
        if (packet.isEmpty()) return null
        val version = (packet[0].toInt() ushr 4) and 0x0f
        val dnsOffset: Int
        val dnsLength: Int
        if (version == 4) {
            if (packet.size < 28) return null
            val ipHeader = (packet[0].toInt() and 0x0f) * 4
            if (ipHeader < 20 || packet.size < ipHeader + 8) return null
            dnsOffset = ipHeader + 8
            dnsLength = packet.size - dnsOffset
        } else if (version == 6) {
            if (packet.size < 48) return null
            var next = packet[6].toInt() and 0xff
            var offset = 40
            var walked = 0
            while (walked < 8) {
                val size = when (next) {
                    0, 43, 60, 135, 139, 140 -> {
                        if (offset + 2 > packet.size) return null
                        ((packet[offset + 1].toInt() and 0xff) + 1) * 8
                    }
                    44 -> 8
                    51 -> {
                        if (offset + 2 > packet.size) return null
                        ((packet[offset + 1].toInt() and 0xff) + 2) * 4
                    }
                    else -> 0
                }
                if (size == 0) break
                if (offset + size > packet.size) return null
                next = packet[offset].toInt() and 0xff
                offset += size
                walked++
            }
            if (next != 17 || offset + 8 > packet.size) return null
            dnsOffset = offset + 8
            dnsLength = packet.size - dnsOffset
        } else return null
        return if (dnsLength >= 17) readQuestionName(packet, dnsOffset, dnsLength) else null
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
        getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).edit()
            .putBoolean("clickNoorDnsVpnRunning", false).putBoolean("clickNoorDnsVpnEnabled", false)
            .putBoolean("vpnSwitchAdProtectionActive", false).apply()
        try { tun?.close() } catch (_: Exception) {}
        tun = null
        ClickNoorNetworkDiagnostics.stopMonitoring(this, reason)
        try { worker?.interrupt() } catch (_: Exception) {}
        worker = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (wasActive) {
            ClickNoorDiagnostics.log(this, "dns_filter", "tunnel_stopped", "reason=$reason")
        }
    }

    override fun onDestroy() { stopTunnel("service_destroyed"); super.onDestroy() }
}
