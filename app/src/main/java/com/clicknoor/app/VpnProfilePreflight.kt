package com.clicknoor.app

import android.content.Context
import android.net.VpnService
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Bounded real-tunnel quality check, run once before route playback. */
object VpnProfilePreflight {
    private const val PREFS = "clicknoor_vpn_preflight"
    private const val KEY_ALIAS = "clicknoor_vpn_profiles_v1"
    private const val MAX_SCAN_MINUTES = 14L
    private const val TIMEOUT_MS = 12000
    private const val SAMPLE_BYTES = 262144

    private val tunnel = object : Tunnel {
        override fun getName(): String = "clicknoor"
        override fun onStateChange(newState: Tunnel.State) { }
    }

    private val routeTunnel = object : Tunnel {
        override fun getName(): String = "clicknoor"
        override fun onStateChange(newState: Tunnel.State) { }
    }
    @Volatile private var routeSwitchInProgress = false

    fun run(context: Context, onComplete: (() -> Unit)? = null) {
        val app = context.applicationContext
        Thread({
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val dir = File(app.filesDir, "vpn-profiles")
            val files = dir.listFiles()?.filter { it.isFile && it.name.endsWith(".wgenc") }?.sortedBy { it.name }.orEmpty()
            val deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(MAX_SCAN_MINUTES)
            val results = JSONArray()
            // Keep one record per tested profile, including repeated public IPs.
            // Repeated exit IPs are valid results and must not be discarded.
            val ready = ArrayList<String>()
            val testedProfiles = JSONArray()
            val previous = prefs.getString("active_profile_name", null)
            var backend: GoBackend? = null
            val permission = VpnService.prepare(app) == null
            var timedOut = false
            try {
                if (permission && files.isNotEmpty()) backend = GoBackend(app)
                for ((index, file) in files.withIndex()) {
                    if (System.nanoTime() >= deadline) { timedOut = true; break }
                    val row = JSONObject().put("file", file.name).put("index", index + 1)
                    try {
                        val raw = decrypt(app, file)
                        val config = Config.parse(ByteArrayInputStream(raw))
                        require(config.peers.isNotEmpty()) { "لا يوجد Peer" }
                        val routes = config.peers.flatMap { peer -> peer.allowedIps.map { it.toString() } }.toSet()
                        require("0.0.0.0/0" in routes && "::/0" in routes) { "المسار الكامل غير متوفر" }
                        val text = String(raw, Charsets.UTF_8)
                        val endpoints = Regex("(?im)^\\s*Endpoint\\s*=\\s*(\\[[^]]+\\]|[^\\s#]+)").findAll(text).map { it.groupValues[1] }.toList()
                        require(endpoints.isNotEmpty()) { "لا يوجد Endpoint" }
                        row.put("configValid", true)
                        if (backend == null) {
                            row.put("status", "config_only_permission_missing")
                            // No tunnel test is possible without VPN permission; do not mark this profile speed-tested.
                        } else {
                            try {
                                try { backend.setState(tunnel, Tunnel.State.DOWN, null) } catch (_: Exception) { }
                                backend.setState(tunnel, Tunnel.State.UP, config)
                                var ip: String? = null
                                var latency = 0L
                                var lastError: Exception? = null
                                repeat(3) {
                                    if (ip == null) {
                                        try {
                                            val start = System.nanoTime()
                                            ip = fetchPublicIpv4()
                                            latency = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
                                        } catch (e: Exception) {
                                            lastError = e
                                            Thread.sleep(700L)
                                        }
                                    }
                                }
                                if (ip == null) throw IllegalStateException(lastError?.message ?: "تعذر التحقق من النفق")
                                val speed = measureDownloadMbps()
                                row.put("tunnelConnected", true).put("publicIpv4", ip)
                                    .put("latencyMs", latency).put("downloadMbps", speed).put("status", "ready")
                                ready.add(file.name)
                                testedProfiles.put(JSONObject()
                                    .put("file", file.name)
                                    .put("publicIpv4", ip)
                                    .put("latencyMs", latency)
                                    .put("downloadMbps", speed))
                            } catch (e: Exception) {
                                row.put("tunnelConnected", false).put("status", "tunnel_failed")
                                    .put("error", e.message ?: e.javaClass.simpleName)
                                try { backend.setState(tunnel, Tunnel.State.DOWN, null) } catch (_: Exception) { }
                            }
                        }
                    } catch (e: Exception) {
                        row.put("configValid", false).put("status", "invalid")
                            .put("error", e.message ?: e.javaClass.simpleName)
                    }
                    results.put(row)
                }
            } catch (_: Exception) {
            } finally {
                try {
                    val restore = previous?.let { name -> files.firstOrNull { it.name == name } }
                    if (backend != null && restore != null && permission) {
                        backend.setState(tunnel, Tunnel.State.UP, Config.parse(ByteArrayInputStream(decrypt(app, restore))))
                    } else if (backend != null) backend.setState(tunnel, Tunnel.State.DOWN, null)
                } catch (_: Exception) {
                    try { backend?.setState(tunnel, Tunnel.State.DOWN, null) } catch (_: Exception) { }
                }
                val report = JSONObject().put("completedAt", System.currentTimeMillis())
                    .put("profileCount", files.size).put("testedCount", results.length())
                    .put("scanTimedOut", timedOut).put("tunnelPermission", permission)
                    .put("readyFiles", JSONArray(ready))
                    .put("readyProfiles", testedProfiles)
                    .put("results", results)
                prefs.edit().putString("last_result", report.toString())
                    .putString("last_server_quality_report", formatReport(results, files.size, timedOut))
                    .putLong("completed_at", System.currentTimeMillis())
                    .putLong("last_server_quality_at", System.currentTimeMillis()).apply()
                try { onComplete?.invoke() } catch (_: Exception) { }
            }
        }, "ClickNoor-VPN-Quality-Preflight").apply { isDaemon = true }.start()
    }

