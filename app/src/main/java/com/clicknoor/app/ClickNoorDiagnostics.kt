package com.clicknoor.app

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** Persistent diagnostics and before/after runtime-change journal. Never record credentials or route contents. */
object ClickNoorDiagnostics {
    private const val PREFS = "clicknoor_diagnostics"
    private const val KEY_EVENTS = "events"
    private const val KEY_LAST_SNAPSHOT = "last_runtime_snapshot"
    private const val KEY_SNAPSHOT_HISTORY = "runtime_snapshot_history"
    private const val MAX_EVENTS = 2000
    private const val MAX_DETAIL = 240
    private val observedStores = ConcurrentHashMap.newKeySet<String>()
    // Android keeps preference listeners weakly; retain them or change monitoring silently stops.
    private val preferenceListeners = ConcurrentHashMap<String, SharedPreferences.OnSharedPreferenceChangeListener>()
    private val lastValues = ConcurrentHashMap<String, String>()
    @Volatile private var crashHandlerInstalled = false
    private val trackedStores = listOf(
        "clicknoor_ai_learning", "clicknoor_ai_library", "clicknoor_recording",
        "clicknoor_runtime", "clicknoor_account", "clicknoor_run_history",
        "clicknoor_ai_issues", "clicknoor_build_notices", "clicknoor_chat", "clicknoor_ai"
    )

    /** Call at the earliest app entry point and when the accessibility service connects. */
    @Synchronized
    fun initialize(context: Context, component: String) {
        val app = context.applicationContext
        installCrashHandler(app)
        trackedStores.forEach { observePreferences(app, it) }
        log(app, "lifecycle", "diagnostics_initialized", "component=$component")
        captureRuntimeSnapshot(app, component)
    }

