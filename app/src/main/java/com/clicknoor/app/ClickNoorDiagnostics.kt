package com.clicknoor.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persistent, bounded event journal for troubleshooting.
 * Do not pass passwords, authentication tokens, or private message bodies.
 */
object ClickNoorDiagnostics {
    private const val PREFS = "clicknoor_diagnostics"
    private const val KEY_EVENTS = "events"
    private const val KEY_METRICS = "metrics"
    private const val MAX_EVENTS = 2000
    private const val MAX_DETAIL = 240
    private const val KEY_VISUAL_TESTS = "visual_ad_tests"
    private const val KEY_ACTIVE_VISUAL_TEST = "active_visual_ad_test"
    @Volatile private var crashHandlerInstalled = false

    @Synchronized
    fun installCrashCapture(context: Context) {
        if (crashHandlerInstalled) return
        val app = context.applicationContext
        try {
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                try {
                    val stack = error.stackTrace.take(8).joinToString(" <- ") {
                        "${it.className.substringAfterLast('.') }.${it.methodName}:${it.lineNumber}"
                    }
                    log(app, "fatal", "uncaught_exception",
                        "thread=${thread.name}; type=${error.javaClass.simpleName}; stack=$stack")
                } catch (_: Exception) { }
                previous?.uncaughtException(thread, error)
            }
            crashHandlerInstalled = true
            log(app, "diagnostics", "crash_capture_installed")
        } catch (_: Exception) { }
    }

    @Synchronized
    fun log(context: Context, area: String, action: String, detail: String = "") {
        try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val old = try { JSONArray(prefs.getString(KEY_EVENTS, "[]")) } catch (_: Exception) { JSONArray() }
            val next = JSONArray()
            val start = (old.length() - MAX_EVENTS + 1).coerceAtLeast(0)
            for (i in start until old.length()) next.put(old.get(i))
            next.put(JSONObject()
                .put("time", System.currentTimeMillis())
                .put("area", area.take(40))
                .put("action", action.take(80))
                .put("detail", detail.replace(Regex("[\\r\\n\\t]"), " ").take(MAX_DETAIL)))
            prefs.edit().putString(KEY_EVENTS, next.toString()).commit()
        } catch (_: Exception) {
            // Logging must never interrupt app behavior.
        }
    }

    /** Starts a user-observed visual ad test; app identity is a user-entered label. */
    fun startVisualAdTest(context: Context, appLabel: String, packageName: String = ""): Boolean {
        val label = appLabel.trim().take(120)
        if (label.isBlank()) return false
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.contains(KEY_ACTIVE_VISUAL_TEST)) return false
        val metrics = try { JSONObject(prefs.getString(KEY_METRICS, "{}")) } catch (_: Exception) { JSONObject() }
        val session = JSONObject().put("appLabel", label).put("packageName", packageName.trim().take(180))
            .put("startedAt", System.currentTimeMillis()).put("dnsBlockedStart", metrics.optLong("dns_blocked", 0L))
        prefs.edit().putString(KEY_ACTIVE_VISUAL_TEST, session.toString()).commit()
        log(context, "ad_visual_test", "visual_test_started", "app=" + label + "; package=" + packageName.trim().take(180))
        return true
    }

    /** Records visual outcome separately; DNS delta is network-wide, never app-attributed. */
    fun finishVisualAdTest(context: Context, outcome: String): Boolean {
        if (outcome !in setOf("ads_disappeared", "ads_still_visible", "no_ads_appeared", "inconclusive")) return false
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val session = try { prefs.getString(KEY_ACTIVE_VISUAL_TEST, null)?.let { JSONObject(it) } } catch (_: Exception) { null } ?: return false
        val metrics = try { JSONObject(prefs.getString(KEY_METRICS, "{}")) } catch (_: Exception) { JSONObject() }
        val dnsEnd = metrics.optLong("dns_blocked", 0L)
        val record = JSONObject(session.toString()).put("endedAt", System.currentTimeMillis())
            .put("durationMs", (System.currentTimeMillis() - session.optLong("startedAt")).coerceAtLeast(0L))
            .put("outcome", outcome).put("userReportedVisualObservation", true)
            .put("globalDnsBlockedDelta", (dnsEnd - session.optLong("dnsBlockedStart", dnsEnd)).coerceAtLeast(0L))
            .put("dnsDeltaAttribution", "network_wide_not_attributed_to_named_app")
        val old = try { JSONArray(prefs.getString(KEY_VISUAL_TESTS, "[]")) } catch (_: Exception) { JSONArray() }
        val next = JSONArray()
        for (i in (old.length() - 99).coerceAtLeast(0) until old.length()) next.put(old.get(i))
        next.put(record)
        prefs.edit().putString(KEY_VISUAL_TESTS, next.toString()).remove(KEY_ACTIVE_VISUAL_TEST).commit()
        log(context, "ad_visual_test", "visual_test_finished", "app=" + session.optString("appLabel") + "; outcome=" + outcome + "; globalDnsBlockedDelta=" + record.optLong("globalDnsBlockedDelta"))
        return true
    }

    /**
     * Evidence-based snapshot. This reports observed Android/app state and
     * explicit invariant violations; it never changes settings or starts/stops services.
     */
    fun diagnose(context: Context): JSONObject {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences("clicknoor_ai_learning", Context.MODE_PRIVATE)
        val result = JSONObject()
            .put("androidSdk", Build.VERSION.SDK_INT)
            .put("deviceManufacturer", Build.MANUFACTURER)
            .put("deviceModel", Build.MODEL)
            .put("packageName", app.packageName)
            .put("diagnosticSchema", 3)
        try {
            val info = if (Build.VERSION.SDK_INT >= 33)
                app.packageManager.getPackageInfo(app.packageName, android.content.pm.PackageManager.PackageInfoFlags.of(0))
            else app.packageManager.getPackageInfo(app.packageName, 0)
            result.put("appVersionName", info.versionName ?: "")
            result.put("appVersionCode", if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode)
            result.put("adminBuildId", BuildConfig.ADMIN_BUILD_ID)
            .put("sourceCommitSha", BuildConfig.SOURCE_COMMIT_SHA)
        } catch (e: Exception) {
            result.put("packageInfoError", e.javaClass.simpleName)
        }

        val enabled = prefs.getBoolean("clickNoorDnsVpnEnabled", false)
        val running = prefs.getBoolean("clickNoorDnsVpnRunning", false)
        val lastError = prefs.getString("clickNoorDnsVpnLastError", null)
        result.put("builtInAdBlock", JSONObject()
            .put("enabledPreference", enabled)
            .put("runningPreference", running)
            .put("lastError", lastError ?: JSONObject.NULL)
            .put("stateConsistent", enabled == running)
            .put("lastErrorIsHistoricalUntilCorrelated", !lastError.isNullOrBlank())
            .put("runtimeVerified", false))
        val issues = JSONArray()
        if (enabled != running) issues.put("الحجب: حالة التشغيل لا تطابق مفتاح التفعيل")
        if (!lastError.isNullOrBlank()) issues.put("الحجب: توجد رسالة خطأ محفوظة؛ لا يمكن الجزم أنها حالية دون حدث فشل حديث")

        try {
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val active = cm.activeNetwork
            val caps = active?.let { cm.getNetworkCapabilities(it) }
            val validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            val hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            val transports = JSONArray()
            if (caps != null) {
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) transports.put("wifi")
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) transports.put("cellular")
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) transports.put("ethernet")
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) transports.put("vpn")
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH)) transports.put("bluetooth")
            }
            result.put("activeNetwork", JSONObject()
                .put("available", active != null)
                .put("hasInternetCapability", hasInternet)
                .put("validatedByAndroid", validated)
                .put("transports", transports))
            if (active == null) issues.put("الشبكة: لا توجد شبكة نشطة")
            else if (!hasInternet) issues.put("الشبكة: الشبكة النشطة لا تعلن دعم الإنترنت")
            else if (!validated) issues.put("الشبكة: Android لم يؤكد اتصال الإنترنت (قد يكون الاتصال مقيدًا)")
        } catch (e: Exception) {
            result.put("networkSnapshotError", e.javaClass.simpleName + ": " + (e.message ?: ""))
            issues.put("تعذر قراءة حالة الشبكة")
        }

        val events = try {
            JSONArray(app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_EVENTS, "[]"))
        } catch (_: Exception) { JSONArray() }
        val counts = JSONObject()
        val lastByArea = JSONObject()
        val findings = JSONArray()
        val errorPatterns = listOf("exception", "failed", "failure", "error", "timeout",
            "unavailable", "crash", "denied", "رفض", "فشل", "خطأ", "تعذر", "انتهت المهلة")
        val failureCounts = JSONObject()
        val firstFailureByArea = JSONObject()
        val lastFailureByArea = JSONObject()
        for (i in 0 until events.length()) {
            val event = events.optJSONObject(i) ?: continue
            val area = event.optString("area", "unknown")
            val action = event.optString("action", "unknown")
            val detail = event.optString("detail")
            val searchable = "$action $detail".lowercase(java.util.Locale.ROOT)
            counts.put(area, counts.optInt(area, 0) + 1)
            lastByArea.put(area, JSONObject()
                .put("time", event.optLong("time"))
                .put("action", action)
                .put("detail", detail))
            if (errorPatterns.any { searchable.contains(it) }) {
                failureCounts.put(area, failureCounts.optInt(area, 0) + 1)
                if (!firstFailureByArea.has(area)) firstFailureByArea.put(area, event)
                lastFailureByArea.put(area, event)
            }
        }
        val failureAreas = failureCounts.keys()
        while (failureAreas.hasNext()) {
            val area = failureAreas.next()
            val count = failureCounts.optInt(area)
            val first = firstFailureByArea.optJSONObject(area)
            val last = lastFailureByArea.optJSONObject(area)
            findings.put(JSONObject()
                .put("severity", if (count >= 3) "warning" else "info")
                .put("category", area)
                .put("title", "تم رصد أحداث فشل أو تعثر في الوحدة: $area")
                .put("evidenceCount", count)
                .put("firstObservedAt", first?.optLong("time") ?: 0L)
                .put("lastObservedAt", last?.optLong("time") ?: 0L)
                .put("lastAction", last?.optString("action") ?: "")
                .put("lastDetail", last?.optString("detail") ?: "")
                .put("confidence", "observed_event_not_root_cause"))
        }
        val metrics = try {
            JSONObject(app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_METRICS, "{}"))
        } catch (_: Exception) { JSONObject() }
        // Ad-block evidence is based on observed DNS queries and actual blocked
        // responses, never on the enabled/running preference flags alone.
        val dnsSeen = metrics.optLong("dns_queries_seen", 0L)
        val dnsBlocked = metrics.optLong("dns_blocked", 0L)
        val dnsForwarded = metrics.optLong("dns_forwarded", 0L)
        val dnsErrors = metrics.optLong("dns_upstream_errors", 0L)
        val adEvents = JSONArray()
        val blockedHosts = org.json.JSONObject()
        for (i in 0 until events.length()) {
            val event = events.optJSONObject(i) ?: continue
            if (event.optString("area") == "dns_filter" &&
                event.optString("action") == "ad_domain_blocked") {
                val host = event.optString("detail", "unknown")
                blockedHosts.put(host, blockedHosts.optInt(host, 0) + 1)
                adEvents.put(event)
            }
        }
        val visualTests = try { JSONArray(app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_VISUAL_TESTS, "[]")) } catch (_: Exception) { JSONArray() }
        var visualTestsDisappeared = 0
        var visualTestsStillVisible = 0
        var visualTestsNoAds = 0
        var visualTestsInconclusive = 0
        for (i in 0 until visualTests.length()) {
            when (visualTests.optJSONObject(i)?.optString("outcome")) {
                "ads_disappeared" -> visualTestsDisappeared++
                "ads_still_visible" -> visualTestsStillVisible++
                "no_ads_appeared" -> visualTestsNoAds++
                "inconclusive" -> visualTestsInconclusive++
            }
        }
        val activeVisualTest = try { app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_ACTIVE_VISUAL_TEST, null)?.let { JSONObject(it) } } catch (_: Exception) { null }
        val adEvidence = when {
            dnsBlocked > 0L -> "blocking_observed"
            dnsSeen > 0L -> "dns_seen_no_ad_domain_blocked"
            running -> "active_but_no_dns_traffic_observed"
            else -> "not_running_or_no_runtime_evidence"
        }
        result.put("adBlockEvidence", JSONObject()
            .put("state", adEvidence)
            .put("serviceEnabledPreference", enabled)
            .put("serviceRunningPreference", running)
            .put("dnsQueriesObserved", dnsSeen)
            .put("adDomainRequestsBlocked", dnsBlocked)
            .put("ordinaryDnsRequestsForwarded", dnsForwarded)
            .put("upstreamDnsFailures", dnsErrors)
            .put("blockedHostCounts", blockedHosts)
            .put("runtimeBlockingProven", dnsBlocked > 0L)
            .put("applicationIdentityAvailable", false)
            .put("applicationIdentityNote", "DNS-only VPN packet processing does not currently attribute each DNS query to an Android app UID; no app-specific blocking claim is made.")
            .put("visualAdRemovalVerified", visualTestsDisappeared > 0)
.put("visualAdRemovalNote", "True only when the user records that ads disappeared; user-reported visual evidence, not automated screen recognition."))
        result.put("visualAdTestEvidence", JSONObject()
            .put("completedTestCount", visualTests.length())
            .put("adsDisappearedCount", visualTestsDisappeared)
            .put("adsStillVisibleCount", visualTestsStillVisible)
            .put("noAdsAppearedCount", visualTestsNoAds)
            .put("inconclusiveCount", visualTestsInconclusive)
            .put("activeTest", activeVisualTest ?: JSONObject.NULL)
            .put("tests", visualTests)
            .put("appNameSource", "user_entered_test_label_not_os_uid_attribution")
            .put("globalDnsDeltaWarning", "globalDnsBlockedDelta is network-wide and is not attributable to the named app."))
        val networkHistory = try {
            JSONArray(app.getSharedPreferences("clicknoor_network_monitor", Context.MODE_PRIVATE)
                .getString("samples", "[]"))
        } catch (_: Exception) { JSONArray() }
        val latestByPhase = JSONObject()
        for (i in 0 until networkHistory.length()) {
            val sample = networkHistory.optJSONObject(i) ?: continue
            latestByPhase.put(sample.optString("phase"), sample)
        }
        result.put("networkMonitoring", JSONObject()
            .put("sampleCount", networkHistory.length())
            .put("latestByPhase", latestByPhase)
            .put("history", networkHistory)
            .put("downloadSpeedMeasured", networkHistory.length() > 0)
            .put("uploadSpeedMeasured", false)
            .put("note", "HTTPS reachability probes and a bounded download sample run before and after protection; periodic probes run during protection. This is not a per-app or every-site guarantee."))
        result.put("dnsMetrics", metrics)
        result.put("eventCount", events.length())
            .put("eventCountsByArea", counts)
            .put("lastEventByArea", lastByArea)
            .put("failureCountsByArea", failureCounts)
            .put("findings", findings)
        if (events.length() == 0) issues.put("التشخيص: لا توجد أحداث محفوظة")
        if (metrics.optLong("dns_queries_seen", 0L) > 0L &&
            metrics.optLong("dns_forwarded", 0L) + metrics.optLong("dns_blocked", 0L) +
            metrics.optLong("dns_upstream_errors", 0L) < metrics.optLong("dns_queries_seen", 0L)) {
            issues.put("الحجب: توجد طلبات DNS لم تسجل لها نتيجة نهائية")
        }
        if (metrics.optLong("dns_upstream_errors", 0L) > 0L) {
            issues.put("الحجب: فشلت بعض طلبات DNS إلى الخوادم الخارجية؛ راجع سجلات upstream_dns_unavailable")
        }
        for (i in 0 until issues.length()) {
            findings.put(JSONObject()
                .put("severity", "warning")
                .put("title", issues.optString(i))
                .put("confidence", "rule_based_observation"))
        }
        result.put("issues", issues)
        result.put("findingsCount", findings.length())
        result.put("assessment", when {
            findings.length() > 0 -> "findings_detected"
            events.length() == 0 -> "insufficient_evidence"
            else -> "no_known_rule_triggered_not_proof_of_health"
        })
        result.put("limits", JSONArray()
            .put("فحص Android للشبكة لا يثبت أن كل تطبيق يستطيع فتح كل موقع.")
            .put("لن تتم مقارنة التغييرات بإصدار سليم إلا عند توفر بصمة مرجعية موثقة.")
            .put("التقرير لا يغيّر أي إعداد ولا يشغّل أو يوقف أي خدمة."))
        return result
    }

    @Synchronized
    fun metric(context: Context, name: String, delta: Long = 1L) {
        try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val metrics = try { JSONObject(prefs.getString(KEY_METRICS, "{}")) } catch (_: Exception) { JSONObject() }
            metrics.put(name.take(80), metrics.optLong(name.take(80), 0L) + delta)
            prefs.edit().putString(KEY_METRICS, metrics.toString()).apply()
        } catch (_: Exception) { }
    }

    fun export(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val events = try { JSONArray(prefs.getString(KEY_EVENTS, "[]")) } catch (_: Exception) { JSONArray() }
        return JSONObject().put("format", "clicknoor-diagnostics-v3")
            .put("exportedAt", System.currentTimeMillis())
            .put("diagnosis", diagnose(context))
            .put("eventCount", events.length()).put("events", events).toString(2)
    }

    fun recent(context: Context, count: Int = 80): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val events = try { JSONArray(prefs.getString(KEY_EVENTS, "[]")) } catch (_: Exception) { JSONArray() }
        val start = (events.length() - count.coerceIn(1, MAX_EVENTS)).coerceAtLeast(0)
        val out = JSONArray()
        for (i in start until events.length()) out.put(events.get(i))
        return out.toString(2)
    }

    fun count(context: Context): Int {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return try { JSONArray(prefs.getString(KEY_EVENTS, "[]")).length() } catch (_: Exception) { 0 }
    }

    /** Permanently clears the complete event journal. Does not append a "cleared" event. */
    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_EVENTS).remove(KEY_METRICS).remove(KEY_VISUAL_TESTS).remove(KEY_ACTIVE_VISUAL_TEST).commit()
    }
}