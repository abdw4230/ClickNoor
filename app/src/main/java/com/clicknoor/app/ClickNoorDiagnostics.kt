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
            .put("diagnosticSchema", 2)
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
            .put("stateConsistent", enabled == running && lastError.isNullOrBlank()))
        val issues = JSONArray()
        if (enabled != running) issues.put("الحجب: حالة التشغيل لا تطابق مفتاح التفعيل")
        if (running && !lastError.isNullOrBlank()) issues.put("الحجب: توجد رسالة خطأ رغم أن حالة التشغيل مسجلة كفعالة")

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
        for (i in 0 until events.length()) {
            val event = events.optJSONObject(i) ?: continue
            val area = event.optString("area", "unknown")
            val action = event.optString("action", "unknown")
            counts.put(area, counts.optInt(area, 0) + 1)
            lastByArea.put(area, JSONObject()
                .put("time", event.optLong("time"))
                .put("action", action)
                .put("detail", event.optString("detail")))
        }
        val metrics = try {
            JSONObject(app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_METRICS, "{}"))
        } catch (_: Exception) { JSONObject() }
        result.put("dnsMetrics", metrics)
        result.put("eventCount", events.length())
            .put("eventCountsByArea", counts)
            .put("lastEventByArea", lastByArea)
        if (events.length() == 0) issues.put("التشخيص: لا توجد أحداث محفوظة")
        if (metrics.optLong("dns_queries_seen", 0L) > 0L &&
            metrics.optLong("dns_forwarded", 0L) + metrics.optLong("dns_blocked", 0L) +
            metrics.optLong("dns_upstream_errors", 0L) < metrics.optLong("dns_queries_seen", 0L)) {
            issues.put("الحجب: توجد طلبات DNS لم تسجل لها نتيجة نهائية")
        }
        if (metrics.optLong("dns_upstream_errors", 0L) > 0L) {
            issues.put("الحجب: فشلت بعض طلبات DNS إلى الخوادم الخارجية؛ راجع سجلات upstream_dns_unavailable")
        }
        result.put("issues", issues)
        result.put("assessment", if (issues.length() == 0) "no_invariant_violation_observed" else "issues_detected")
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
        return JSONObject().put("format", "clicknoor-diagnostics-v2")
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
            .edit().remove(KEY_EVENTS).remove(KEY_METRICS).commit()
    }
}