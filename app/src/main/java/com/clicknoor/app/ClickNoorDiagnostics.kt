package com.clicknoor.app

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.Process
import android.os.SystemClock
import android.os.StatFs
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
    private const val KEY_VISUAL_TESTS = "visual_ad_tests"
    private const val KEY_ACTIVE_VISUAL_TEST = "active_visual_ad_test"
    private const val KEY_ACTIVE_AUTO_AD_COMPARISON = "active_automatic_ad_comparison"
    private const val KEY_LAST_AUTO_AD_COMPARISON = "last_automatic_ad_comparison"
    private const val KEY_AUTO_AD_COMPARISON_HISTORY = "automatic_ad_comparison_history"
    private const val KEY_POST_FILTER_AD_EVENTS = "post_filter_ad_events"
    private val observedStores = ConcurrentHashMap.newKeySet<String>()
    // Android keeps preference listeners weakly; retain them or change monitoring silently stops.
    private val preferenceListeners = ConcurrentHashMap<String, SharedPreferences.OnSharedPreferenceChangeListener>()
    private val lastValues = ConcurrentHashMap<String, String>()
    @Volatile private var crashHandlerInstalled = false
    @Volatile private var lifecycleCallbacksRegistered = false
    @Volatile private var componentCallbacksRegistered = false
    private val resumedActivities = ConcurrentHashMap<String, Long>()
    @Volatile private var sessionStartedAt = 0L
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
        registerGlobalLifecycleDiagnostics(app)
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
                    val chain = JSONArray()
                    var cause: Throwable? = error
                    var depth = 0
                    while (cause != null && depth < 4) {
                        val frames = cause.stackTrace.take(12).joinToString(" <- ") {
                            "${it.className}.${it.methodName}(${it.fileName ?: "?"}:${it.lineNumber})"
                        }
                        chain.put(JSONObject().put("type", cause.javaClass.name)
                            .put("messageHash", sha256(cause.message.orEmpty())).put("stack", frames))
                        cause = cause.cause
                        depth++
                    }
                    val mem = runtimeHealth(context)
                    log(context, "crash", "uncaught_exception",
                        "thread=${thread.name.take(48)}; mainThread=${thread === android.os.Looper.getMainLooper().thread}; chain=${chain}; runtime=${mem}")
                } catch (_: Exception) { }
                try { previous?.uncaughtException(thread, error) } catch (_: Exception) { }
            }
            crashHandlerInstalled = true
        }
    }

    private fun registerGlobalLifecycleDiagnostics(context: Context) {
        val app = context.applicationContext as? Application ?: return
        if (!lifecycleCallbacksRegistered) synchronized(this) {
            if (!lifecycleCallbacksRegistered) {
                app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
                    override fun onActivityCreated(activity: Activity, state: Bundle?) {
                        log(app, "lifecycle", "activity_created", "activity=${activity.javaClass.name}; restored=${state != null}")
                    }
                    override fun onActivityStarted(activity: Activity) {
                        log(app, "lifecycle", "activity_started", "activity=${activity.javaClass.name}")
                    }
                    override fun onActivityResumed(activity: Activity) {
                        val key = activity.javaClass.name
                        resumedActivities[key] = SystemClock.elapsedRealtime()
                        if (sessionStartedAt == 0L) sessionStartedAt = System.currentTimeMillis()
                        log(app, "lifecycle", "activity_resumed", "activity=$key; runtime=${runtimeHealth(app)}")
                    }
                    override fun onActivityPaused(activity: Activity) {
                        val key = activity.javaClass.name
                        val started = resumedActivities.remove(key)
                        val duration = if (started != null) (SystemClock.elapsedRealtime() - started).coerceAtLeast(0) else -1L
                        log(app, "lifecycle", "activity_paused", "activity=$key; visibleDurationMs=$duration")
                    }
                    override fun onActivityStopped(activity: Activity) {
                        log(app, "lifecycle", "activity_stopped", "activity=${activity.javaClass.name}; changingConfig=${activity.isChangingConfigurations}")
                    }
                    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {
                        log(app, "lifecycle", "activity_state_saved", "activity=${activity.javaClass.name}; keys=${outState.keySet().size}")
                    }
                    override fun onActivityDestroyed(activity: Activity) {
                        log(app, "lifecycle", "activity_destroyed", "activity=${activity.javaClass.name}; finishing=${activity.isFinishing}")
                    }
                })
                lifecycleCallbacksRegistered = true
                log(app, "diagnostics", "global_lifecycle_monitor_registered")
            }
        }
        if (!componentCallbacksRegistered) synchronized(this) {
            if (!componentCallbacksRegistered) {
                app.registerComponentCallbacks(object : ComponentCallbacks2 {
                    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
                        log(app, "system", "configuration_changed", "orientation=${newConfig.orientation}; densityDpi=${newConfig.densityDpi}; fontScale=${newConfig.fontScale}")
                    }
                    override fun onLowMemory() {
                        log(app, "system", "low_memory_callback", "runtime=${runtimeHealth(app)}")
                    }
                    override fun onTrimMemory(level: Int) {
                        log(app, "system", "trim_memory", "level=$level; runtime=${runtimeHealth(app)}")
                    }
                })
                componentCallbacksRegistered = true
                log(app, "diagnostics", "system_memory_monitor_registered")
            }
        }
    }

    private fun runtimeHealth(context: Context): String {
        return try {
            val runtime = Runtime.getRuntime()
            val stat = StatFs(context.filesDir.absolutePath)
            val pss = Debug.MemoryInfo()
            Debug.getMemoryInfo(pss)
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            JSONObject()
                .put("pid", Process.myPid())
                .put("threadCount", Thread.activeCount())
                .put("heapUsedMb", ((runtime.totalMemory() - runtime.freeMemory()) / 1048576L))
                .put("heapMaxMb", runtime.maxMemory() / 1048576L)
                .put("pssKb", pss.totalPss)
                .put("freeDataMb", (stat.availableBlocksLong * stat.blockSizeLong) / 1048576L)
                .put("lowRamDevice", am?.isLowRamDevice ?: false)
                .put("sdk", Build.VERSION.SDK_INT)
                .toString()
        } catch (e: Exception) {
            "unavailable:${e.javaClass.simpleName}"
        }
    }

    /** Record a caught exception at its actual feature boundary without logging user data. */
    fun recordException(context: Context, area: String, action: String, error: Throwable, detail: String = "") {
        try {
            val frames = error.stackTrace.take(16).joinToString(" <- ") {
                "${it.className}.${it.methodName}(${it.fileName ?: "?"}:${it.lineNumber})"
            }
            val causes = generateSequence(error.cause) { it.cause }.take(3)
                .joinToString(" -> ") { it.javaClass.name + ":" + sha256(it.message.orEmpty()) }
            log(context, area, action,
                "type=${error.javaClass.name}; messageHash=${sha256(error.message.orEmpty())}; causes=$causes; stack=$frames; detail=${detail.take(100)}")
            analyzeAndRecord(context, action, "type=${error.javaClass.name}; stack=$frames; detail=$detail")
        } catch (_: Exception) { }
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
        val limit = when {
            area == "ad_filter" && action == "dns_filter_activity" -> 5000
            area == "ad_filter" && action == "dns_filter_self_test" -> 1400
            else -> MAX_DETAIL
        }
        val diagnosticLimit = when {
            area == "ad_ui_auto" -> 900
            area == "ad_source" -> 1800
            area == "crash" || action.contains("exception", true) -> 6000
            area == "lifecycle" && action == "activity_resumed" -> 1200
            area == "system" -> 1000
            else -> limit
        }
        return safe.replace(Regex("[\\r\\n\\t]"), " ").take(diagnosticLimit)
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
    /** Produces a deterministic, evidence-linked first diagnosis from the latest DNS/network probes. */
    private fun buildInstantDiagnosis(events: JSONArray): JSONObject {
        fun latest(area: String, action: String): JSONObject? {
            for (i in events.length() - 1 downTo 0) {
                val e = events.optJSONObject(i) ?: continue
                if (e.optString("area") == area && e.optString("action") == action) return e
            }
            return null
        }
        fun fields(event: JSONObject?): Map<String, String> {
            val detail = event?.optString("detail").orEmpty()
            return detail.split(';').mapNotNull { part ->
                val p = part.trim()
                val at = p.indexOf('=')
                if (at <= 0) null else p.substring(0, at).trim() to p.substring(at + 1).trim()
            }.toMap()
        }
        fun num(map: Map<String, String>, key: String) = map[key]?.toLongOrNull() ?: 0L
        fun yes(map: Map<String, String>, key: String) = map[key].equals("true", true)
        val started = latest("dns_filter", "tunnel_started")
        val startedAt = started?.optLong("time") ?: Long.MIN_VALUE
        fun latestForCurrentTunnel(area: String, action: String): JSONObject? {
            val event = latest(area, action) ?: return null
            return event.takeIf { it.optLong("time") >= startedAt }
        }
        val self = latestForCurrentTunnel("ad_filter", "dns_filter_self_test")
        val activity = latestForCurrentTunnel("ad_filter", "dns_filter_activity")
        val net = latestForCurrentTunnel("network", "connectivity_measurement")
        val startFail = latest("dns_filter", "tunnel_start_failed")
            ?.takeIf { it.optLong("time") > startedAt }
        val sf = fields(self); val af = fields(activity); val nf = fields(net)
        val evidence = JSONArray()
        var code: String
        var title: String
        var confidence: String
        var next: String
        when {
            startFail != null -> {
                code = if (startFail.optString("detail").contains("consent", true)) "VPN_PERMISSION_OR_ESTABLISH_FAILED" else "VPN_TUNNEL_ESTABLISH_FAILED"
                title = "تعذر إنشاء نفق VPN"
                confidence = "high"
                evidence.put(startFail.optString("detail"))
                next = "راجع سبب tunnel_start_failed؛ تحقق من موافقة VPN ثم نتيجة Builder.establish قبل اختبار DNS."
            }
            started == null -> {
                code = "VPN_TUNNEL_NOT_CONFIRMED"
                title = "لا يوجد دليل مسجل على بدء نفق الحجب"
                confidence = "medium"
                next = "شغّل الحماية مرة واحدة ثم صدّر التقرير بعد ظهور حدث tunnel_started أو tunnel_start_failed."
            }
            self == null && activity == null -> {
                code = "DNS_PROBE_NOT_RUN"
                title = "النفق بدأ لكن اختبار DNS لم يسجل نتيجة"
                confidence = "medium"
                evidence.put("tunnel_started")
                next = "انتظر اكتمال اختبار DNS ثم صدّر التقرير؛ لا يمكن تحديد مسار DNS قبل تسجيل الاختبار."
            }
            num(af, "tunPacketsRead") > 0L && num(af, "tunUdp53Packets") == 0L && num(af, "dnsPacketsReceived") == 0L -> {
                code = "NO_DNS_UDP53_REACHED_TUN"
                title = "حزم DNS على المنفذ 53 لم تصل إلى معالج الحجب"
                confidence = "high"
                evidence.put("tunPacketsRead=${af["tunPacketsRead"]}")
                evidence.put("tunUdp53Packets=0")
                evidence.put("dnsPacketsReceived=0")
                if (num(af, "tunIpv6Packets") > 0) evidence.put("tunIpv6Packets=${af["tunIpv6Packets"]}")
                if (num(af, "tunIpv6Udp53Packets") == 0L && num(af, "tunIpv6Packets") > 0) {
                    next = "افحص توجيه DNS عبر IPv6 ووجهة DNS التي يعلنها Android؛ الحزم المرصودة ليست DNS/UDP 53، فلا تغيّر قائمة الحظر أو upstream الآن."
                } else {
                    next = "افحص عنوان DNS الذي يرسله Android، وقواعد VPN routes، وتصنيف UDP/53 قبل تعديل محلل أسماء النطاقات."
                }
            }
            num(af, "tunUdp53Packets") > 0L && num(af, "dnsPacketsReceived") == 0L -> {
                code = "DNS_PACKET_PARSER_REJECTED"
                title = "وصلت حزم UDP/53 إلى النفق لكن محلل DNS لم يسجلها"
                confidence = "high"
                evidence.put("tunUdp53Packets=${af["tunUdp53Packets"]}")
                evidence.put("dnsPacketsReceived=0")
                evidence.put("tunMalformedPackets=${af["tunMalformedPackets"] ?: "not_reported"}")
                next = "افحص طول IPv4/IHL وUDP length ووجهة الحزمة وDNS question parsing داخل handleDnsPacket."
            }
            self != null && !yes(sf, "systemResolverBlockedTest") &&
                num(sf, "blockedDnsPacketDelta") > 0L &&
                num(sf, "blockedMatchDelta") > 0L &&
                num(sf, "blockedReplyBuiltDelta") > 0L &&
                num(sf, "blockedReplyWriteDelta") == 0L -> {
                code = "BLOCKED_DNS_REPLY_WRITE_NOT_OBSERVED"
                title = "تم حجب نطاق الاختبار وبناء الرد لكن لم يُسجل تسليمه إلى TUN"
                confidence = "medium"
                evidence.put("blockedDnsPacketDelta=${sf["blockedDnsPacketDelta"]}")
                evidence.put("blockedMatchDelta=${sf["blockedMatchDelta"]}")
                evidence.put("blockedReplyBuiltDelta=${sf["blockedReplyBuiltDelta"]}")
                evidence.put("blockedReplyWriteDelta=${sf["blockedReplyWriteDelta"]}")
                next = "انتظر اكتمال تسجيل كتابة الرد الخاص باسم الاختبار نفسه؛ إذا بقي العداد صفراً افحص حلقة packetLoop وكتابة FileOutputStream وربط اسم الاستعلام بالرد."
            }
            self != null && !yes(sf, "systemResolverBlockedTest") && num(sf, "blockedDnsPacketDelta") > 0L && num(sf, "blockedMatchDelta") == 0L -> {
                code = "BLOCKLIST_MATCH_OR_NAME_PARSE_FAILED"
                title = "وصل استعلام الاختبار لكن لم يطابق قاعدة الحظر"
                confidence = "high"
                evidence.put("blockedDnsPacketDelta=${sf["blockedDnsPacketDelta"]}")
                evidence.put("blockedMatchDelta=${sf["blockedMatchDelta"]}")
                next = "افحص استخراج اسم النطاق وتطبيعه ومطابقة suffix في isBlocked؛ لا تتهم مسار VPN."
            }
            self != null && !yes(sf, "systemResolverAllowedTest") &&
                (sf["allowedDnsPacketDelta"]?.toLongOrNull() ?: 0L) > 0L &&
                (sf["allowedForwardFailureDelta"]?.toLongOrNull() ?: 0L) > 0L -> {
                code = "ALLOWED_DNS_FORWARDING_FAILED"
                title = "فشل تحويل استعلام DNS مسموح خلال فترة الاختبار نفسها"
                confidence = "high"
                evidence.put("allowedDnsPacketDelta=${sf["allowedDnsPacketDelta"]}")
                evidence.put("allowedForwardFailureDelta=${sf["allowedForwardFailureDelta"]}")
                evidence.put("allowedLookupError=${sf["allowedLookupError"] ?: "unknown"}")
                next = "افحص protect(socket) وإرسال UDP والمهلة وصحة رد الخادم؛ الحكم مبني على عدادات نافذة الاختبار نفسها."
            }
            self != null && !yes(sf, "systemResolverAllowedTest") &&
                num(sf, "allowedDnsPacketDelta") > 0L &&
                num(sf, "allowedUpstreamValidatedReplyDelta") == 0L &&
                num(sf, "allowedForwardFailureDelta") == 0L -> {
                code = "ALLOWED_DNS_UPSTREAM_REPLY_NOT_OBSERVED"
                title = "وصل استعلام الاختبار المسموح لكن لم يصل رد upstream مطابق له"
                confidence = "high"
                evidence.put("allowedTestHost=${sf["allowedTestHost"] ?: "unknown"}")
                evidence.put("allowedDnsPacketDelta=${sf["allowedDnsPacketDelta"] ?: "0"}")
                evidence.put("allowedLookupError=${sf["allowedLookupError"] ?: "unknown"}")
                next = "راجع نتيجة upstream الخاصة باسم الاختبار نفسه؛ افحص مهلة UDP والرد غير المطابق وDNS Private/Cache. لا تستخدم عدادات حركة التطبيقات العامة لإثبات نجاح هذا الاختبار."
            }
            self != null && !yes(sf, "systemResolverAllowedTest") &&
                (sf["allowedDnsPacketDelta"]?.toLongOrNull() ?: 0L) > 0L &&
                (sf["allowedUpstreamValidatedReplyDelta"]?.toLongOrNull() ?: 0L) > 0L &&
                (sf["allowedReplyWriteDelta"]?.toLongOrNull() ?: 0L) == 0L -> {
                code = "ALLOWED_DNS_REPLY_WRITE_FAILED"
                title = "رد DNS المسموح وصل من upstream لكنه لم يُكتب إلى TUN"
                confidence = "high"
                evidence.put("allowedUpstreamValidatedReplyDelta=${sf["allowedUpstreamValidatedReplyDelta"]}")
                evidence.put("allowedReplyWriteDelta=${sf["allowedReplyWriteDelta"]}")
                next = "افحص FileOutputStream وكتابة رد TUN؛ لا تصف الحالة بأنها فشل upstream."
            }
            self != null && sf.containsKey("systemResolverAllowedTest") &&
                !yes(sf, "systemResolverAllowedTest") &&
                (sf["allowedDnsPacketDelta"] == null || sf["allowedDnsPacketDelta"] == "unknown") -> {
                code = "ALLOWED_DNS_TEST_INCONCLUSIVE"
                title = "اختبار DNS المسموح غير حاسم؛ لا توجد عدادات اختبار كافية"
                confidence = "low"
                evidence.put("allowedLookupError=${sf["allowedLookupError"] ?: "unknown"}")
                evidence.put("allowedDnsPacketDelta=${sf["allowedDnsPacketDelta"] ?: "unknown"}")
                evidence.put("dnsForwardFailures=${af["dnsForwardFailures"] ?: "not_reported"}")
                next = "لا تصنّف الحالة كفشل تحويل. أعد الاختبار باسم نطاق فريد لتجنب DNS cache، وسجّل عدادات الطلب والرد والكتابة الخاصة بفترة الاختبار."
            }
            self != null && sf.containsKey("systemResolverAllowedTest") &&
                !yes(sf, "systemResolverAllowedTest") &&
                num(sf, "allowedDnsPacketDelta") == 0L &&
                num(af, "dnsForwardFailures") == 0L -> {
                code = "ALLOWED_DNS_TEST_NOT_OBSERVED"
                title = "لم يُرصد طلب اختبار DNS المسموح داخل النفق"
                confidence = "medium"
                evidence.put("allowedLookupError=${sf["allowedLookupError"] ?: "not_reported"}")
                evidence.put("allowedDnsPacketDelta=0")
                evidence.put("dnsForwardFailures=0")
                next = "تحقق من DNS cache أو Private DNS أو أن الاستعلام لم يمر عبر VPN؛ استخدم اسم اختبار فريداً ولا تعتبر ذلك فشلاً في forwardDns."
            }
            self != null && yes(sf, "systemResolverBlockedTest") && !yes(sf, "httpsConnectivityTest") -> {
                code = "DNS_BLOCKING_OK_HTTPS_FAILED"
                title = "اختبار الحجب نجح لكن اتصال HTTPS فشل"
                confidence = "high"
                evidence.put("systemResolverBlockedTest=true")
                evidence.put("httpsResponseCode=${sf["httpsResponseCode"] ?: "unknown"}")
                next = "افحص اتصال HTTPS/TLS والاتصال العام بشكل مستقل؛ لا تصنّف فشل HTTPS كفشل DNS."
            }
            self != null && yes(sf, "systemResolverBlockedTest") && yes(sf, "systemResolverAllowedTest") && yes(sf, "httpsConnectivityTest") -> {
                code = "DNS_FILTER_PATH_VERIFIED"
                title = "مسار DNS للحجب والطلبات المسموحة وHTTPS اجتاز الاختبارات"
                confidence = "high"
                evidence.put("systemResolverBlockedTest=true")
                evidence.put("systemResolverAllowedTest=true")
                evidence.put("httpsConnectivityTest=true")
                next = "اختبر تطبيقًا فعليًا يعرض إعلانًا؛ نجاح الاختبار لا يثبت أن كل التطبيقات تستخدم DNS النظام أو أنها لا تستخدم DoH/DoT."
            }
            else -> {
                code = "INSUFFICIENT_OR_CONFLICTING_EVIDENCE"
                title = "الأدلة الحالية لا تكفي لتحديد السبب بدقة"
                confidence = "low"
                evidence.put("selfTestPresent=${self != null}")
                evidence.put("tunActivityPresent=${activity != null}")
                evidence.put("tunPacketsRead=${af["tunPacketsRead"] ?: "unknown"}")
                evidence.put("dnsPacketsReceived=${af["dnsPacketsReceived"] ?: "unknown"}")
                next = "أعد اختبارًا واحدًا بعد تشغيل النفق، واتركه حتى ينتهي؛ يلزم تسجيل نتيجة system resolver مع عدادات TUN في نفس الفترة."
            }
        }
        val out = JSONObject().put("code", code).put("title", title)
            .put("confidence", confidence).put("evidence", evidence).put("nextAction", next)
            .put("causalityClaimed", false)
        if (self != null) out.put("selfTestAt", self.optLong("time"))
        if (activity != null) out.put("tunActivityAt", activity.optLong("time"))
        if (net != null) out.put("networkSnapshotAt", net.optLong("time"))
        if (net != null) {
            out.put("networkContext", JSONObject().put("phase", nf["phase"] ?: "")
                .put("transport", nf["transport"] ?: "")
                .put("validated", nf["validated"] ?: "")
                .put("httpsProbe", nf["probe"] ?: ""))
        }
        return out
    }

    /** Explains the last observed DNS pipeline boundary using real TUN/parser/upstream/write counters. */
    private fun buildDnsPipelineDiagnosis(events: JSONArray): JSONObject {
        var latestTunnelStartedAt = 0L
        for (i in events.length() - 1 downTo 0) {
            val e = events.optJSONObject(i) ?: continue
            if (e.optString("area") == "dns_filter" && e.optString("action") == "tunnel_started") {
                latestTunnelStartedAt = e.optLong("time")
                break
            }
        }
        var activity: JSONObject? = null
        for (i in events.length() - 1 downTo 0) {
            val e = events.optJSONObject(i) ?: continue
            if (e.optString("area") == "ad_filter" && e.optString("action") == "dns_filter_activity" &&
                e.optLong("time") >= latestTunnelStartedAt) {
                activity = e
                break
            }
        }
        val detail = activity?.optString("detail").orEmpty()
        val fields = detail.split(';').mapNotNull { part ->
            val p = part.trim(); val at = p.indexOf('=')
            if (at <= 0) null else p.substring(0, at).trim() to p.substring(at + 1).trim()
        }.toMap()
        val stages = linkedMapOf<String, Long>()
        fields["dnsStageCounters"].orEmpty().split(',').forEach { entry ->
            val at = entry.lastIndexOf(':')
            if (at > 0) entry.substring(0, at).trim().takeIf { it.isNotEmpty() }
                ?.let { key -> entry.substring(at + 1).trim().toLongOrNull()?.let { stages[key] = it } }
        }
        fun count(key: String) = stages[key] ?: 0L
        val stageCountersAvailable = fields["dnsStageCounters"]?.isNotBlank() == true && stages.isNotEmpty()
        val ipv4Seen = count("ipv4_dns_udp53_received")
        val ipv6Seen = count("ipv6_dns_udp53_received")
        val parsed = count("ipv4_dns_question_parsed") + count("ipv6_dns_question_parsed")
        val blocked = count("ipv4_domain_block_match") + count("ipv6_domain_block_match")
        val allowed = count("ipv4_domain_allowed") + count("ipv6_domain_allowed")
        val upstreamSent = count("upstream_primary_query_sent") + count("upstream_secondary_query_sent")
        val upstreamReceived = count("upstream_primary_response_received") + count("upstream_secondary_response_received")
        val upstreamTimeouts = count("upstream_primary_timeout") + count("upstream_secondary_timeout")
        val responseReady = count("ipv4_dns_response_ready") + count("ipv6_dns_response_ready")
        val written = count("reply_written_to_tun")
        val tcp443 = fields["tunTcp443Packets"]?.toLongOrNull()
        val tcp853 = fields["tunTcp853Packets"]?.toLongOrNull()
        val udp853 = fields["tunUdp853Packets"]?.toLongOrNull()
        val dnsOtherDestination = fields["tunDnsOtherDestinationPackets"]?.toLongOrNull()
        val ipv6ExtensionPackets = fields["tunIpv6ExtensionHeaderPackets"]?.toLongOrNull()
        val out = JSONObject().put("available", activity != null)
            .put("tunUdp53Packets", fields["tunUdp53Packets"] ?: "unknown")
            .put("dnsPacketsReceived", fields["dnsPacketsReceived"] ?: "unknown")
            .put("ipv4DnsPacketsAccepted", ipv4Seen).put("ipv6DnsPacketsAccepted", ipv6Seen)
            .put("dnsQuestionsParsed", parsed).put("blockedDomainMatches", blocked)
            .put("allowedDomainQueries", allowed).put("upstreamQueriesSent", upstreamSent)
            .put("upstreamResponsesReceived", upstreamReceived).put("upstreamTimeouts", upstreamTimeouts)
            .put("dnsResponsesBuilt", responseReady).put("repliesWrittenToTun", written)
            .put("dnsOtherDestinationPackets", dnsOtherDestination ?: JSONObject.NULL)
            .put("ipv6ExtensionHeaderPackets", ipv6ExtensionPackets ?: JSONObject.NULL)
            .put("encryptedDnsIndicators", JSONObject()
                .put("tcp443Packets", tcp443 ?: JSONObject.NULL)
                .put("tcp853Packets", tcp853 ?: JSONObject.NULL)
                .put("udp853Packets", udp853 ?: JSONObject.NULL)
                .put("dotOrDoqCandidateObserved", ((tcp853 ?: 0L) + (udp853 ?: 0L)) > 0L)
                .put("dohCannotBeConfirmedByPort443Alone", true))
            .put("stageCountersAvailable", stageCountersAvailable)
            .put("stageCounters", JSONObject().apply { stages.forEach { (k, v) -> put(k, v) } })
        val code: String
        val explanation: String
        val fix: String
        when {
            activity == null -> {
                code = "DNS_PIPELINE_NOT_MEASURED"
                explanation = "لا يوجد snapshot لعدادات مسار DNS بعد تشغيل الحجب."
                fix = "شغّل الحجب واتركه 10 ثوانٍ ثم استخدم تطبيقًا يطلب DNS وأعد تصدير التشخيص."
            }
            !stageCountersAvailable -> {
                code = "DNS_PIPELINE_COUNTERS_INCOMPLETE"
                explanation = "سجل نشاط النفق موجود لكن عدادات المراحل التفصيلية غير متاحة؛ لا يمكن استنتاج نجاح التحويل أو الحجب."
                fix = "أعد الاختبار بعد تحديث التسجيل التفصيلي، ولا تصنف القيم المفقودة على أنها أصفار."
            }
            (fields["tunUdp53Packets"]?.toLongOrNull() ?: 0L) == 0L -> {
                code = "DNS_REQUESTS_NOT_REACHING_TUN"
                explanation = "لم تُرصد أي حزمة UDP/53 داخل النفق؛ العطل قبل محلل DNS."
                fix = "افحص DNS servers وVPN routes وPrivate DNS/DoH؛ لا تعدّل قائمة الحظر أو upstream."
            }
            ipv4Seen + ipv6Seen == 0L -> {
                code = "DNS_TUN_PARSER_REJECTED_PACKETS"
                explanation = "رُصد UDP/53 في TUN لكن معالج IPv4/IPv6 لم يقبله كطلب DNS."
                fix = "راجع عدادات ipv4_drop_* وipv6_drop_* ووجهة DNS وطول IP/UDP؛ أول عداد drop غير صفري يحدد شرط الرفض."
            }
            parsed == 0L -> {
                code = "DNS_QUESTION_PARSING_FAILED"
                explanation = "وصل طلب DNS إلى المعالج لكن لم يُستخرج اسم السؤال."
                fix = "راجع dns_question_parse_failed وطول DNS question وترميز labels أو compression."
            }
            allowed > 0L && upstreamReceived == 0L && upstreamSent > 0L -> {
                code = "DNS_UPSTREAM_NO_RESPONSE"
                explanation = "الطلبات المسموحة وصلت إلى upstream لكن لم يسجل أي رد؛ المهلات=$upstreamTimeouts."
                fix = "راجع حماية UDP socket عبر VpnService.protect ثم وصول UDP/53 إلى الخوادم والمهلة؛ لا تغيّر قواعد الحظر."
            }
            allowed > 0L && upstreamSent == 0L -> {
                code = "DNS_UPSTREAM_NOT_SENT"
                explanation = "تم تصنيف أسماء مسموحة لكن لم يسجل إرسال استعلام إلى upstream."
                fix = "راجع upstream_socket_protect_failed وأخطاء إنشاء socket أو حل عنوان الخادم."
            }
            responseReady > written -> {
                code = "DNS_REPLY_NOT_WRITTEN_TO_TUN"
                explanation = "تم تجهيز رد DNS لكن عدد الردود المكتوبة إلى TUN أقل."
                fix = "راجع أخطاء كتابة/flush في packetLoop وملكية FileDescriptor وحالة إغلاق النفق."
            }
            blocked > 0L && responseReady == 0L -> {
                code = "DNS_BLOCK_RESPONSE_NOT_BUILT"
                explanation = "تمت مطابقة نطاق محظور لكن لم يُسجل تجهيز رد الحجب."
                fix = "راجع بناء blockedResponse ثم مسار إنشاء رد IPv4/IPv6."
            }
            else -> {
                code = "DNS_PIPELINE_REACHED_REPLY_STAGE"
                explanation = "وصلت الطلبات إلى مراحل المعالجة والرد؛ لا يظهر حد فشل قاطع. مؤشرات TCP/853 أو UDP/853 قد تتوافق مع DoT/DoQ لكنها ليست إثباتاً، وTCP/443 لا يثبت DoH."
                fix = "إذا التطبيق ما زال يعرض إعلانات، اختبر طلب DNS لتطبيق فعلي وتحقق هل يستخدم DNS النظام أم DoH/DoT أو عناوين ثابتة."
            }
        }
        out.put("code", code).put("explanation", explanation).put("recommendedFix", fix)
            .put("causalityClaimed", false)
        if (activity != null) out.put("measuredAt", activity!!.optLong("time"))
        return out
    }

    /** Honest ad-filter verdict: DNS counters alone never prove that an ad was removed inside a real app. */
    private fun buildAdBlockingVerification(events: JSONArray): JSONObject {
        var activity: JSONObject? = null
        var selfTest: JSONObject? = null
        var latestAppTest: JSONObject? = null
        var confirmedAppTests = 0
        var failedAppTests = 0
        var latestTunnelFailureAt = 0L
        var latestTunnelStartedAt = 0L
        val blockedDomains = linkedMapOf<String, Long>()
        for (i in events.length() - 1 downTo 0) {
            val e = events.optJSONObject(i) ?: continue
            val area = e.optString("area")
            val action = e.optString("action")
            if (activity == null && area == "ad_filter" && action == "dns_filter_activity") activity = e
            if (selfTest == null && area == "ad_filter" && action == "dns_filter_self_test") selfTest = e
            if (area == "dns_filter" && action == "tunnel_start_failed") latestTunnelFailureAt = maxOf(latestTunnelFailureAt, e.optLong("time"))
            if (area == "dns_filter" && action == "tunnel_started") latestTunnelStartedAt = maxOf(latestTunnelStartedAt, e.optLong("time"))
            if (area == "ad_filter" && action == "real_app_ad_test_result") {
                if (latestAppTest == null || e.optLong("time") > latestAppTest!!.optLong("time")) latestAppTest = e
                if (e.optString("detail").contains("result=blocked_confirmed")) confirmedAppTests++
                if (e.optString("detail").contains("result=failed")) failedAppTests++
            }
        }
        fun parse(event: JSONObject?, key: String): Long? {
            val detail = event?.optString("detail").orEmpty()
            val value = detail.split(';').map { it.trim() }
                .firstOrNull { it.startsWith("$key=") }?.substringAfter('=')?.trim()
            return value?.toLongOrNull()
        }
        val currentTunnelStartedAt = latestTunnelStartedAt
        // Keep the displayed domain list scoped to the latest tunnel session.
        // Historical event totals remain available separately as lifetime counters.
        for (i in 0 until events.length()) {
            val e = events.optJSONObject(i) ?: continue
            if (e.optLong("time") < currentTunnelStartedAt) continue
            if (e.optString("area") != "ad_filter" || e.optString("action") != "blocked_domain_match") continue
            val domain = e.optString("detail").split(';').map { it.trim() }
                .firstOrNull { it.startsWith("domain=") }?.substringAfter("domain=")?.trim().orEmpty()
            if (domain.isNotBlank()) blockedDomains[domain] = (blockedDomains[domain] ?: 0L) + 1L
        }
        val currentActivity = activity?.takeIf { it.optLong("time") >= currentTunnelStartedAt }
        val tcp443 = parse(currentActivity, "tunTcp443Packets")
        val tcp853 = parse(currentActivity, "tunTcp853Packets")
        val udp853 = parse(currentActivity, "tunUdp853Packets")
        val blockedMatches = parse(currentActivity, "blockedDomainMatches")
        val allowedQueries = parse(currentActivity, "forwardedDnsQueries")
        val currentSelfTest = selfTest?.takeIf { it.optLong("time") >= currentTunnelStartedAt }
        val currentAppTest = latestAppTest?.takeIf { it.optLong("time") >= currentTunnelStartedAt }
        val currentAppTestDetail = currentAppTest?.optString("detail").orEmpty()
        val currentAppTestConfirmed = currentAppTestDetail.contains("result=blocked_confirmed")
        val currentAppTestFailed = currentAppTestDetail.contains("result=failed")
        val selfTestDetail = currentSelfTest?.optString("detail").orEmpty()
        val blockedSelfTest = selfTestDetail.contains("systemResolverBlockedTest=true")
        val allowedSelfTest = selfTestDetail.contains("systemResolverAllowedTest=true")
        val allowedOutcome = selfTestDetail.substringAfter("allowedLookupOutcome=", "").substringBefore(";").ifBlank { "not_reported" }
        val blockedWriteObserved = selfTestDetail.substringAfter("blockedReplyWriteDelta=", "").substringBefore(";").toLongOrNull()?.let { it > 0L } ?: false
        val verdict = when {
            latestTunnelFailureAt > latestTunnelStartedAt -> "TECHNICAL_FAILURE_CONFIRMED"
            currentAppTestConfirmed -> "AD_BLOCKING_CONFIRMED_IN_TESTED_APP"
            currentAppTestFailed -> "REAL_APP_AD_TEST_FAILED"
            currentActivity == null || currentSelfTest == null -> "TEST_INCOMPLETE"
            blockedSelfTest && allowedSelfTest && (blockedMatches ?: 0L) > 0L ->
                "DNS_BLOCKING_OBSERVED_REAL_APP_AD_NOT_PROVEN"
            (allowedQueries ?: 0L) > 0L && (blockedMatches ?: 0L) == 0L ->
                "DNS_FORWARDING_OBSERVED_BLOCKING_NOT_PROVEN"
            else -> "PARTIAL_DNS_FILTER_EVIDENCE"
        }
        val domains = JSONArray()
        blockedDomains.entries.sortedByDescending { it.value }.take(30).forEach {
            domains.put(JSONObject().put("domain", it.key).put("blockedMatches", it.value))
        }
        val encrypted = JSONObject()
            .put("tcp443Packets", tcp443 ?: JSONObject.NULL)
            .put("tcp853Packets", tcp853 ?: JSONObject.NULL)
            .put("udp853Packets", udp853 ?: JSONObject.NULL)
            .put("dotOrDoqCandidateObserved", ((tcp853 ?: 0L) + (udp853 ?: 0L)) > 0L)
            .put("dohDetection", "not_confirmable_from_port_443_counters_alone")
            .put("staticIpAdBypassDetection", "not_attributable_without_app_or_destination_intelligence")
        return JSONObject()
            .put("verdict", verdict)
            .put("realAppAdRemovalConfirmed", currentAppTestConfirmed)
            .put("realAppTestsRecorded", confirmedAppTests + failedAppTests)
            .put("latestRealAppTestResult", currentAppTestDetail.ifBlank { "not_run_in_current_tunnel_session" })
            .put("realAppAttributionAvailable", false)
            .put("dnsBlockedSelfTestPassed", blockedSelfTest)
            .put("dnsBlockedSelfTestReplyWriteObserved", blockedWriteObserved)
            .put("dnsAllowedSelfTestPassed", allowedSelfTest)
            .put("dnsAllowedSelfTestOutcome", allowedOutcome)
            .put("currentTunnelStartedAt", currentTunnelStartedAt)
            .put("blockedDomainMatchCount", blockedMatches ?: JSONObject.NULL)
            .put("allowedForwardedQueryCount", allowedQueries ?: JSONObject.NULL)
            .put("uniqueBlockedDomainsObserved", blockedDomains.size)
            .put("blockedDomains", domains)
            .put("encryptedDnsAndBypassIndicators", encrypted)
            .put("honestLimit", "DNS filtering evidence does not prove that a visible advertisement was removed from a particular app. DoH on TCP/443 and static-IP ad endpoints cannot be reliably identified from these aggregate packet counters.")
            .put("causalityClaimed", false)
    }

    /** App-wide incident summary; the existing DNS diagnosis remains separate and unchanged. */
    private fun buildApplicationDiagnosis(events: JSONArray): JSONObject {
        val now = System.currentTimeMillis()
        val recent = JSONArray()
        var latestCrash: JSONObject? = null
        var latestStall: JSONObject? = null
        var latestFailure: JSONObject? = null
        var lowMemoryCount = 0
        var failureCount = 0
        for (i in 0 until events.length()) {
            val e = events.optJSONObject(i) ?: continue
            val age = now - e.optLong("time", now)
            if (age !in 0..86400000L) continue
            val area = e.optString("area")
            val action = e.optString("action")
            if (action == "uncaught_exception") latestCrash = e
            if (action == "main_thread_stall") latestStall = e
            if (action == "operation_failed" || action == "operation_timeout" || action == "feature_failed") {
                latestFailure = e
                failureCount++
            }
            if (action == "low_memory_callback" || action == "trim_memory") lowMemoryCount++
            if (area == "crash" || area == "anr_watchdog" || action.contains("failed", true) || action.contains("exception", true)) {
                if (recent.length() < 30) recent.put(JSONObject().put("time", e.optLong("time"))
                    .put("area", area).put("action", action).put("detail", e.optString("detail")))
            }
        }
        val code: String
        val title: String
        val confidence: String
        val next: String
        val evidence = JSONArray()
        when {
            latestCrash != null -> {
                code = "APP_UNCAUGHT_EXCEPTION"
                title = "تم رصد انهيار أو استثناء غير معالج داخل التطبيق"
                confidence = "high"
                evidence.put("time=${latestCrash.optLong("time")}")
                evidence.put(latestCrash.optString("detail"))
                next = "ابدأ بأول stack frame من كود ClickNoor، ثم افحص سلسلة الأسباب والحدث السابق مباشرة؛ لا تغيّر وحدات غير مرتبطة بمكان الاستثناء."
            }
            latestStall != null -> {
                code = "APP_MAIN_THREAD_STALL"
                title = "تم رصد توقف أو بطء شديد في واجهة التطبيق"
                confidence = "high"
                evidence.put(latestStall.optString("detail"))
                next = "راجع stack الخاص بالخيط الرئيسي والعملية التي كانت تنفذ وقت التوقف، ثم قِسها قبل وبعد الإصلاح."
            }
            latestFailure != null -> {
                code = "APP_FEATURE_OPERATION_FAILED"
                title = "فشلت عملية داخل إحدى ميزات التطبيق"
                confidence = "medium"
                evidence.put(latestFailure.optString("detail"))
                evidence.put("failuresLast24h=$failureCount")
                next = "حدد feature وoperation من الحدث، ثم راجع بداية العملية ونهايتها والتغييرات القريبة منها."
            }
            lowMemoryCount > 0 -> {
                code = "APP_MEMORY_PRESSURE_OBSERVED"
                title = "النظام أبلغ عن ضغط أو انخفاض في الذاكرة"
                confidence = "medium"
                evidence.put("memoryCallbacksLast24h=$lowMemoryCount")
                next = "قارن قياسات PSS وheap وعدد الخيوط مع وقت المشكلة؛ لا تنسب العطل للذاكرة دون تطابق زمني."
            }
            else -> {
                code = "NO_RECENT_APP_FAILURE_RECORDED"
                title = "لا يوجد عطل عام مسجل في السجل الحالي"
                confidence = "low"
                evidence.put("eventsLast24h=${events.length()}")
                next = "إذا ظهر خلل منطقي لا يسبب استثناءً، أعد نفس الخطوات مع تسجيل أحداث الميزة؛ غياب الاستثناء لا يعني أن كل الوظائف سليمة."
            }
        }
        return JSONObject().put("code", code).put("title", title).put("confidence", confidence)
            .put("evidence", evidence).put("recentFailures", recent).put("nextAction", next)
            .put("causalityClaimed", false).put("generatedAt", now)
    }
    /** Starts a user-observed visual ad test; the app identity is only a user-entered label. */
    fun startVisualAdTest(context: Context, appLabel: String, packageName: String = ""): Boolean {
        val label = appLabel.trim().take(120)
        if (label.isBlank()) return false
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.contains(KEY_ACTIVE_VISUAL_TEST)) return false
        val session = JSONObject()
            .put("appLabel", label)
            .put("packageName", packageName.trim().take(180))
            .put("startedAt", System.currentTimeMillis())
        prefs.edit().putString(KEY_ACTIVE_VISUAL_TEST, session.toString()).commit()
        log(context, "ad_visual_test", "visual_test_started", "app=$label; package=${packageName.trim().take(180)}")
        return true
    }

    /** Saves the user's visual observation separately from network-wide DNS counters. */
    fun finishVisualAdTest(context: Context, outcome: String): Boolean {
        if (outcome !in setOf("ads_disappeared", "ads_still_visible", "no_ads_appeared", "inconclusive")) return false
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val session = try {
            prefs.getString(KEY_ACTIVE_VISUAL_TEST, null)?.let { JSONObject(it) }
        } catch (_: Exception) { null } ?: return false
        val record = JSONObject(session.toString())
            .put("endedAt", System.currentTimeMillis())
            .put("durationMs", (System.currentTimeMillis() - session.optLong("startedAt")).coerceAtLeast(0L))
            .put("outcome", outcome)
            .put("userReportedVisualObservation", true)
            .put("dnsDeltaAttribution", "not_attributed_to_named_app")
        val old = try { JSONArray(prefs.getString(KEY_VISUAL_TESTS, "[]")) } catch (_: Exception) { JSONArray() }
        val next = JSONArray()
        for (i in (old.length() - 99).coerceAtLeast(0) until old.length()) next.put(old.get(i))
        next.put(record)
        prefs.edit().putString(KEY_VISUAL_TESTS, next.toString()).remove(KEY_ACTIVE_VISUAL_TEST).commit()
        log(context, "ad_visual_test", "visual_test_finished",
            "app=${session.optString("appLabel")}; outcome=$outcome; user_reported=true")
        return true
    }


    /**
     * Arms an automatic before/after comparison. The target app/package is discovered
     * from Accessibility events; the user never has to type an app name or package.
     */
    fun startAutomaticAdComparison(context: Context): Boolean {
        val app = context.applicationContext
        val learning = app.getSharedPreferences("clicknoor_ai_learning", Context.MODE_PRIVATE)
        if (learning.getBoolean("clickNoorDnsVpnRunning", false)) return false
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.contains(KEY_ACTIVE_AUTO_AD_COMPARISON)) return false
        val now = System.currentTimeMillis()
        val session = JSONObject()
            .put("active", true).put("phase", "before").put("startedAt", now)
            .put("baselineStartedAt", now).put("targetPackage", "")
            .put("beforeByPackage", JSONObject()).put("afterByPackage", JSONObject())
            .put("observations", JSONArray())
            .put("method", "automatic_accessibility_tree_before_after")
            .put("appIdentitySource", "Accessibility event packageName")
            .put("dnsCausalityClaimed", false)
        prefs.edit().putString(KEY_ACTIVE_AUTO_AD_COMPARISON, session.toString()).commit()
        log(app, "ad_ui_comparison", "comparison_started",
            "phase=before; package_identity=automatic; filter_running=false")
        // Measure the physical/default internet path at the start of the baseline.
        ClickNoorNetworkDiagnostics.snapshot(app, "ad_compare_before")
        return true
    }


    /** Persistent positive ad signals collected while DNS protection is active. */
    private fun recordPostFilterAdUiObservation(context: Context, packageName: String, state: String,
        confidence: String, evidence: String, nodeCount: Int) {
        val learning = context.getSharedPreferences("clicknoor_ai_learning", Context.MODE_PRIVATE)
        if (!learning.getBoolean("clickNoorDnsVpnRunning", false)) return
        if (state != "ad_visible" && state != "ad_slot_empty_or_unfilled") return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val appLabel = try { context.packageManager.getApplicationLabel(
            context.packageManager.getApplicationInfo(packageName, 0)).toString().take(120)
        } catch (_: Exception) { packageName }
        try {
            val old = try { JSONArray(prefs.getString(KEY_POST_FILTER_AD_EVENTS, "[]")) } catch (_: Exception) { JSONArray() }
            val last = if (old.length() > 0) old.optJSONObject(old.length() - 1) else null
            val duplicate = last != null && last.optString("packageName") == packageName &&
                last.optString("state") == state && last.optString("evidence") == evidence.take(700) &&
                now - last.optLong("detectedAt", 0L) < 8000L
            if (duplicate) {
                last!!.put("repeatCount", last.optInt("repeatCount", 1) + 1).put("lastRepeatedAt", now)
            } else {
                val record = JSONObject().put("detectedAt", now).put("appLabel", appLabel)
                    .put("packageName", packageName.take(180)).put("state", state)
                    .put("confidence", confidence).put("evidence", evidence.take(700))
                    .put("nodeCount", nodeCount).put("filterRunning", true)
                    .put("source", "continuous_accessibility_monitor").put("repeatCount", 1)
                if (old.length() >= 250) {
                    val trimmed = JSONArray()
                    for (i in 1 until old.length()) trimmed.put(old.get(i))
                    trimmed.put(record)
                    prefs.edit().putString(KEY_POST_FILTER_AD_EVENTS, trimmed.toString()).commit()
                } else {
                    old.put(record)
                    prefs.edit().putString(KEY_POST_FILTER_AD_EVENTS, old.toString()).commit()
                }
                val action = if (state == "ad_visible") "ad_visible_after_filter" else "ad_container_after_filter"
                log(context, "ad_ui_monitor", action,
                    "app=\${appLabel}; package=\${packageName}; confidence=\${confidence}; evidence=\${evidence.take(130)}")
                return
            }
            prefs.edit().putString(KEY_POST_FILTER_AD_EVENTS, old.toString()).commit()
        } catch (error: Exception) {
            log(context, "ad_ui_monitor", "post_filter_observation_failed",
                "package=\${packageName}; error=\${error.javaClass.simpleName}")
        }
    }

    private fun postFilterAdMonitoringEvidence(context: Context): JSONObject {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val events = try { JSONArray(prefs.getString(KEY_POST_FILTER_AD_EVENTS, "[]")) } catch (_: Exception) { JSONArray() }
        val learning = context.getSharedPreferences("clicknoor_ai_learning", Context.MODE_PRIVATE)
        val byApp = JSONObject()
        var visible = 0
        var containers = 0
        for (i in 0 until events.length()) {
            val event = events.optJSONObject(i) ?: continue
            val pkg = event.optString("packageName")
            val app = byApp.optJSONObject(pkg) ?: JSONObject().put("packageName", pkg)
                .put("appLabel", event.optString("appLabel")).put("adAppearanceCount", 0)
                .put("containerSignalCount", 0)
            if (event.optString("state") == "ad_visible") {
                visible++
                app.put("adAppearanceCount", app.optInt("adAppearanceCount") + event.optInt("repeatCount", 1))
            } else {
                containers++
                app.put("containerSignalCount", app.optInt("containerSignalCount") + event.optInt("repeatCount", 1))
            }
            app.put("lastDetectedAt", maxOf(app.optLong("lastDetectedAt", 0L), event.optLong("detectedAt", 0L)))
            byApp.put(pkg, app)
        }
        val latest = if (events.length() > 0) events.optJSONObject(events.length() - 1) else null
        return JSONObject().put("enabled", learning.getBoolean("clickNoorDnsVpnRunning", false))
            .put("mode", "continuous_post_filter_monitoring").put("requiresManualComparisonStart", false)
            .put("detectedAdAppearanceCount", visible).put("adContainerSignalCount", containers)
            .put("trackedAppCount", byApp.length()).put("byApplication", byApp)
            .put("latestDetection", latest ?: JSONObject.NULL).put("events", events)
            .put("dnsAttributionClaimed", false).put("absenceMeansNoAds", false)
            .put("coverageNote", "Foreground apps are scanned through Android Accessibility while the filter is running. Some custom/WebView surfaces may be unobservable; DNS requests are not attributed to app UID.")
    }

    /** Called by the accessibility detector after each successful tree scan. */
    fun recordAutomaticAdUiObservation(
        context: Context, packageName: String, state: String, confidence: String,
        evidence: String, nodeCount: Int
    ) {
        if (packageName.isBlank() || packageName == context.packageName) return
        val app = context.applicationContext
        recordPostFilterAdUiObservation(app, packageName, state, confidence, evidence, nodeCount)
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_ACTIVE_AUTO_AD_COMPARISON, null) ?: return
        try {
            val session = JSONObject(raw)
            if (!session.optBoolean("active", false)) return
            val filterRunning = app.getSharedPreferences("clicknoor_ai_learning", Context.MODE_PRIVATE)
                .getBoolean("clickNoorDnsVpnRunning", false)
            val previousPhase = session.optString("phase", "before")
            val phase = if (filterRunning || previousPhase == "after") "after" else "before"
            val now = System.currentTimeMillis()
            if (phase == "after" && previousPhase != "after") {
                session.put("phase", "after").put("afterStartedAt", now)
                log(app, "ad_ui_comparison", "after_phase_started",
                    "package=$packageName; filter_running=$filterRunning")
                // Capture HTTPS reachability, latency and throughput after the filter is active.
                ClickNoorNetworkDiagnostics.snapshot(app, "ad_compare_after")
            }
            val mapKey = if (phase == "after") "afterByPackage" else "beforeByPackage"
            val byPackage = session.optJSONObject(mapKey) ?: JSONObject()
            val stats = byPackage.optJSONObject(packageName) ?: JSONObject()
                .put("packageName", packageName)
                .put("appLabel", try {
                    app.packageManager.getApplicationLabel(app.packageManager.getApplicationInfo(packageName, 0))
                        .toString().take(120)
                } catch (_: Exception) { packageName })
                .put("firstSeenAt", now).put("observationCount", 0)
                .put("adVisibleCount", 0).put("emptySlotCount", 0)
                .put("noAdMarkerCount", 0).put("rewardedActionCount", 0).put("notObservableCount", 0)
                .put("consecutiveNoAdMarkerCount", 0).put("consecutiveNoAdMarkerSince", 0L)
            val previousConsecutiveNoAd = stats.optInt("consecutiveNoAdMarkerCount")
            val consecutiveNoAd = if (state == "no_ad_marker_detected") previousConsecutiveNoAd + 1 else 0
            val consecutiveNoAdSince = when {
                state != "no_ad_marker_detected" -> 0L
                previousConsecutiveNoAd == 0 -> now
                else -> stats.optLong("consecutiveNoAdMarkerSince", now)
            }
            stats.put("lastSeenAt", now)
                .put("observationCount", stats.optInt("observationCount") + 1)
                .put("lastState", state).put("lastConfidence", confidence).put("lastNodeCount", nodeCount)
                .put("consecutiveNoAdMarkerCount", consecutiveNoAd)
                .put("consecutiveNoAdMarkerSince", consecutiveNoAdSince)
                .put("consecutiveNoAdMarkerDurationMs", if (consecutiveNoAd > 0) (now - consecutiveNoAdSince).coerceAtLeast(0L) else 0L)
            when (state) {
                "ad_visible" -> stats.put("adVisibleCount", stats.optInt("adVisibleCount") + 1)
                "ad_slot_empty_or_unfilled" -> stats.put("emptySlotCount", stats.optInt("emptySlotCount") + 1)
                "no_ad_marker_detected" -> stats.put("noAdMarkerCount", stats.optInt("noAdMarkerCount") + 1)
                "rewarded_ad_action_available" -> stats.put("rewardedActionCount", stats.optInt("rewardedActionCount") + 1)
                "not_observable" -> stats.put("notObservableCount", stats.optInt("notObservableCount") + 1)
            }
            byPackage.put(packageName, stats)
            session.put(mapKey, byPackage)
            val observations = session.optJSONArray("observations") ?: JSONArray()
            if (observations.length() >= 400) {
                val trimmed = JSONArray()
                for (i in 1 until observations.length()) trimmed.put(observations.get(i))
                trimmed.put(JSONObject().put("at", now).put("phase", phase).put("packageName", packageName)
                    .put("state", state).put("confidence", confidence).put("nodeCount", nodeCount)
                    .put("evidence", evidence.take(700)))
                session.put("observations", trimmed)
            } else {
                observations.put(JSONObject().put("at", now).put("phase", phase).put("packageName", packageName)
                    .put("state", state).put("confidence", confidence).put("nodeCount", nodeCount)
                    .put("evidence", evidence.take(700)))
                session.put("observations", observations)
            }
            prefs.edit().putString(KEY_ACTIVE_AUTO_AD_COMPARISON, session.toString()).apply()
        } catch (error: Exception) {
            log(app, "ad_ui_comparison", "observation_record_failed",
                "package=$packageName; error=\${error.javaClass.simpleName}")
        }
    }

    /**
     * Records an explicit user-visible observation for the automatically detected
     * target app. This is kept separate from Accessibility/DNS evidence because
     * some ad WebViews expose no accessibility children.
     */
    fun recordAutomaticAdVisualObservation(context: Context, adVisible: Boolean): Boolean {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_ACTIVE_AUTO_AD_COMPARISON, null) ?: return false
        return try {
            val session = JSONObject(raw)
            if (!session.optBoolean("active", false)) return false
            val targetPackage = session.optString("targetPackage")
            if (targetPackage.isBlank()) return false

            val filterRunning = app.getSharedPreferences("clicknoor_ai_learning", Context.MODE_PRIVATE)
                .getBoolean("clickNoorDnsVpnRunning", false)
            val phase = if (filterRunning) "after" else "before"
            val before = session.optJSONObject("beforeByPackage")?.optJSONObject(targetPackage)
            val after = session.optJSONObject("afterByPackage")?.optJSONObject(targetPackage)

            if (phase == "before") {
                if (session.optString("phase", "before") == "after" ||
                    before == null || before.optInt("observationCount") == 0) return false
            } else {
                if (session.optString("phase") != "after" ||
                    after == null || after.optInt("observationCount") == 0) return false
            }

            val appLabel = try {
                app.packageManager.getApplicationLabel(
                    app.packageManager.getApplicationInfo(targetPackage, 0)
                ).toString().take(120)
            } catch (_: Exception) { targetPackage }
            val observation = JSONObject()
                .put("phase", phase)
                .put("packageName", targetPackage)
                .put("appLabel", appLabel)
                .put("adVisible", adVisible)
                .put("observedAt", System.currentTimeMillis())
                .put("source", "explicit_user_visual_confirmation")
                .put("dnsAttribution", "not_attributed_to_app")
            // Keep a bounded audit trail instead of silently overwriting earlier answers.
            val visualHistory = session.optJSONArray("userVisualObservations") ?: JSONArray()
            if (visualHistory.length() >= 40) {
                val trimmed = JSONArray()
                for (i in 1 until visualHistory.length()) trimmed.put(visualHistory.get(i))
                trimmed.put(observation)
                session.put("userVisualObservations", trimmed)
            } else {
                visualHistory.put(observation)
                session.put("userVisualObservations", visualHistory)
            }
            session.put(if (phase == "before") "userVisualBefore" else "userVisualAfter", observation)
            val phaseItems = JSONArray()
            val phaseKey = if (phase == "before") "userVisualBefore" else "userVisualAfter"
            val history = session.optJSONArray("userVisualObservations") ?: JSONArray()
            for (i in 0 until history.length()) {
                val item = history.optJSONObject(i) ?: continue
                if (item.optString("phase") == phase) phaseItems.put(item)
            }
            session.put(phaseKey + "Count", phaseItems.length())
            session.put(phaseKey + "VisibleCount", (0 until phaseItems.length()).count {
                phaseItems.optJSONObject(it)?.optBoolean("adVisible") == true
            })
            if (!prefs.edit().putString(KEY_ACTIVE_AUTO_AD_COMPARISON, session.toString()).commit()) return false
            log(app, "ad_ui_comparison", "user_visual_observation_recorded",
                "phase=$phase; package=$targetPackage; ad_visible=$adVisible; source=user_confirmation")
            true
        } catch (error: Exception) {
            log(app, "ad_ui_comparison", "user_visual_observation_failed",
                "error=${error.javaClass.simpleName}")
            false
        }
    }

    /** Completes and archives the current automatic comparison. */
    fun finishAutomaticAdComparison(context: Context): Boolean {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val session = try {
            prefs.getString(KEY_ACTIVE_AUTO_AD_COMPARISON, null)?.let { JSONObject(it) }
        } catch (_: Exception) { null } ?: return false
        val targetPackage = session.optString("targetPackage")
        val before = session.optJSONObject("beforeByPackage") ?: JSONObject()
        val after = session.optJSONObject("afterByPackage") ?: JSONObject()
        val beforeStats = before.optJSONObject(targetPackage)
        val afterStats = after.optJSONObject(targetPackage)
        val userVisualBefore = session.optJSONObject("userVisualBefore")
            ?.takeIf { it.optString("packageName") == targetPackage }
        val userVisualAfter = session.optJSONObject("userVisualAfter")
            ?.takeIf { it.optString("packageName") == targetPackage }
        val hasUserVisualPair = userVisualBefore != null && userVisualAfter != null
        val hasAutomaticPair = beforeStats != null && beforeStats.optInt("observationCount") > 0 &&
            afterStats != null && afterStats.optInt("observationCount") > 0
        if (targetPackage.isBlank() || beforeStats == null ||
            beforeStats.optInt("observationCount") == 0 ||
            (!hasAutomaticPair && !hasUserVisualPair)) {
            val reason = when {
                targetPackage.isBlank() -> "target_app_not_detected_before_filter"
                beforeStats == null || beforeStats.optInt("observationCount") == 0 -> "baseline_observation_missing"
                else -> "same_target_app_needs_after_accessibility_or_visual_confirmation"
            }
            log(app, "ad_ui_comparison", "finish_blocked_waiting_for_after_observation",
                "reason=" + reason + "; targetPackage=" + targetPackage.ifBlank { "none" } +
                    "; filter_running=" + app.getSharedPreferences("clicknoor_ai_learning", Context.MODE_PRIVATE)
                        .getBoolean("clickNoorDnsVpnRunning", false))
            return false
        }
        session.put("active", false).put("endedAt", System.currentTimeMillis())
            .put("durationMs", (System.currentTimeMillis() - session.optLong("startedAt")).coerceAtLeast(0L))
        session.put("comparison", buildAutomaticAdComparison(session))
        val old = try { JSONArray(prefs.getString(KEY_AUTO_AD_COMPARISON_HISTORY, "[]")) } catch (_: Exception) { JSONArray() }
        val history = JSONArray()
        for (i in (old.length() - 19).coerceAtLeast(0) until old.length()) history.put(old.get(i))
        history.put(session)
        prefs.edit().putString(KEY_LAST_AUTO_AD_COMPARISON, session.toString())
            .putString(KEY_AUTO_AD_COMPARISON_HISTORY, history.toString())
            .remove(KEY_ACTIVE_AUTO_AD_COMPARISON).commit()
        log(app, "ad_ui_comparison", "comparison_finished",
            "packageCount=${session.optJSONObject("comparison")?.optJSONArray("packages")?.length() ?: 0}; dns_causality_claimed=false")
        return true
    }

    private fun buildAutomaticAdComparison(session: JSONObject): JSONObject {
        val before = session.optJSONObject("beforeByPackage") ?: JSONObject()
        val after = session.optJSONObject("afterByPackage") ?: JSONObject()
        val names = LinkedHashSet<String>()
        val beforeKeys = before.keys()
        while (beforeKeys.hasNext()) names.add(beforeKeys.next())
        val afterKeys = after.keys()
        while (afterKeys.hasNext()) names.add(afterKeys.next())
        val results = JSONArray()
        for (name in names) {
            val b = before.optJSONObject(name) ?: JSONObject()
            val a = after.optJSONObject(name) ?: JSONObject()
            val beforeVisible = b.optInt("adVisibleCount")
            val afterVisible = a.optInt("adVisibleCount")
            val beforeCount = b.optInt("observationCount")
            val afterCount = a.optInt("observationCount")
            val beforeUnknown = b.optInt("notObservableCount")
            val afterUnknown = a.optInt("notObservableCount")
            val beforeRewarded = b.optInt("rewardedActionCount")
            val afterRewarded = a.optInt("rewardedActionCount")
            val beforeEmpty = b.optInt("emptySlotCount")
            val afterEmpty = a.optInt("emptySlotCount")
            val beforeNoMarker = b.optInt("noAdMarkerCount")
            val afterNoMarker = a.optInt("noAdMarkerCount")
            val userBefore = session.optJSONObject("userVisualBefore")
                ?.takeIf { it.optString("packageName") == name }
            val userAfter = session.optJSONObject("userVisualAfter")
                ?.takeIf { it.optString("packageName") == name }
            val beforeUserCount = session.optInt("userVisualBeforeCount",
                if (userBefore != null) 1 else 0)
            val beforeUserVisible = session.optInt("userVisualBeforeVisibleCount",
                if (userBefore?.optBoolean("adVisible") == true) 1 else 0)
            val afterUserCount = session.optInt("userVisualAfterCount",
                if (userAfter != null) 1 else 0)
            val afterUserVisible = session.optInt("userVisualAfterVisibleCount",
                if (userAfter?.optBoolean("adVisible") == true) 1 else 0)
            val userVisualOutcome = when {
                beforeUserCount > 0 && beforeUserVisible == beforeUserCount &&
                    afterUserCount > 0 && afterUserVisible == 0 ->
                    "user_confirmed_visual_ad_disappeared"
                beforeUserCount > 0 && beforeUserVisible == beforeUserCount &&
                    afterUserCount > 0 && afterUserVisible == afterUserCount ->
                    "user_confirmed_visual_ad_still_visible"
                beforeUserCount > 0 && beforeUserVisible == 0 ->
                    "user_confirmed_no_baseline_ad"
                beforeUserCount > 0 && beforeUserVisible in 1 until beforeUserCount ->
                    "user_visual_observations_inconsistent"
                afterUserCount > 0 && afterUserVisible in 1 until afterUserCount ->
                    "user_visual_observations_inconsistent"
                else -> ""
            }
            val outcome = when {
                userVisualOutcome.isNotBlank() -> userVisualOutcome
                beforeCount == 0 -> "baseline_not_observed"
                beforeVisible == 0 && beforeUnknown > 0 && beforeRewarded > 0 ->
                    "baseline_inconclusive_rewarded_action_and_unobservable"
                beforeVisible == 0 && beforeUnknown > 0 -> "baseline_inconclusive_no_visible_ad_signal"
                beforeVisible == 0 && beforeRewarded > 0 -> "baseline_rewarded_action_only_no_impression"
                beforeVisible == 0 -> "baseline_no_ad_impression_marker"
                afterCount == 0 -> "awaiting_after_observation"
                afterVisible > 0 -> "ad_still_visible_after_filter"
                beforeVisible > 0 && a.optInt("consecutiveNoAdMarkerCount") >= 5 &&
                    a.optLong("consecutiveNoAdMarkerDurationMs") >= 2500L &&
                    a.optString("lastState") == "no_ad_marker_detected" ->
                    "repeated_complete_scans_confirm_no_ad_display"
                beforeVisible > 0 && afterNoMarker > 0 ->
                    "ad_marker_not_detected_after_filter_not_proven"
                afterEmpty > 0 && afterUnknown == 0 -> "visible_ad_changed_to_empty_slot"
                afterEmpty > 0 -> "possible_empty_slot_but_after_phase_partly_unobservable"
                afterUnknown > 0 && afterRewarded > 0 -> "inconclusive_after_filter_rewarded_action_and_unobservable"
                afterUnknown > 0 -> "inconclusive_after_not_observable"
                afterRewarded > 0 -> "rewarded_action_only_after_filter_no_impression"
                else -> "no_post_filter_ad_evidence"
            }
            val description = when (outcome) {
                "user_confirmed_visual_ad_disappeared" -> "أكّد المستخدم أنه شاهد الإعلان في التطبيق نفسه قبل الحجب، ثم لم يعد ظاهرًا بعد تشغيل الحجب. هذا دليل مقارنة مرئي أبلغ عنه المستخدم، وليس التقاطًا آليًا للصورة أو إثباتًا لنسبة طلب DNS إلى التطبيق."
                "user_confirmed_visual_ad_still_visible" -> "أكّد المستخدم أن الإعلان كان ظاهرًا قبل الحجب وما زال ظاهرًا بعده."
                "user_confirmed_no_baseline_ad" -> "أكّد المستخدم أنه لم يشاهد إعلانًا في مرحلة ما قبل الحجب؛ لذلك لا يمكن إثبات إزالة إعلان في هذه المقارنة."
                "user_visual_observations_inconsistent" -> "إجابات المستخدم عن ظهور الإعلان لم تكن متطابقة داخل إحدى المرحلتين؛ لذلك اعتُبرت المقارنة المرئية غير حاسمة."
                "baseline_not_observed" -> "لم تُسجّل ملاحظات كافية قبل الحجب."
                "baseline_inconclusive_rewarded_action_and_unobservable" -> "قبل الحجب ظهر إجراء إعلان مكافأة، لكن معظم واجهة التطبيق لم تكن قابلة للرصد؛ لا يوجد إثبات لظهور الإعلان نفسه."
                "baseline_inconclusive_no_visible_ad_signal" -> "الرصد قبل الحجب غير كافٍ؛ لا يمكن استنتاج عدم وجود إعلان."
                "baseline_rewarded_action_only_no_impression" -> "ظهر زر أو إجراء إعلان مكافأة قبل الحجب، دون رصد ظهور الإعلان نفسه."
                "baseline_no_ad_impression_marker" -> "لم يُرصد مؤشر ظهور إعلان قبل الحجب؛ هذا ليس إثباتًا لعدم وجود إعلانات."
                "awaiting_after_observation" -> "لم تُجمع ملاحظات كافية بعد تشغيل الحجب."
                "ad_still_visible_after_filter" -> "ما زال هناك مؤشر إعلان مرئي بعد تشغيل الحجب."
                "ad_marker_not_detected_after_filter_not_proven" ->
                    "ظهر مؤشر إعلان قبل الحجب، ثم أكمل التطبيق فحص واجهة قابلة للرصد بعد الحجب دون العثور على مؤشر مماثل؛ هذه قرينة تحسن وليست إثباتًا لاختفاء الإعلان."
                "repeated_complete_scans_confirm_no_ad_display" ->
                    "كان الإعلان ظاهرًا قبل الحجب. بعد تشغيل الحجب، أكمل التطبيق خمس عمليات فحص متتالية لواجهة التطبيق نفسها دون أي علامة إعلان، واستمر ذلك لمدة لا تقل عن 2.5 ثانية، مع بقاء عناصر الواجهة قابلة للرصد وسلامة اتصال الإنترنت ووجود طلبات إعلانية محجوبة. النتيجة: تم تأكيد عدم ظهور إعلان في التطبيق أثناء فترة الفحص. لا تدّعي هذه النتيجة نسبة كل طلب DNS إلى التطبيق."
                "visible_ad_changed_to_empty_slot" -> "رُصد إعلان قبل الحجب ثم مساحة إعلان فارغة بعده؛ يحتاج ذلك إلى تحقق إضافي."
                "possible_empty_slot_but_after_phase_partly_unobservable" -> "ظهرت علامة مساحة إعلان فارغة بعد الحجب، لكن جزءًا من الواجهة لم يكن قابلًا للرصد."
                "inconclusive_after_filter_rewarded_action_and_unobservable" -> "بعد الحجب ظهر إجراء إعلان مكافأة، لكن الرصد غير مكتمل ولا يثبت ظهور الإعلان أو اختفاءه."
                "inconclusive_after_not_observable" -> "الرصد بعد الحجب غير كافٍ للحكم على ظهور الإعلان."
                "rewarded_action_only_after_filter_no_impression" -> "ظهر إجراء إعلان مكافأة بعد الحجب، دون رصد ظهور الإعلان نفسه."
                else -> "لم يظهر دليل مرئي كافٍ بعد الحجب لإثبات إزالة إعلان."
            }
            results.put(JSONObject().put("packageName", name)
                .put("appLabel", b.optString("appLabel", a.optString("appLabel", name)))
                .put("beforeObservationCount", beforeCount).put("beforeAdVisibleCount", beforeVisible)
                .put("beforeEmptySlotCount", beforeEmpty).put("beforeNoAdMarkerCount", beforeNoMarker)
                .put("beforeRewardedActionCount", beforeRewarded).put("beforeNotObservableCount", beforeUnknown)
                .put("afterObservationCount", afterCount).put("afterAdVisibleCount", afterVisible)
                .put("afterEmptySlotCount", afterEmpty).put("afterNoAdMarkerCount", afterNoMarker)
                .put("afterRewardedActionCount", afterRewarded)
                .put("afterNotObservableCount", afterUnknown)
                .put("afterConsecutiveNoAdMarkerCount", a.optInt("consecutiveNoAdMarkerCount"))
                .put("afterConsecutiveNoAdMarkerDurationMs", a.optLong("consecutiveNoAdMarkerDurationMs"))
                .put("afterLastState", a.optString("lastState"))
                .put("outcome", outcome).put("outcomeDescription", description)
                .put("adRemovalConfirmed", false)
                .put("userReportedVisualRemovalConfirmed", outcome == "user_confirmed_visual_ad_disappeared")
                .put("userVisualBefore", userBefore ?: JSONObject.NULL)
                .put("userVisualAfter", userAfter ?: JSONObject.NULL)
                .put("userVisualBeforeCount", beforeUserCount)
                .put("userVisualBeforeVisibleCount", beforeUserVisible)
                .put("userVisualAfterCount", afterUserCount)
                .put("userVisualAfterVisibleCount", afterUserVisible)
                .put("userVisualEvidenceConsistent", userVisualOutcome != "user_visual_observations_inconsistent")
                .put("dnsAttribution", "not_attributed_to_named_app"))
        }
        return JSONObject().put("packageCount", results.length()).put("packages", results)
            .put("comparisonRule", "same_package_identity; automatic_accessibility_evidence_and_explicit_user_visual_confirmation_are_separate; rewarded_action_is_not_an_impression; missing_accessibility_marker_is_not_success; DNS_is_not_attributed_to_app")
            .put("userVisualEvidenceType", "explicit_user_confirmation_same_detected_package_before_and_after")
            .put("userVisualRemovalConfirmed", (0 until results.length()).any { index ->
                results.optJSONObject(index)?.optString("outcome") == "user_confirmed_visual_ad_disappeared"
            })
            .put("dnsCausalityClaimed", false)
    }

    private fun buildAdComparisonNetworkEvidence(events: JSONArray): JSONObject {
        fun latest(phaseName: String): JSONObject? {
            var found: JSONObject? = null
            for (i in 0 until events.length()) {
                val e = events.optJSONObject(i) ?: continue
                if (e.optString("area") == "network" && e.optString("action") == "connectivity_measurement" &&
                    e.optString("detail").split(';').any { it.trim() == "phase=$phaseName" }) {
                    if (found == null || e.optLong("time") > found!!.optLong("time")) found = e
                }
            }
            return found
        }
        fun fields(event: JSONObject?): JSONObject {
            val out = JSONObject()
            event?.optString("detail").orEmpty().split(';').forEach { part ->
                val at = part.indexOf('=')
                if (at > 0) out.put(part.substring(0, at).trim(), part.substring(at + 1).trim())
            }
            return out
        }
        val beforeEvent = latest("ad_compare_before")
        val afterEvent = latest("ad_compare_after")
        val before = fields(beforeEvent)
        val after = fields(afterEvent)
        // Internet health is determined by Android's validated capability plus a
        // successful HTTPS probe. Missing optional RTT/speed samples must never be
        // interpreted as an outage (the 2134 report incorrectly treated -1 RTT as offline).
        fun healthy(v: JSONObject): Boolean =
            v.optString("validated") == "true" && v.optString("probe") == "true"
        val beforeHealthy = beforeEvent != null && healthy(before)
        val afterHealthy = afterEvent != null && healthy(after)
        val beforeDown = before.optDouble("downloadMbps", -1.0)
        val afterDown = after.optDouble("downloadMbps", -1.0)
        val beforeUp = before.optDouble("uploadMbps", -1.0)
        val afterUp = after.optDouble("uploadMbps", -1.0)
        val beforeLatency = before.optDouble("latencyMs", -1.0)
        val afterLatency = after.optDouble("latencyMs", -1.0)
        val speedComparable = beforeDown > 0.0 && afterDown > 0.0 && beforeUp > 0.0 && afterUp > 0.0
        val performanceVerdict = when {
            speedComparable && afterDown < beforeDown * 0.25 -> "DOWNLOAD_SPEED_REDUCED_AFTER_FILTER"
            speedComparable && afterUp < beforeUp * 0.25 -> "UPLOAD_SPEED_REDUCED_AFTER_FILTER"
            else -> "SPEED_NOT_COMPARABLE_OR_NO_MAJOR_DROP"
        }
        val networkVerdict = when {
            beforeEvent == null || afterEvent == null -> "NETWORK_MEASUREMENT_MISSING"
            !beforeHealthy && !afterHealthy -> "INTERNET_UNAVAILABLE_BOTH_PHASES"
            beforeHealthy && !afterHealthy -> "INTERNET_DEGRADED_AFTER_FILTER"
            !beforeHealthy && afterHealthy -> "INTERNET_RECOVERED_AFTER_FILTER"
            else -> "INTERNET_HEALTHY_BEFORE_AND_AFTER"
        }
        return JSONObject()
            .put("before", JSONObject().put("captured", beforeEvent != null)
                .put("internetCapability", before.optString("internetCapability", "unknown"))
                .put("validated", before.optString("validated", "unknown"))
                .put("httpsProbe", before.optString("probe", "unknown"))
                .put("latencyMs", beforeLatency).put("latencyMeasured", beforeLatency >= 0.0)
                .put("downloadMbps", beforeDown).put("uploadMbps", beforeUp))
            .put("after", JSONObject().put("captured", afterEvent != null)
                .put("internetCapability", after.optString("internetCapability", "unknown"))
                .put("validated", after.optString("validated", "unknown"))
                .put("httpsProbe", after.optString("probe", "unknown"))
                .put("latencyMs", afterLatency).put("latencyMeasured", afterLatency >= 0.0)
                .put("downloadMbps", afterDown).put("uploadMbps", afterUp))
            .put("speedComparable", speedComparable)
            .put("performanceVerdict", performanceVerdict)
            .put("verdict", networkVerdict)
            .put("healthyInBothPhases", beforeHealthy && afterHealthy)
            .put("measurement", "same_device_before_after_validated_https_with_optional_latency_and_speed")
    }

    fun automaticAdComparisonUiStatus(context: Context, packageName: String): JSONObject {
        val evidence = automaticAdComparisonEvidence(context)
        val active = evidence.optBoolean("active", false)
        val comparison = evidence.optJSONObject("comparison")
        val packages = comparison?.optJSONArray("packages")
        var item: JSONObject? = null
        if (packages != null) for (i in 0 until packages.length()) {
            val candidate = packages.optJSONObject(i) ?: continue
            if (candidate.optString("packageName") == packageName) { item = candidate; break }
        }
        val statsRaw = try {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val sessionRaw = prefs.getString(KEY_ACTIVE_AUTO_AD_COMPARISON, null)
            val session = sessionRaw?.let { JSONObject(it) }
            val after = session?.optJSONObject("afterByPackage")?.optJSONObject(packageName)
            after ?: session?.optJSONObject("beforeByPackage")?.optJSONObject(packageName)
        } catch (_: Exception) { null }
        val phase = try {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs.getString(KEY_ACTIVE_AUTO_AD_COMPARISON, null)?.let { JSONObject(it).optString("phase", "before") } ?: "completed"
        } catch (_: Exception) { "unknown" }
        val verdict = item?.optString("outcome").orEmpty()
        val confirmed = item?.optBoolean("adNotDisplayedConfirmed", false) == true
        val stillVisible = verdict == "AD_STILL_VISIBLE_IN_TESTED_APP"
        val networkHealthy = item?.optBoolean("networkHealthyBeforeAndAfter", false) == true
        val blockedMatches = evidence.optJSONObject("comparison")?.optJSONObject("networkEvidence")?.optLong("blockedDomainMatchCount", 0L) ?: 0L
        val count = statsRaw?.optInt("consecutiveNoAdMarkerCount", 0) ?: 0
        val duration = statsRaw?.optLong("consecutiveNoAdMarkerDurationMs", 0L) ?: 0L
        val lastState = statsRaw?.optString("lastState").orEmpty()
        val status = when {
            confirmed -> "confirmed"
            stillVisible -> "visible"
            !active -> "completed_unconfirmed"
            phase != "after" -> "before_phase"
            lastState == "not_observable" -> "not_observable"
            count >= 5 && duration >= 2500L -> "checks_done_unconfirmed"
            else -> "checking"
        }
        return JSONObject().put("status", status).put("appLabel", statsRaw?.optString("appLabel").orEmpty())
            .put("count", count).put("durationMs", duration).put("lastState", lastState)
            .put("networkHealthy", networkHealthy).put("blockedAdDomainMatches", blockedMatches)
            .put("targetPackage", packageName).put("active", active)
    }
    private fun automaticAdComparisonEvidence(context: Context): JSONObject {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val active = try { prefs.getString(KEY_ACTIVE_AUTO_AD_COMPARISON, null)?.let { JSONObject(it) } } catch (_: Exception) { null }
        val last = try { prefs.getString(KEY_LAST_AUTO_AD_COMPARISON, null)?.let { JSONObject(it) } } catch (_: Exception) { null }
        val session = active ?: last
        if (session == null) return JSONObject().put("active", false).put("status", "not_started")
            .put("method", "automatic_accessibility_tree_before_after").put("dnsCausalityClaimed", false)
        val events = try { JSONArray(prefs.getString(KEY_EVENTS, "[]")) } catch (_: Exception) { JSONArray() }
        val network = buildAdComparisonNetworkEvidence(events)
        val comparison = buildAutomaticAdComparison(session)
        val packages = comparison.optJSONArray("packages") ?: JSONArray()
        var confirmed = 0
        var stillVisible = 0
        for (i in 0 until packages.length()) {
            val item = packages.optJSONObject(i) ?: continue
            val explicitEmptyTransition = item.optInt("beforeAdVisibleCount") > 0 &&
                item.optInt("afterEmptySlotCount") > 0 &&
                item.optInt("afterNotObservableCount") == 0 &&
                item.optInt("afterObservationCount") >= 3
            // A confirmed non-display verdict requires a real baseline impression,
            // five consecutive complete Accessibility scans with no ad marker over
            // >=2.5s, a still-observable target window, healthy Internet in both
            // phases, and actual blocked ad-domain matches. A rewarded button or
            // one missing marker can never satisfy this rule.
            val repeatedCompleteAbsence = item.optInt("beforeAdVisibleCount") > 0 &&
                item.optInt("afterAdVisibleCount") == 0 &&
                item.optInt("afterObservationCount") >= 5 &&
                item.optInt("afterConsecutiveNoAdMarkerCount") >= 5 &&
                item.optLong("afterConsecutiveNoAdMarkerDurationMs") >= 2500L &&
                item.optString("afterLastState") == "no_ad_marker_detected"
            val networkHealthy = network.optBoolean("healthyInBothPhases")
            val blockedAdDomainsObserved = buildAdBlockingVerification(events).optLong("blockedDomainMatchCount") > 0L
            val verified = (explicitEmptyTransition || repeatedCompleteAbsence) &&
                networkHealthy && blockedAdDomainsObserved
            item.put("adRemovalConfirmed", verified)
                .put("adNotDisplayedConfirmed", verified)
                .put("confirmationMethod", when {
                    repeatedCompleteAbsence -> "five_consecutive_complete_accessibility_scans_no_ad_marker_over_2500ms"
                    explicitEmptyTransition -> "explicit_ad_slot_empty_transition"
                    else -> "not_confirmed"
                })
                .put("dnsCausalityClaimed", false)
            val baselineAdWasActuallyObserved = item.optInt("beforeAdVisibleCount") > 0
            val postFilterAdWasObserved = item.optInt("afterAdVisibleCount") > 0
            item.put("postFilterAdDetected", postFilterAdWasObserved)
                .put("postFilterAdVisibleCount", item.optInt("afterAdVisibleCount"))
                .put("postFilterDetectionNote", if (postFilterAdWasObserved && !baselineAdWasActuallyObserved)
                    "تم رصد مؤشر إعلان بعد تشغيل الحجب، لكن مرحلة ما قبل الحجب لم تثبت ظهور إعلان؛ لا يمكن وصفه بأنه إعلان استمر من قبل الحجب."
                    else "")
            item.put("outcome", when {
                verified -> if (repeatedCompleteAbsence) "AD_NOT_DISPLAYED_CONFIRMED_IN_TESTED_APP" else "AD_BLOCKING_CONFIRMED_IN_TESTED_APP"
                baselineAdWasActuallyObserved && postFilterAdWasObserved -> "AD_STILL_VISIBLE_IN_TESTED_APP"
                explicitEmptyTransition && !networkHealthy -> "AD_SLOT_EMPTY_BUT_NETWORK_NOT_HEALTHY"
                else -> item.optString("outcome")
            })
            item.put("networkHealthyBeforeAndAfter", network.optBoolean("healthyInBothPhases"))
            if (verified) confirmed++
            // A post-filter impression is a real finding, but it is not a
            // before/after persistence result unless an impression was also
            // established in the baseline phase.
            if (baselineAdWasActuallyObserved && postFilterAdWasObserved) stillVisible++
        }
        comparison.put("confirmedAppCount", confirmed).put("stillVisibleAppCount", stillVisible)
            .put("networkEvidence", network)
            .put("overallVerdict", when {
                confirmed > 0 -> "AD_BLOCKING_CONFIRMED_IN_TESTED_APP"
                stillVisible > 0 -> "AD_STILL_VISIBLE_IN_TESTED_APP"
                network.optString("verdict") == "INTERNET_DEGRADED_AFTER_FILTER" ||
                    network.optString("verdict") == "INTERNET_UNAVAILABLE_BOTH_PHASES" ||
                    network.optString("verdict") == "INTERNET_SPEED_DROPPED_AFTER_FILTER" -> "NETWORK_PROBLEM_AFTER_FILTER"
                else -> "NO_AUTOMATIC_AD_REMOVAL_PROOF_YET"
            })
        return JSONObject(session.toString())
            .put("active", active != null).put("status", if (active != null) "in_progress" else "completed")
            .put("comparison", comparison)
            .put("historyCount", try { JSONArray(prefs.getString(KEY_AUTO_AD_COMPARISON_HISTORY, "[]")).length() } catch (_: Exception) { 0 })
            .put("networkComparison", network)
            .put("absenceMeansNoAds", false)
            .put("confirmationRule", "baseline_ad_visible AND (explicit_empty_slot OR five_consecutive_complete_no_ad_marker_scans_over_2500ms) AND healthy_internet_before_after AND blocked_ad_domain_match")
            .put("limitations", "يُؤكد عدم ظهور الإعلان في التطبيق المختبَر عند وجود إعلان مرصود قبل الحجب ثم خمس عمليات فحص كاملة متتالية بلا علامة إعلان لمدة 2.5 ثانية على الأقل، مع سلامة الإنترنت ورصد طلبات إعلانية محجوبة. لا يُستنتج السبب التقني أو نسبة DNS إلى التطبيق من هذه المقارنة وحدها.")
    }

    /** Summarizes automatic UI observations without treating missing accessibility nodes as proof of ad removal. */
    private fun buildAutomaticAdUiEvidence(events: JSONArray): JSONObject {
        val counts = JSONObject()
        val observations = JSONArray()
        var total = 0
        for (i in 0 until events.length()) {
            val event = events.optJSONObject(i) ?: continue
            if (event.optString("area") != "ad_ui_auto") continue
            total++
            val action = event.optString("action", "unknown")
            counts.put(action, counts.optInt(action) + 1)
        }
        return JSONObject()
            .put("observationCount", total)
            .put("adVisibleTransitions", counts.optInt("ad_visible"))
            .put("emptySlotTransitions", counts.optInt("ad_slot_empty_or_unfilled") + counts.optInt("ad_slot_empty_after_visible"))
            .put("previouslyVisibleNowNotDetectable", counts.optInt("previously_visible_now_not_detectable"))
            .put("rewardedAdActionAvailable", counts.optInt("rewarded_ad_action_available"))
            .put("scanFailures", counts.optInt("scan_failed"))
            .put("transitionCounts", counts)
            .put("observationsOmitted", true)
            .put("method", "android_accessibility_tree_no_screenshots")
            .put("absenceMeansNoAds", false)
            .put("dnsCausalityClaimed", false)
            .put("limitations", "Canvas, inaccessible WebView content, unlabeled custom views, and off-tree ad rendering may not be observable. A missing marker is not proof that ads are absent or blocked.")
    }

    /**
     * Exposes the ad-source fingerprints already captured by Accessibility and
     * the short DNS time-window tracker. DNS names remain candidates only because
     * Android's VPN packet interface does not expose the originating app UID here.
     */
    private fun buildAdSourceTraceEvidence(events: JSONArray, context: Context): JSONObject {
        val apps = JSONObject()
        val sdkTotals = JSONObject()
        val domainTotals = JSONObject()
        val recent = JSONArray()
        var traceCount = 0

        fun sdkFamily(className: String): String? {
            val value = className.lowercase()
            return when {
                "com.vungle" in value -> "Vungle SDK"
                "com.bytedance.sdk.openadsdk" in value || "com.pangle" in value ||
                    "ttfullscreen" in value || "ttrewardvideo" in value -> "ByteDance/Pangle SDK"
                "com.facebook.ads" in value || "audiencenetworkactivity" in value -> "Meta Audience Network SDK"
                "com.applovin" in value -> "AppLovin SDK"
                "com.unity3d.services" in value || "unityads" in value -> "Unity Ads SDK"
                "com.google.android.gms.ads" in value || "com.google.ads" in value -> "Google Mobile Ads SDK"
                "com.ironsource" in value -> "ironSource SDK"
                "com.mbridge" in value -> "Mintegral SDK"
                else -> null
            }
        }

        for (i in 0 until events.length()) {
            val event = events.optJSONObject(i) ?: continue
            if (event.optString("area") != "ad_source" ||
                event.optString("action") != "ad_source_trace") continue
            val detail = try { JSONObject(event.optString("detail", "{}")) } catch (_: Exception) { continue }
            traceCount++
            val pkg = detail.optString("appPackage", "unknown").ifBlank { "unknown" }
            val app = apps.optJSONObject(pkg) ?: JSONObject().put("packageName", pkg)
                .put("traceCount", 0).put("sdkFingerprints", JSONObject())
                .put("dnsDomainCandidates", JSONObject())
            app.put("traceCount", app.optInt("traceCount") + 1)
            val label = try {
                context.packageManager.getApplicationLabel(
                    context.packageManager.getApplicationInfo(pkg, 0)
                ).toString().take(100)
            } catch (_: Exception) { pkg }
            app.put("appLabel", label)

            val sourceClass = detail.optString("sourceClass")
            val eventClass = detail.optString("eventClass")
            val sdk = sdkFamily(sourceClass).let { it ?: sdkFamily(eventClass) }
            if (sdk != null) {
                val perAppSdk = app.optJSONObject("sdkFingerprints") ?: JSONObject()
                perAppSdk.put(sdk, perAppSdk.optInt(sdk) + 1)
                app.put("sdkFingerprints", perAppSdk)
                sdkTotals.put(sdk, sdkTotals.optInt(sdk) + 1)
            }

            val candidates = detail.optJSONArray("dnsCandidates") ?: JSONArray()
            val perAppDomains = app.optJSONObject("dnsDomainCandidates") ?: JSONObject()
            for (j in 0 until candidates.length()) {
                val candidate = candidates.optJSONObject(j) ?: continue
                val domain = candidate.optString("domain").lowercase()
                if (domain.isBlank()) continue
                val decisions = candidate.optString("decisions")
                val item = perAppDomains.optJSONObject(domain) ?: JSONObject()
                    .put("observedWithAdUiSignals", 0).put("blockedObservations", 0)
                    .put("allowedObservations", 0)
                item.put("observedWithAdUiSignals", item.optInt("observedWithAdUiSignals") + 1)
                if (decisions.contains("blocked")) item.put("blockedObservations", item.optInt("blockedObservations") + 1)
                if (decisions.contains("allowed")) item.put("allowedObservations", item.optInt("allowedObservations") + 1)
                item.put("latestAgeMs", candidate.optLong("latestAgeMs", -1L))
                perAppDomains.put(domain, item)

                val global = domainTotals.optJSONObject(domain) ?: JSONObject()
                    .put("apps", JSONArray()).put("observedWithAdUiSignals", 0)
                    .put("blockedObservations", 0).put("allowedObservations", 0)
                global.put("observedWithAdUiSignals", global.optInt("observedWithAdUiSignals") + 1)
                if (decisions.contains("blocked")) global.put("blockedObservations", global.optInt("blockedObservations") + 1)
                if (decisions.contains("allowed")) global.put("allowedObservations", global.optInt("allowedObservations") + 1)
                val appNames = global.optJSONArray("apps") ?: JSONArray()
                var seen = false
                for (k in 0 until appNames.length()) if (appNames.optString(k) == pkg) seen = true
                if (!seen) appNames.put(pkg)
                global.put("apps", appNames)
                domainTotals.put(domain, global)
            }
            app.put("dnsDomainCandidates", perAppDomains)
            apps.put(pkg, app)

            if (recent.length() >= 20) {
                val trimmed = JSONArray()
                for (k in 1 until recent.length()) trimmed.put(recent.get(k))
                trimmed.put(JSONObject()
                    .put("at", event.optLong("time"))
                    .put("appPackage", pkg).put("uiState", detail.optString("uiState"))
                    .put("uiConfidence", detail.optString("uiConfidence"))
                    .put("eventType", detail.optInt("eventType"))
                    .put("sourceClass", sourceClass).put("eventClass", eventClass)
                    .put("sourceViewId", detail.optString("sourceViewId"))
                    .put("sdkFingerprint", sdk ?: JSONObject.NULL)
                    .put("dnsCandidates", candidates)
                    .put("dnsWindowMs", detail.optLong("dnsWindowMs", 15000L)))
                // Replace the current recent list without retaining unbounded history.
                while (recent.length() > 0) recent.remove(0)
                for (k in 0 until trimmed.length()) recent.put(trimmed.get(k))
            } else {
                recent.put(JSONObject()
                    .put("at", event.optLong("time"))
                    .put("appPackage", pkg).put("uiState", detail.optString("uiState"))
                    .put("uiConfidence", detail.optString("uiConfidence"))
                    .put("eventType", detail.optInt("eventType"))
                    .put("sourceClass", sourceClass).put("eventClass", eventClass)
                    .put("sourceViewId", detail.optString("sourceViewId"))
                    .put("sdkFingerprint", sdk ?: JSONObject.NULL)
                    .put("dnsCandidates", candidates)
                    .put("dnsWindowMs", detail.optLong("dnsWindowMs", 15000L)))
            }
        }

        return JSONObject()
            .put("traceCount", traceCount)
            .put("trackedAppCount", apps.length())
            .put("byApplication", apps)
            .put("sdkFingerprints", sdkTotals)
            .put("dnsDomainCandidates", domainTotals)
            .put("recentTraces", recent)
            .put("dnsAttribution", "temporal_candidates_only_app_uid_unavailable")
            .put("causalityProven", false)
            .put("noScreenshot", true)
            .put("interpretation", "SDK class fingerprints identify ad components observed in the app UI. DNS domains are only time-correlated candidates, not proof that a domain supplied that ad.")
    }

    private fun visualAdTestEvidence(context: Context): JSONObject {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val tests = try { JSONArray(prefs.getString(KEY_VISUAL_TESTS, "[]")) } catch (_: Exception) { JSONArray() }
        val active = try { prefs.getString(KEY_ACTIVE_VISUAL_TEST, null)?.let { JSONObject(it) } } catch (_: Exception) { null }
        var disappeared = 0
        var stillVisible = 0
        var noAds = 0
        var inconclusive = 0
        for (i in 0 until tests.length()) {
            when (tests.optJSONObject(i)?.optString("outcome")) {
                "ads_disappeared" -> disappeared++
                "ads_still_visible" -> stillVisible++
                "no_ads_appeared" -> noAds++
                "inconclusive" -> inconclusive++
            }
        }
        return JSONObject()
            .put("completedTestCount", tests.length())
            .put("adsDisappearedCount", disappeared)
            .put("adsStillVisibleCount", stillVisible)
            .put("noAdsAppearedCount", noAds)
            .put("inconclusiveCount", inconclusive)
            .put("activeTest", active?.let { JSONObject().put("active", true).put("startedAt", it.optLong("startedAt", 0L)) } ?: JSONObject.NULL)
            .put("testDetailsOmitted", true)
            .put("evidenceType", "user_reported_visual_observation")
            .put("appIdentityNote", "The app label is user-entered; no per-app DNS attribution is claimed.")
    }

    /**
     * Cross-mode audit of route editor selections and what each runtime actually received.
     * Keep the original event journal as the source of truth; this is a compact derived view.
     */
    private fun buildRouteSelectionExecutionEvidence(events: JSONArray): JSONObject {
        val selectionChanges = JSONArray()
        val runtimeInputs = JSONArray()
        val dispatches = JSONArray()
        val conditions = JSONArray()
        val countryOncePolicyDecisions = JSONArray()
        var countryOncePolicyDecisionCount = 0
        val byMode = JSONObject()
        var selectionChangeCount = 0
        var runtimeInputCount = 0
        var dispatchCount = 0
        var conditionCount = 0
        for (i in 0 until events.length()) {
            val event = events.optJSONObject(i) ?: continue
            val area = event.optString("area")
            val action = event.optString("action")
            val detail = event.optString("detail")
            when {
                area == "route_editor" && action in setOf("step_selection_changed", "route_step_picker_selection_changed", "route_step_picker_committed") -> {
                    selectionChangeCount++
                    if (selectionChanges.length() < 120) selectionChanges.put(JSONObject()
                        .put("at", event.optLong("time")).put("action", action).put("detail", detail))
                }
                area == "route_execution" && action == "step_runtime_input_received" -> {
                    runtimeInputCount++
                    val mode = Regex("(?:^|; )mode=([^;]+)").find(detail)?.groupValues?.get(1) ?: "unknown"
                    val summary = byMode.optJSONObject(mode) ?: JSONObject()
                        .put("runtimeInputs", 0).put("dispatches", 0)
                    summary.put("runtimeInputs", summary.optInt("runtimeInputs") + 1)
                    byMode.put(mode, summary)
                    if (runtimeInputs.length() < 160) runtimeInputs.put(JSONObject()
                        .put("at", event.optLong("time")).put("mode", mode).put("detail", detail))
                }
                area == "route_execution" && action == "step_conditions_passed_dispatching" -> {
                    dispatchCount++
                    val mode = Regex("(?:^|; )mode=([^;]+)").find(detail)?.groupValues?.get(1) ?: "unknown"
                    val summary = byMode.optJSONObject(mode) ?: JSONObject()
                        .put("runtimeInputs", 0).put("dispatches", 0)
                    summary.put("dispatches", summary.optInt("dispatches") + 1)
                    byMode.put(mode, summary)
                    if (dispatches.length() < 160) dispatches.put(JSONObject()
                        .put("at", event.optLong("time")).put("mode", mode).put("detail", detail))
                }
                area == "route_condition" && action == "country_once_policy_applied" -> {
                    conditionCount++
                    countryOncePolicyDecisionCount++
                    if (countryOncePolicyDecisions.length() < 160) countryOncePolicyDecisions.put(JSONObject()
                        .put("at", event.optLong("time")).put("decision", detail))
                    if (conditions.length() < 200) conditions.put(JSONObject()
                        .put("at", event.optLong("time")).put("area", area).put("action", action).put("detail", detail))
                }
                area == "route_condition" || (area == "route_step" && action in setOf("step_disabled_by_user_selection", "step_enabled_by_user_selection", "step_started", "step_completed", "step_failed", "step_skipped")) -> {
                    conditionCount++
                    if (conditions.length() < 200) conditions.put(JSONObject()
                        .put("at", event.optLong("time")).put("area", area).put("action", action).put("detail", detail))
                }
            }
        }
        return JSONObject()
            .put("schema", "route-selection-execution-v1")
            .put("selectionChangeCount", selectionChangeCount)
            .put("selectionChanges", selectionChanges)
            .put("runtimeInputCount", runtimeInputCount)
            .put("runtimeInputsByMode", byMode)
            .put("runtimeInputs", runtimeInputs)
            .put("conditionsPassedToDispatchCount", dispatchCount)
            .put("dispatchCandidates", dispatches)
            .put("conditionEvidenceCount", conditionCount)
            .put("conditionEvidence", conditions)
            .put("countryOncePolicyDecisionCount", countryOncePolicyDecisionCount)
            .put("countryOncePolicyDecisions", countryOncePolicyDecisions)
            .put("modeNames", JSONArray().put("normal_route").put("instant_check").put("quick_test").put("vpn_profile_test"))
            .put("sectionTitle", "تحديدات المسار والفحص الفوري والاختبار السريع")
            .put("executionCompletionProven", false)
            .put("interpretation", "This section combines user selections, runtime inputs, dispatch decisions, and step lifecycle evidence for normal_route, instant_check, and quick_test (plus vpn_profile_test when used). step_started/step_completed/step_failed/step_skipped events show the recorded execution outcome; dispatch alone is not proof of completion.")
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
        val health = try { JSONObject(prefs.getString(KEY_HEALTH, "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
        val incidents = try { JSONArray(prefs.getString("incidents", "[]").orEmpty()) } catch (_: Exception) { JSONArray() }
        val snapshot = try { JSONObject(prefs.getString(KEY_LAST_SNAPSHOT, "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
        val history = try { JSONArray(prefs.getString(KEY_SNAPSHOT_HISTORY, "[]").orEmpty()) } catch (_: Exception) { JSONArray() }
        return JSONObject().put("format", "clicknoor-diagnostics-v3")
            .put("exportedAt", System.currentTimeMillis())
            .put("buildId", BuildConfig.ADMIN_BUILD_ID)
            .put("adminBuildId", BuildConfig.ADMIN_BUILD_ID)
            .put("versionCode", versionCode)
            .put("versionName", packageInfo?.versionName.orEmpty())
            .put("package", app.packageName)
            .put("runtimeHealthAtExport", JSONObject(runtimeHealth(app)))
            .put("currentSnapshot", snapshot)
            .put("snapshotHistoryCount", history.length())
            .put("featureHealth", health)
            .put("incidentCount", incidents.length())
            .put("recentIncidents", JSONArray().also { out -> for (i in (incidents.length() - 3).coerceAtLeast(0) until incidents.length()) out.put(incidents.opt(i)) })
            .put("diagnosis", buildInstantDiagnosis(events))
            .put("dnsPipelineDiagnosis", buildDnsPipelineDiagnosis(events))
            .put("adBlockingVerification", buildAdBlockingVerification(events))
            .put("visualAdTestEvidence", visualAdTestEvidence(app))
            .put("automaticAdUiEvidence", buildAutomaticAdUiEvidence(events))
            .put("automaticPostFilterAdMonitoring", postFilterAdMonitoringEvidence(app))
            .put("adSourceTraceEvidence", buildAdSourceTraceEvidence(events, app))
            .put("automaticAdComparison", automaticAdComparisonEvidence(app))
            .put("applicationDiagnosis", buildApplicationDiagnosis(events))
            .put("routeSelectionExecution", buildRouteSelectionExecutionEvidence(events))
            .put("eventCount", events.length())
            .put("eventDetailsOmitted", true)
            .put("reportMode", "compact_summary")
            .toString()
    }

    fun exportSection(context: Context, section: String): String {
        val full = JSONObject(export(context))
        val out = JSONObject()
            .put("format", "clicknoor-diagnostics-section-v1")
            .put("section", section)
            .put("exportedAt", full.optLong("exportedAt"))
            .put("buildId", full.optString("buildId"))
            .put("versionName", full.optString("versionName"))
            .put("versionCode", full.optLong("versionCode"))
            .put("package", full.optString("package"))
        fun copyKeys(vararg keys: String) {
            keys.forEach { key -> if (full.has(key)) out.put(key, full.opt(key)) }
        }
        when (section) {
            "overview" -> copyKeys("runtimeHealthAtExport", "currentSnapshot", "snapshotHistoryCount",
                "featureHealth", "incidentCount", "recentIncidents", "diagnosis", "applicationDiagnosis", "eventCount")
            "route_steps" -> copyKeys("routeSelectionExecution")
            "network" -> copyKeys("dnsPipelineDiagnosis", "diagnosis", "runtimeHealthAtExport")
            "ads" -> copyKeys("adBlockingVerification", "visualAdTestEvidence", "automaticAdUiEvidence",
                "automaticPostFilterAdMonitoring", "adSourceTraceEvidence", "automaticAdComparison")
            "events" -> out.put("recentEvents", JSONArray(recent(context, 100)))
            else -> out.put("error", "Unknown diagnostic section")
        }
        return out.toString(2)
    }

    fun recent(context: Context, count: Int = 100): String {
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
            .edit().remove(KEY_EVENTS).remove(KEY_VISUAL_TESTS).remove(KEY_ACTIVE_VISUAL_TEST)
            .remove(KEY_ACTIVE_AUTO_AD_COMPARISON).remove(KEY_LAST_AUTO_AD_COMPARISON).remove(KEY_AUTO_AD_COMPARISON_HISTORY)
            .remove(KEY_POST_FILTER_AD_EVENTS).commit()
    }
}