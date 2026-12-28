package com.clicknoor.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Bounded HTTPS reachability monitor. Successful probes prove endpoint reachability only. */
object ClickNoorNetworkMonitor {
    private val active = AtomicBoolean(false)
    @Volatile private var executor: ScheduledExecutorService? = null

    fun start(context: Context, phase: String) {
        val app = context.applicationContext
        sample(app, phase)
        if (active.compareAndSet(false, true)) {
            val service = Executors.newSingleThreadScheduledExecutor { r ->
                Thread(r, "ClickNoorNetworkMonitor").apply { isDaemon = true }
            }
            executor = service
            service.scheduleWithFixedDelay({
                try { sample(app, "during_protection") } catch (_: Exception) { }
            }, 60, 60, TimeUnit.SECONDS)
        }
    }

    fun stop(context: Context) {
        executor?.shutdownNow()
        executor = null
        active.set(false)
        ClickNoorDiagnostics.log(context, "network_monitor", "monitor_stopped")
    }

    private fun sample(context: Context, phase: String) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork
        val caps = network?.let { cm.getNetworkCapabilities(it) }
        val transport = when {
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true -> "vpn"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "cellular"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "wifi"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "ethernet"
            else -> "unknown"
        }
        val probes = listOf("https://www.google.com/generate_204", "https://www.cloudflare.com/cdn-cgi/trace")
        var success = 0
        var latencyTotal = 0L
        val details = org.json.JSONArray()
        for (endpoint in probes) {
            var conn: HttpURLConnection? = null
            val started = SystemClock.elapsedRealtime()
            try {
                conn = (network?.openConnection(URL(endpoint)) as? HttpURLConnection)
                    ?: (URL(endpoint).openConnection() as HttpURLConnection)
                conn.connectTimeout = 4500
                conn.readTimeout = 4500
                conn.instanceFollowRedirects = false
                conn.requestMethod = "GET"
                conn.setRequestProperty("Cache-Control", "no-cache")
                val code = conn.responseCode
                val elapsed = SystemClock.elapsedRealtime() - started
                val ok = code in 200..399
                if (ok) { success++; latencyTotal += elapsed }
                details.put(org.json.JSONObject().put("host", URL(endpoint).host)
                    .put("httpCode", code).put("reachable", ok).put("latencyMs", elapsed))
            } catch (e: Exception) {
                details.put(org.json.JSONObject().put("host", URL(endpoint).host)
                    .put("reachable", false).put("error", e.javaClass.simpleName))
            } finally { conn?.disconnect() }
        }
        val latency = if (success > 0) latencyTotal / success else -1L
        var downloadMbps = -1.0
        if (phase == "before_protection" || phase == "after_protection") {
            var speedConn: HttpURLConnection? = null
            try {
                val speedUrl = URL("https://speed.cloudflare.com/__down?bytes=262144")
                speedConn = (network?.openConnection(speedUrl) as? HttpURLConnection)
                    ?: (speedUrl.openConnection() as HttpURLConnection)
                speedConn.connectTimeout = 5000
                speedConn.readTimeout = 8000
                val speedStart = SystemClock.elapsedRealtime()
                val bytes = speedConn.inputStream.use { input ->
                    val buffer = ByteArray(8192); var total = 0
                    while (total < 262144) {
                        val n = input.read(buffer, 0, minOf(buffer.size, 262144 - total))
                        if (n < 0) break
                        total += n
                    }
                    total
                }
                val elapsed = (SystemClock.elapsedRealtime() - speedStart).coerceAtLeast(1)
                if (bytes > 0) downloadMbps = bytes * 8.0 / elapsed / 1000.0
            } catch (_: Exception) {
                downloadMbps = -1.0
            } finally { speedConn?.disconnect() }
        }
        val record = org.json.JSONObject()
            .put("time", System.currentTimeMillis()).put("phase", phase).put("transport", transport)
            .put("androidValidated", caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true)
            .put("internetCapability", caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true)
            .put("httpsProbeSuccesses", success).put("httpsProbeCount", probes.size)
            .put("averageHttpsLatencyMs", latency).put("downloadMbps", downloadMbps).put("downloadTestBytes", if (downloadMbps >= 0) 262144 else 0).put("probes", details)
        val prefs = context.getSharedPreferences("clicknoor_network_monitor", Context.MODE_PRIVATE)
        val history = try { org.json.JSONArray(prefs.getString("samples", "[]")) }
            catch (_: Exception) { org.json.JSONArray() }
        val next = org.json.JSONArray()
        for (i in (history.length() - 119).coerceAtLeast(0) until history.length()) next.put(history.get(i))
        next.put(record)
        prefs.edit().putString("samples", next.toString()).putString("last_phase", phase).apply()
        ClickNoorDiagnostics.log(context, "network_monitor", "connectivity_sample",
            "phase=$phase; transport=$transport; validated=${caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true}; https=$success/${probes.size}; latencyMs=$latency")
    }
}
