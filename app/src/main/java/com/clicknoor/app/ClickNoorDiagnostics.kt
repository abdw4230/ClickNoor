package com.clicknoor.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Comprehensive local diagnostic journal. Bounded and privacy-conscious:
 * never records passwords, message bodies, or arbitrary user-entered text.
 */
object ClickNoorDiagnostics {
    private const val PREFS = "clicknoor_diagnostics"
    private const val KEY_EVENTS = "events"
    private const val MAX_EVENTS = 2000
    private const val MAX_DETAIL = 240
    @Volatile private var crashHandlerInstalled = false

    @Synchronized
    fun log(context: Context, area: String, action: String, detail: String = "") {
        try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val old = try { JSONArray(prefs.getString(KEY_EVENTS, "[]")) } catch (_: Exception) { JSONArray() }
            val event = JSONObject()
                .put("time", System.currentTimeMillis())
                .put("area", area.take(40))
                .put("action", action.take(80))
                .put("detail", detail.replace(Regex("[\\r\\n\\t]"), " ").take(MAX_DETAIL))
            val next = JSONArray()
            val start = (old.length() - MAX_EVENTS + 1).coerceAtLeast(0)
            for (i in start until old.length()) next.put(old.get(i))
            next.put(event)
            prefs.edit().putString(KEY_EVENTS, next.toString()).commit()
        } catch (_: Exception) {
            // Diagnostics must never crash or block the feature being diagnosed.
        }
    }

    fun recordError(context: Context, area: String, error: Throwable) {
        val frames = error.stackTrace.take(4).joinToString(" <- ") {
            "${it.className.substringAfterLast('.') }.${it.methodName}:${it.lineNumber}"
        }
        log(context, "error:${area.take(30)}", error.javaClass.simpleName, frames)
    }

    @Synchronized
    fun installCrashCapture(context: Context) {
        if (crashHandlerInstalled) return
        try {
            val app = context.applicationContext
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                try {
                    log(app, "fatal", "uncaught_exception",
                        "thread=${thread.name}; type=${error.javaClass.simpleName}; " +
                            error.stackTrace.take(8).joinToString(" <- ") {
                                "${it.className.substringAfterLast('.') }.${it.methodName}:${it.lineNumber}"
                            })
                } catch (_: Exception) { }
                previous?.uncaughtException(thread, error)
            }
            crashHandlerInstalled = true
            log(app, "diagnostics", "crash_capture_installed")
        } catch (_: Exception) { }
    }

    fun count(context: Context): Int = events(context).length()

    fun errorCount(context: Context): Int {
        val all = events(context)
        var count = 0
        for (i in 0 until all.length()) {
            val e = all.optJSONObject(i) ?: continue
            if (e.optString("area").startsWith("error") || e.optString("area") == "fatal") count++
        }
        return count
    }

    fun recent(context: Context, count: Int = 100): String {
        val all = events(context)
        val start = (all.length() - count.coerceIn(1, MAX_EVENTS)).coerceAtLeast(0)
        val out = JSONArray()
        for (i in start until all.length()) out.put(all.get(i))
        return out.toString(2)
    }

    fun export(context: Context): String {
        val appInfo = try {
            val info = if (Build.VERSION.SDK_INT >= 33)
                context.packageManager.getPackageInfo(context.packageName, android.content.pm.PackageManager.PackageInfoFlags.of(0))
            else @Suppress("DEPRECATION") context.packageManager.getPackageInfo(context.packageName, 0)
            JSONObject().put("versionName", info.versionName ?: "unknown")
                .put("versionCode", if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong())
        } catch (_: Exception) { JSONObject() }

        val network = try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val active = cm.activeNetwork
            val caps = active?.let { cm.getNetworkCapabilities(it) }
            JSONObject()
                .put("connected", caps != null)
                .put("internet", caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true)
                .put("validated", caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true)
                .put("wifi", caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true)
                .put("cellular", caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true)
        } catch (_: Exception) { JSONObject().put("available", false) }

        return JSONObject()
            .put("format", "clicknoor-diagnostics-v2")
            .put("exportedAt", System.currentTimeMillis())
            .put("device", JSONObject().put("manufacturer", Build.MANUFACTURER)
                .put("model", Build.MODEL).put("androidRelease", Build.VERSION.RELEASE)
                .put("sdk", Build.VERSION.SDK_INT))
            .put("app", appInfo)
            .put("network", network)
            .put("eventCount", count(context))
            .put("errorCount", errorCount(context))
            .put("events", events(context))
            .toString(2)
    }

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_EVENTS).commit()
        log(context, "diagnostics", "journal_cleared")
    }

    private fun events(context: Context): JSONArray {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return try { JSONArray(prefs.getString(KEY_EVENTS, "[]")) } catch (_: Exception) { JSONArray() }
    }
}