    private fun installCrashHandler(context: Context) {
        if (crashHandlerInstalled) return
        synchronized(this) {
            if (crashHandlerInstalled) return
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                try {
                    val stack = error.stackTrace.take(8).joinToString(" <- ") {
                        it.className.substringAfterLast('.') + "." + it.methodName
                    }
                    val messageHash = sha256(error.message.orEmpty())
                    log(context, "crash", "uncaught_exception",
                        "thread=${thread.name.take(32)}; type=${error.javaClass.name}; messageHash=$messageHash; stack=$stack")
                } catch (_: Exception) { }
                try { previous?.uncaughtException(thread, error) } catch (_: Exception) { }
            }
            crashHandlerInstalled = true
        }
    }

    private fun observePreferences(context: Context, store: String) {
        if (!observedStores.add(store)) return
        val prefs = context.getSharedPreferences(store, Context.MODE_PRIVATE)
        prefs.all.forEach { (key, value) ->
            if (isSafeKey(key)) lastValues["$store:$key"] = compactValue(value)
        }
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { changed, key ->
            if (key.isNullOrBlank() || !isSafeKey(key)) return@OnSharedPreferenceChangeListener
            try {
                val id = "$store:$key"
                val after = compactValue(changed.all[key])
                val before = lastValues.put(id, after) ?: "<غير متاح قبل بدء المراقبة>"
                if (before != after) log(context, "change", "preference_changed",
                    "store=$store; key=$key; before=$before; after=$after")
            } catch (_: Exception) { }
        }
        preferenceListeners[store] = listener
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    private fun sanitizeDetail(value: String, area: String = "", action: String = ""): String {
        var safe = value
        safe = safe.replace(Regex("(?i)https?://\\S+"), "<url-redacted>")
        safe = safe.replace(Regex("[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}", RegexOption.IGNORE_CASE), "<email-redacted>")
        safe = safe.replace(Regex("(?i)(token|password|secret|authorization|cookie)=?[^; ,]+")) { match -> match.groupValues[1] + "=<redacted>" }
        safe = safe.replace(Regex("\\b\\d{7,}\\b"), "<long-number>")
        val limit = if (area == "ad_filter" && action == "dns_filter_activity") 1200 else MAX_DETAIL
        return safe.replace(Regex("[\\r\\n\\t]"), " ").take(limit)
    }

    private fun isSafeKey(key: String): Boolean {
        val k = key.lowercase()
        return listOf("token", "password", "secret", "auth", "cookie", "messagebody",
            "steps", "paths", "history", "chat", "proof", "payment", "messagebody").none { it in k }
    }

    private fun compactValue(value: Any?): String {
        if (value == null) return "<null>"
        // Only expose primitive switch/counter values. Strings may contain identifiers,
        // URLs, route labels, or other user-authored/private data.
        return when (value) {
            is Boolean -> value.toString()
            is Int, is Long, is Float, is Double -> value.toString().take(32)
            is Set<*> -> "<set:${value.size}:sha256=${sha256(value.joinToString("|"))}>"
            else -> {
                val raw = value.toString()
                "<value:${raw.length}:sha256=${sha256(raw)}>"
            }
        }
    }

    private fun sha256(value: String): String = try {
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
            .take(8).joinToString("") { "%02x".format(it) }
    } catch (_: Exception) { "unavailable" }

    private fun isAccessibilityEnabled(context: Context): Boolean = try {
        val enabled = android.provider.Settings.Secure.getString(
            context.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        enabled.split(':').any { it.contains(context.packageName, ignoreCase = true) }
    } catch (_: Exception) { false }

    /** Compare build/device/permission/network state with the previous launch. */
    private fun captureRuntimeSnapshot(context: Context, component: String) {
        try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            val versionCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val active = cm?.activeNetwork
            val caps = if (active != null) cm?.getNetworkCapabilities(active) else null
            val schema = JSONArray()
            trackedStores.sorted().forEach { store ->
                val keys = context.getSharedPreferences(store, Context.MODE_PRIVATE).all.keys
                    .filter { isSafeKey(it) }.sorted()
                schema.put(JSONObject().put("store", store).put("keys", JSONArray(keys)))
            }
            val schemaFingerprint = sha256(schema.toString())
            val snapshot = JSONObject()
                .put("versionCode", versionCode).put("versionName", info.versionName.orEmpty())
                .put("package", context.packageName).put("sdk", Build.VERSION.SDK_INT)
                .put("device", Build.MANUFACTURER + "/" + Build.MODEL)
                .put("adminBuildId", BuildConfig.ADMIN_BUILD_ID)
                .put("schemaFingerprint", schemaFingerprint)
                .put("overlayPermission", if (Build.VERSION.SDK_INT >= 23) android.provider.Settings.canDrawOverlays(context) else true)
                .put("accessibilityEnabled", isAccessibilityEnabled(context))
                .put("networkAvailable", active != null)
                .put("networkInternet", caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true)
                .put("networkValidated", caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true)
                .put("vpnTransport", caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true)
                .put("meteredNetwork", cm?.isActiveNetworkMetered == true)
            val diag = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val oldRaw = diag.getString(KEY_LAST_SNAPSHOT, null)
            val old = if (!oldRaw.isNullOrBlank()) try { JSONObject(oldRaw) } catch (_: Exception) { JSONObject() } else null
            if (old == null) {
                log(context, "build_compare", "baseline_created", "أُنشئت بصمة أول تشغيل؛ لا توجد نسخة سابقة للمقارنة.")
            } else {
                val identityChanged = old.optLong("versionCode", -1L) != versionCode ||
                    old.optString("adminBuildId") != BuildConfig.ADMIN_BUILD_ID ||
                    old.optString("schemaFingerprint") != schemaFingerprint
                val keys = old.keys().asSequence().toSet() + snapshot.keys().asSequence().toSet()
                keys.sorted().forEach { key ->
                    val before = old.opt(key)?.toString() ?: "<غير مسجل>"
                    val after = snapshot.opt(key)?.toString() ?: "<غير موجود>"
                    if (before != after) log(context, "build_compare", "runtime_snapshot_changed",
                        "field=$key; before=$before; after=$after")
                }
                if (identityChanged) {
                    diag.edit().putString("previous_build_snapshot", old.toString()).commit()
                    log(context, "build_compare", "build_transition_detected",
                        "oldBuild=${old.optString("adminBuildId")}; newBuild=${BuildConfig.ADMIN_BUILD_ID}; oldVersion=${old.optLong("versionCode")}; newVersion=$versionCode; schemaChanged=${old.optString("schemaFingerprint") != schemaFingerprint}")
                }
            }
            if (old == null || old.toString() != snapshot.toString()) {
                val history = try { JSONArray(diag.getString(KEY_SNAPSHOT_HISTORY, "[]")) } catch (_: Exception) { JSONArray() }
                val next = JSONArray()
                for (i in (history.length() - 19).coerceAtLeast(0) until history.length()) next.put(history.get(i))
                next.put(JSONObject(snapshot.toString()).put("capturedAt", System.currentTimeMillis()).put("component", component.take(48)))
                diag.edit().putString(KEY_SNAPSHOT_HISTORY, next.toString()).commit()
            }
            diag.edit().putString(KEY_LAST_SNAPSHOT, snapshot.toString()).commit()
            log(context, "build_compare", "runtime_snapshot_captured",
                "buildId=${BuildConfig.ADMIN_BUILD_ID}; versionCode=$versionCode; schema=$schemaFingerprint; sdk=${Build.VERSION.SDK_INT}")
        } catch (e: Exception) {
            log(context, "diagnostics", "snapshot_failed", e.javaClass.simpleName + "; messageHash=" + sha256(e.message.orEmpty()))
        }
    }

    @Synchronized
    fun log(context: Context, area: String, action: String, detail: String = "") {
        try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val old = try { JSONArray(prefs.getString(KEY_EVENTS, "[]")) } catch (_: Exception) { JSONArray() }
            val next = JSONArray()
            val start = (old.length() - MAX_EVENTS + 1).coerceAtLeast(0)
            for (i in start until old.length()) next.put(old.get(i))
            next.put(JSONObject().put("time", System.currentTimeMillis())
                .put("area", area.take(40)).put("action", action.take(80))
                .put("detail", sanitizeDetail(detail, area, action)))
            prefs.edit().putString(KEY_EVENTS, next.toString()).commit()
        } catch (_: Exception) { }
    }

    private const val KEY_HEALTH = "feature_health"

    fun operationStarted(context: Context, feature: String, operation: String): Long {
        val id = System.currentTimeMillis()
        log(context, "operation", "operation_started", "feature=" + feature.take(48) + "; operation=" + operation.take(64) + "; id=" + id)
        return id
    }

    fun operationFinished(context: Context, feature: String, operation: String, startedAt: Long, success: Boolean, detail: String = "") {
        val duration = (System.currentTimeMillis() - startedAt).coerceAtLeast(0)
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = "health_" + feature.lowercase().replace(Regex("[^a-z0-9_]+"), "_").take(40)
        val all = try { JSONObject(prefs.getString(KEY_HEALTH, "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
        val state = all.optJSONObject(key) ?: JSONObject()
        state.put("lastAt", System.currentTimeMillis()).put("lastStatus", if (success) "success" else "failure")
            .put("lastDurationMs", duration).put("successes", state.optInt("successes") + if (success) 1 else 0)
            .put("failures", state.optInt("failures") + if (success) 0 else 1)
        all.put(key, state)
        prefs.edit().putString(KEY_HEALTH, all.toString()).commit()
        log(context, "operation", if (success) "operation_succeeded" else "operation_failed",
            "feature=" + feature + "; operation=" + operation + "; durationMs=" + duration + "; detail=" + detail.take(120))
        if (!success) analyzeAndRecord(context, "operation_failed", "feature=" + feature + "; operation=" + operation + "; " + detail)
    }

    private fun analyzeAndRecord(context: Context, failureAction: String, detail: String) {
        try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val events = try { JSONArray(prefs.getString(KEY_EVENTS, "[]")) } catch (_: Exception) { JSONArray() }
            val now = System.currentTimeMillis()
            val candidates = JSONArray()
            var repeated = 0
            for (i in 0 until events.length()) {
                val e = events.optJSONObject(i) ?: continue
                if (now - e.optLong("time", now) !in 0..1800000L) continue
                val action = e.optString("action")
                if (action == failureAction || action.contains("failed", true) || action.contains("exception", true)) repeated++
                if (e.optString("area") == "change" || action == "runtime_snapshot_changed") {
                    candidates.put(JSONObject().put("time", e.optLong("time")).put("area", e.optString("area"))
                        .put("action", action).put("detail", e.optString("detail")))
                }
            }
            val assessment = when {
                candidates.length() > 0 && repeated >= 3 -> "مرشح قوي: تغيير قريب مع تكرار الفشل"
                candidates.length() > 0 -> "ارتباط زمني محتمل: يحتاج اختبارًا تأكيديًا"
                repeated >= 3 -> "فشل متكرر: لا يوجد تغيير مسجل يفسره بعد"
                else -> "دليل غير كافٍ: يلزم مزيد من القياسات"
            }
            val incident = JSONObject().put("time", now).put("failure", failureAction).put("detail", sanitizeDetail(detail))
                .put("recentFailureEvents", repeated).put("candidateChanges", candidates)
                .put("assessment", assessment).put("causalityProven", false)
            val old = try { JSONArray(prefs.getString("incidents", "[]")) } catch (_: Exception) { JSONArray() }
            val out = JSONArray()
            for (i in (old.length() - 49).coerceAtLeast(0) until old.length()) out.put(old.get(i))
            out.put(incident)
            prefs.edit().putString("incidents", out.toString()).commit()
            log(context, "analysis", "incident_assessed", "assessment=" + assessment + "; candidates=" + candidates.length() + "; repeated=" + repeated)
        } catch (_: Exception) { }
    }

    fun analysis(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val health = try { JSONObject(prefs.getString(KEY_HEALTH, "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
        val incidents = try { JSONArray(prefs.getString("incidents", "[]")) } catch (_: Exception) { JSONArray() }
        val currentSnapshot = try { JSONObject(prefs.getString(KEY_LAST_SNAPSHOT, "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
        val previousSnapshot = try { JSONObject(prefs.getString("previous_build_snapshot", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
        val snapshotHistory = try { JSONArray(prefs.getString(KEY_SNAPSHOT_HISTORY, "[]").orEmpty()) } catch (_: Exception) { JSONArray() }
        return JSONObject().put("format", "clicknoor-diagnostic-analysis-v2").put("health", health)
            .put("incidents", incidents).put("currentSnapshot", currentSnapshot)
            .put("previousBuildSnapshot", previousSnapshot).put("snapshotHistory", snapshotHistory)
            .put("note", "الارتباط الزمني لا يثبت السببية. لا تُحذف التغييرات السليمة تلقائيًا؛ يلزم إعادة اختبار الوظيفة المتأثرة.").toString(2)
    }
    fun export(context: Context): String {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val events = try { JSONArray(prefs.getString(KEY_EVENTS, "[]")) } catch (_: Exception) { JSONArray() }
        val packageInfo = try { app.packageManager.getPackageInfo(app.packageName, 0) } catch (_: Exception) { null }
        val versionCode = if (packageInfo != null) {
            if (Build.VERSION.SDK_INT >= 28) packageInfo.longVersionCode
            else @Suppress("DEPRECATION") packageInfo.versionCode.toLong()
        } else -1L
        return JSONObject().put("format", "clicknoor-diagnostics-v2")
            .put("exportedAt", System.currentTimeMillis())
            .put("buildId", BuildConfig.ADMIN_BUILD_ID)
            .put("adminBuildId", BuildConfig.ADMIN_BUILD_ID)
            .put("versionCode", versionCode)
            .put("versionName", packageInfo?.versionName.orEmpty())
            .put("package", app.packageName)
            .put("eventCount", events.length())
            .put("events", events).toString(2)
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

    /** Clear only the event journal, not the previous-launch baseline. */
    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_EVENTS).commit()
    }
}