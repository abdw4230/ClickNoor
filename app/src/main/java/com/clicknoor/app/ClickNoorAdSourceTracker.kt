package com.clicknoor.app

import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.util.ArrayDeque

/**
 * Correlates ad UI signals with DNS names observed by the local VPN shortly before
 * the signal. This is temporal evidence only: the VPN cannot attribute a DNS query
 * to an app UID, and a matching domain is not proof that it supplied the ad.
 */
object ClickNoorAdSourceTracker {
    private data class DnsObservation(
        val elapsedAt: Long,
        val host: String,
        val ipVersion: Int,
        val blocked: Boolean
    )

    private const val WINDOW_MS = 15_000L
    private const val MAX_OBSERVATIONS = 180
    private val recentDns = ArrayDeque<DnsObservation>()

    @Synchronized
    fun recordDnsQuery(context: Context, host: String, ipVersion: Int, blocked: Boolean) {
        val normalized = host.trim().trimEnd('.').lowercase()
        if (normalized.isBlank() || normalized.startsWith("clicknoor-selftest-")) return
        val now = SystemClock.elapsedRealtime()
        prune(now)
        recentDns.addLast(DnsObservation(now, normalized.take(253), ipVersion, blocked))
        while (recentDns.size > MAX_OBSERVATIONS) recentDns.removeFirst()
    }

    @Synchronized
    fun recordAdUiSignal(
        context: Context,
        appPackage: String,
        state: String,
        confidence: String,
        evidence: String,
        sourceClass: String,
        eventClass: String,
        sourceViewId: String,
        eventType: Int
    ) {
        val now = SystemClock.elapsedRealtime()
        prune(now)
        val candidates = recentDns.toList()
            .filter { now - it.elapsedAt in 0..WINDOW_MS }
            .groupBy { it.host }
            .entries
            .sortedWith(compareByDescending<Map.Entry<String, List<DnsObservation>>> { it.value.size }
                .thenByDescending { it.value.maxOfOrNull(DnsObservation::elapsedAt) ?: 0L })
            .take(12)

        val domains = JSONArray()
        candidates.forEach { (host, samples) ->
            val latest = samples.maxByOrNull { it.elapsedAt } ?: return@forEach
            domains.put(JSONObject()
                .put("domain", host)
                .put("queries", samples.size)
                .put("latestAgeMs", (now - latest.elapsedAt).coerceAtLeast(0))
                .put("ipVersions", samples.map { it.ipVersion }.distinct().sorted().joinToString(","))
                .put("decisions", samples.map { if (it.blocked) "blocked" else "allowed" }.distinct().joinToString(",")))
        }

        val detail = JSONObject()
            .put("appPackage", appPackage.take(180))
            .put("uiState", state)
            .put("uiConfidence", confidence)
            .put("eventType", eventType)
            .put("sourceClass", sourceClass.take(220))
            .put("eventClass", eventClass.take(220))
            .put("sourceViewId", sourceViewId.take(180))
            .put("uiEvidence", evidence.take(500))
            .put("dnsWindowMs", WINDOW_MS)
            .put("dnsCandidates", domains)
            .put("dnsCandidateCount", candidates.size)
            .put("dnsAttribution", "temporal_candidates_only_app_uid_unavailable")
            .put("causalityProven", false)
            .put("noScreenshot", true)
            .toString()
        ClickNoorDiagnostics.log(context, "ad_source", "ad_source_trace", detail)
    }

    private fun prune(now: Long) {
        while (recentDns.isNotEmpty() && now - recentDns.first().elapsedAt > WINDOW_MS) {
            recentDns.removeFirst()
        }
    }
}