    /**
     * Applies the already-tested profile assigned to this route cycle.
     * No IP lookup, speed test, or duplicate-IP comparison is performed here.
     * A single Android VPN consent covers all WireGuard profile switches.
     */
    fun activateProfileForRoute(context: Context, cycleNumber: Int, onComplete: ((Boolean, String?) -> Unit)? = null) {
        val app = context.applicationContext
        Thread({
            var activatedName: String? = null
            var success = false
            try {
                val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val report = JSONObject(prefs.getString("last_result", "{}").orEmpty())
                val ready = report.optJSONArray("readyFiles") ?: JSONArray()
                val names = (0 until ready.length()).mapNotNull { ready.optString(it).takeIf(String::isNotBlank) }
                if (names.isNotEmpty() && VpnService.prepare(app) == null) {
                    val ordered = names
                    // Persistent round-robin pointer: rotation continues across separate route launches.
                    val start = prefs.getInt("next_route_profile_index", 0).coerceAtLeast(0) % ordered.size
                    val backend = GoBackend(app)
                    var lastError: Exception? = null
                    for (offset in ordered.indices) {
                        val name = ordered[(start + offset) % ordered.size]
                        try {
                            val file = File(File(app.filesDir, "vpn-profiles"), name)
                            require(file.isFile) { "ملف الخادم غير موجود: $name" }
                            val config = Config.parse(ByteArrayInputStream(decrypt(app, file)))
                            require(config.peers.isNotEmpty()) { "ملف الخادم لا يحتوي على Peer" }
                            backend.setState(routeTunnel, Tunnel.State.UP, config)
                            activatedName = name
                            val activatedIndex = (start + offset) % ordered.size
                            prefs.edit().putString("active_profile_name", name)
                                .putInt("last_route_profile_index", activatedIndex)
                                .putInt("next_route_profile_index", (activatedIndex + 1) % ordered.size)
                                .putInt("last_route_cycle_number", cycleNumber).apply()
                            success = true
                            break
                        } catch (e: Exception) {
                            lastError = e
                        }
                    }
                    if (!success && lastError != null) throw lastError
                }
            } catch (e: Exception) {
                activatedName = e.message ?: e.javaClass.simpleName
            }
            try { onComplete?.invoke(success, activatedName) } catch (_: Exception) { }
        }, "ClickNoor-VPN-Route-Rotation").apply { isDaemon = true }.start()
    }

