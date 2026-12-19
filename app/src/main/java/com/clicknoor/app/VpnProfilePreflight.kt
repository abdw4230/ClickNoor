package com.clicknoor.app

import android.content.Context
import com.wireguard.config.Config
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.net.InetAddress
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Lightweight background preflight only: decrypt/parse imported profiles and resolve
 * their configured endpoint hostnames. It never brings up a second VPN tunnel.
 */
object VpnProfilePreflight {
    private const val PREFS = "clicknoor_vpn_preflight"
    private const val KEY_ALIAS = "clicknoor_vpn_profiles_v1"

    fun run(context: Context, onComplete: (() -> Unit)? = null) {
        Thread {
            val results = JSONArray()
            val validNames = ArrayList<String>()
            val dir = File(context.filesDir, "vpn-profiles")
            val files = dir.listFiles()?.filter { it.isFile && it.name.endsWith(".wgenc") }?.sortedBy { it.name }.orEmpty()
            for (file in files) {
                val row = JSONObject().put("file", file.name)
                try {
                    val raw = decrypt(context, file)
                    val config = Config.parse(ByteArrayInputStream(raw))
                    require(config.peers.isNotEmpty()) { "لا يوجد Peer" }
                    val routes = config.peers.flatMap { peer -> peer.allowedIps.map { it.toString() } }.toSet()
                    require("0.0.0.0/0" in routes && "::/0" in routes) { "المسار الكامل غير متوفر" }

                    val text = String(raw, Charsets.UTF_8)
                    val endpoints = Regex("(?im)^\\s*Endpoint\\s*=\\s*(\\[[^]]+\\]|[^\\s#]+)")
                        .findAll(text).map { it.groupValues[1].trim() }.distinct().toList()
                    require(endpoints.isNotEmpty()) { "لا يوجد Endpoint" }

                    var resolved = 0
                    val endpointSummary = JSONArray()
                    for (endpoint in endpoints) {
                        val host = if (endpoint.startsWith("[")) endpoint.substringAfter("[").substringBefore("]")
                            else endpoint.substringBeforeLast(":", endpoint)
                        val addresses = try {
                            InetAddress.getAllByName(host).map { it.hostAddress }.distinct()
                        } catch (_: Exception) { emptyList() }
                        if (addresses.isNotEmpty()) resolved++
                        endpointSummary.put(JSONObject().put("endpoint", endpoint).put("resolved", addresses.isNotEmpty())
                            .put("addressCount", addresses.size))
                    }
                    row.put("configValid", true)
                        .put("endpointResolved", resolved > 0)
                        .put("endpoints", endpointSummary)
                        .put("preflight", if (resolved > 0) "ready" else "dns_unresolved")
                    if (resolved > 0) validNames.add(file.name)
                } catch (e: Exception) {
                    row.put("configValid", false)
                        .put("preflight", "invalid")
                        .put("error", e.message ?: e.javaClass.simpleName)
                }
                results.put(row)
            }
            val payload = JSONObject()
                .put("completedAt", System.currentTimeMillis())
                .put("profileCount", files.size)
                .put("readyFiles", JSONArray(validNames))
                .put("results", results)
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("last_result", payload.toString())
                .putLong("completed_at", System.currentTimeMillis())
                .apply()
            onComplete?.invoke()
        }.start()
    }

    fun preferredOrder(context: Context, fileNames: List<String>): List<String> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val completed = prefs.getLong("completed_at", 0L)
        if (completed == 0L || System.currentTimeMillis() - completed > 30 * 60 * 1000L) return fileNames
        val ready = try {
            val array = JSONObject(prefs.getString("last_result", "{}").orEmpty()).optJSONArray("readyFiles")
            (0 until (array?.length() ?: 0)).mapNotNull { array?.optString(it)?.takeIf(String::isNotBlank) }
        } catch (_: Exception) { emptyList() }
        return ready.filter { it in fileNames } + fileNames.filter { it !in ready }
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
