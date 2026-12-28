package com.clicknoor.app

import android.content.Context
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
    private const val MAX_EVENTS = 2000
    private const val MAX_DETAIL = 240
    private val observedStores = ConcurrentHashMap.newKeySet<String>()
    private val lastValues = ConcurrentHashMap<String, String>()
    @Volatile private var crashHandlerInstalled = false
    private val trackedStores = listOf(
        "clicknoor_ai_learning", "clicknoor_ai_library", "clicknoor_recording",
        "clicknoor_runtime", "clicknoor_account", "clicknoor_run_history",
        "clicknoor_ai_issues", "clicknoor_build_notices", "clicknoor_chat"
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
                    val stack = error.stackTrace.take(12).joinToString(" <- ") { it.toString() }
                    log(context, "crash", "uncaught_exception",
                        "thread=${thread.name}; type=${error.javaClass.name}; message=${error.message.orEmpty()}; stack=$stack")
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
        prefs.registerOnSharedPreferenceChangeListener { changed, key ->
            if (key.isNullOrBlank() || !isSafeKey(key)) return@registerOnSharedPreferenceChangeListener
            try {
                val id = "$store:$key"
                val after = compactValue(changed.all[key])
                val before = lastValues.put(id, after) ?: "<غير متاح قبل بدء المراقبة>"
                if (before != after) log(context, "change", "preference_changed",
                    "store=$store; key=$key; before=$before; after=$after")
            } catch (_: Exception) { }
        }
    }

    private fun isSafeKey(key: String): Boolean {
        val k = key.lowercase()
        return listOf("token", "password", "secret", "auth", "cookie", "messagebody",
            "steps", "paths", "history", "chat", "proof", "payment", "messagebody").none { it in k }
    }

    private fun compactValue(value: Any?): String {
        if (value == null) return "<null>"
        val raw = when (value) {
            is Set<*> -> value.filterNotNull().joinToString(",")
            else -> value.toString()
        }
        if (raw.length > 160) return "<large:${raw.length}:sha256=${sha256(raw)}>"
        return raw.replace(Regex("[\\r\\n\\t]"), " ").take(160)
    }

    private fun sha256(value: String): String = try {
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
            .take(8).joinToString("") { "%02x".format(it) }
    } catch (_: Exception) { "unavailable" }

    /** Compare build/device/permission/network state with the previous launch. */
    private fun captureRuntimeSnapshot(context: Context, component: String) {
        try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            val versionCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val active = cm?.activeNetwork
            val caps = if (active != null) cm?.getNetworkCapabilities(active) else null
            val snapshot = JSONObject()
                .put("versionCode", versionCode).put("versionName", info.versionName.orEmpty())
                .put("sdk", Build.VERSION.SDK_INT).put("device", Build.MANUFACTURER + "/" + Build.MODEL)
                .put("adminBuildId", BuildConfig.ADMIN_BUILD_ID)
                .put("overlayPermission", if (Build.VERSION.SDK_INT >= 23) android.provider.Settings.canDrawOverlays(context) else true)
                .put("networkInternet", caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true)
                .put("networkValidated", caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true)
                .put("vpnTransport", caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true)
            val diag = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val oldRaw = diag.getString(KEY_LAST_SNAPSHOT, null)
            if (!oldRaw.isNullOrBlank()) {
                val old = try { JSONObject(oldRaw) } catch (_: Exception) { JSONObject() }
                val keys = old.keys().asSequence().toSet() + snapshot.keys().asSequence().toSet()
                keys.sorted().forEach { key ->
                    val before = old.opt(key)?.toString() ?: "<غير مسجل>"
                    val after = snapshot.opt(key)?.toString() ?: "<غير موجود>"
                    if (before != after) log(context, "build_compare", "runtime_snapshot_changed",
                        "field=$key; before=$before; after=$after")
                }
            } else log(context, "build_compare", "baseline_created", "أُنشئت أول بصمة تشغيل؛ لا توجد بصمة سابقة للمقارنة.")
            diag.edit().putString(KEY_LAST_SNAPSHOT, snapshot.toString()).commit()
            log(context, "build_compare", "runtime_snapshot_captured",
                "versionCode=$versionCode; versionName=${info.versionName.orEmpty()}; sdk=${Build.VERSION.SDK_INT}; vpn=${caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true}")
        } catch (e: Exception) {
            log(context, "diagnostics", "snapshot_failed", e.javaClass.simpleName + ": " + e.message.orEmpty())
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
                .put("detail", detail.replace(Regex("[\\r\\n\\t]"), " ").take(MAX_DETAIL)))
            prefs.edit().putString(KEY_EVENTS, next.toString()).commit()
        } catch (_: Exception) { }
    }

    fun export(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val events = try { JSONArray(prefs.getString(KEY_EVENTS, "[]")) } catch (_: Exception) { JSONArray() }
        return JSONObject().put("format", "clicknoor-diagnostics-v2")
            .put("exportedAt", System.currentTimeMillis()).put("eventCount", events.length())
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