    private fun fetchPublicIpv4(): String {
        val c = URL("https://api.ipify.org").openConnection() as HttpURLConnection
        c.connectTimeout = TIMEOUT_MS
        c.readTimeout = TIMEOUT_MS
        return try {
            c.inputStream.bufferedReader().use { it.readText().trim() }
                .also { require(it.matches(Regex("\\d{1,3}(\\.\\d{1,3}){3}"))) { "استجابة IP غير صالحة" } }
        } finally { c.disconnect() }
    }

    private fun measureDownloadMbps(): Double {
        val c = URL("https://speed.cloudflare.com/__down?bytes=" + SAMPLE_BYTES).openConnection() as HttpURLConnection
        c.connectTimeout = TIMEOUT_MS
        c.readTimeout = TIMEOUT_MS
        return try {
            val start = System.nanoTime()
            var total = 0L
            c.inputStream.use { input ->
                val buffer = ByteArray(16384)
                while (total < SAMPLE_BYTES) {
                    val n = input.read(buffer)
                    if (n <= 0) break
                    total += n
                }
            }
            require(total > 0) { "لم يتم تنزيل عينة قياس" }
            val seconds = (System.nanoTime() - start).coerceAtLeast(1L) / 1_000_000_000.0
            total * 8.0 / seconds / 1_000_000.0
        } finally { c.disconnect() }
    }

    private fun formatReport(rows: JSONArray, total: Int, timedOut: Boolean): String = buildString {
        append("فحص جودة VPN قبل تشغيل المسارات\\n")
        append("تم اختبار " + rows.length() + " من " + total)
        if (timedOut) append(" — انتهت المهلة")
        append("\\n")
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            append((i + 1).toString() + ") " + row.optString("file").removeSuffix(".wgenc") + ": ")
            if (row.optBoolean("tunnelConnected")) {
                append("متصل | " + row.optString("publicIpv4") + " | " + row.optLong("latencyMs") + " ms | ")
                append(String.format(Locale.US, "%.2f Mbps", row.optDouble("downloadMbps")))
            } else append(row.optString("status") + " " + row.optString("error"))
            append("\\n")
        }
        append("السرعة تقديرية بعينة تنزيل صغيرة.")
    }

    fun preferredOrder(context: Context, fileNames: List<String>): List<String> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val completed = prefs.getLong("completed_at", 0L)
        if (completed == 0L || System.currentTimeMillis() - completed > 30 * 60 * 1000L) return fileNames
        val ready = try {
            val a = JSONObject(prefs.getString("last_result", "{}").orEmpty()).optJSONArray("readyFiles")
            (0 until (a?.length() ?: 0)).mapNotNull { a?.optString(it)?.takeIf(String::isNotBlank) }
        } catch (_: Exception) { emptyList() }
        // Preserve the complete tested-profile sequence. Never distinct() by exit IP:
        // two different profiles may legitimately expose the same public IPv4.
        return ready.filter { it in fileNames } + fileNames.filter { it !in ready }
    }

    /** One entry per tunnel-tested profile; duplicate exit IPs are intentionally retained. */
    fun testedProfileResults(context: Context): JSONArray {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return try {
            JSONObject(prefs.getString("last_result", "{}").orEmpty())
                .optJSONArray("readyProfiles") ?: JSONArray()
        } catch (_: Exception) {
            JSONArray()
        }
    }

    private fun decrypt(context: Context, file: File): ByteArray {
        val bytes = FileInputStream(file).use { it.readBytes() }
        require(bytes.size > 12) { "ملف الإعداد مشفر/تالف" }
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = store.getKey(KEY_ALIAS, null) as? SecretKey
            ?: throw IllegalStateException("مفتاح تشفير ملفات VPN غير موجود")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        return cipher.doFinal(bytes.copyOfRange(12, bytes.size))
    }
}
