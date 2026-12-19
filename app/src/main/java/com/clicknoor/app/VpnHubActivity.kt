package com.clicknoor.app

import android.app.Activity
import android.app.AlertDialog
import android.net.VpnService
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Embedded WireGuard client. Imports provider-issued .conf profiles; never fabricates endpoints. */
class VpnHubActivity : Activity() {
    private val requestImport = 4101
    private val requestVpnConsent = 4102
    private var pendingProfile: String? = null
    private var pendingAutoConnect = false
    private var pendingServerTest = false
    @Volatile private var activeProfileName: String? = null
    private lateinit var status: TextView
    private lateinit var profilesBox: LinearLayout
    private val backend by lazy { GoBackend(applicationContext) }
    private val tunnel = object : Tunnel {
        override fun getName(): String = "clicknoor"
        override fun onStateChange(newState: Tunnel.State) {
            runOnUiThread { status.text = if (newState == Tunnel.State.UP) "حالة الاتصال: متصل" else "حالة الاتصال: غير متصل" }
        }
    }
    private val profilesDir by lazy { File(filesDir, "vpn-profiles").apply { mkdirs() } }

    private fun setActiveProfile(name: String?) {
        activeProfileName = name
        getSharedPreferences("clicknoor_vpn_preflight", MODE_PRIVATE).edit().apply {
            if (name.isNullOrBlank()) remove("active_profile_name")
            else putString("active_profile_name", name)
        }.apply()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        refreshProfiles()
    }

    private fun openProvider(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(this, "تعذر فتح صفحة المزود", Toast.LENGTH_SHORT).show()
        }
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 24, 22, 24)
            setBackgroundColor(0xFF101827.toInt())
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        root.addView(TextView(this).apply {
            text = "VPN مدمج داخل ClickNoor"
            textSize = 22f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2))
        root.addView(label("محرك WireGuard يعمل داخل التطبيق. أضف ملفات إعدادات حقيقية من مزود VPN؛ كل ملف يمثل خادمًا/عنوان خروج حسب إعداد المزود."))
        status = label("حالة الاتصال: غير متصل")
        root.addView(status)
        root.addView(label("مزودو VPN المجانيون"))
        root.addView(action("Proton VPN Free — تنزيل ملف WireGuard") {
            openProvider("https://account.protonvpn.com/downloads")
        })
        root.addView(action("شرح إنشاء ملف Proton WireGuard المجاني") {
            openProvider("https://protonvpn.com/support/wireguard-configurations")
        })
        root.addView(action("Windscribe Free — التطبيق المجاني (لا يوجد ملف يدوي مجاني مضمون)") {
            openProvider("https://windscribe.com/")
        })
        root.addView(action("hide.me Free — التطبيق المجاني؛ تحقق من دعم التصدير قبل الاستيراد") {
            openProvider("https://hide.me/en/")
        })
        root.addView(action("PrivadoVPN Free — التطبيق المجاني؛ إعداد WireGuard اليدوي قد يتطلب Premium") {
            openProvider("https://privadovpn.com/")
        })
        root.addView(action("Cloudflare WARP — مجاني، لكنه ليس ملف WireGuard للاستيراد") {
            openProvider("https://1.1.1.1/")
        })
        root.addView(action("Hotspot Shield Basic — خيار مجاني عبر تطبيق المزود، وليس ملف WireGuard") {
            openProvider("https://www.hotspotshield.com/")
        })
        root.addView(label("المجاني فقط: Proton هو المصدر المؤكد هنا لتنزيل ملف WireGuard يدويًا ضمن الخطة المجانية. بقية الخدمات لها خطط مجانية، لكن لا نعرضها كخوادم قابلة للاستيراد إلا إذا وفرت ملف .conf مجانيًا صالحًا. Cloudflare WARP يستخدم تطبيق/بروتوكولًا خاصًا ولا يمكن إضافته إلى مستورد WireGuard الحالي. لا توجد عناوين IP أو خوادم مجانية جاهزة مضافة تلقائيًا."));
        root.addView(action("＋ إضافة خادم WireGuard (.conf)") { chooseProfile() })
        root.addView(action("اتصال تلقائي بأول خادم يعمل") { connectFirstHealthyProfile() })
        root.addView(action("فحص فعلي وسريع لكل الخوادم") { testAllProfiles() })
        root.addView(label("أثناء تشغيل المسار، يفحص ClickNoor إعدادات الخوادم المحفوظة في الخلفية ويجهز ترتيب الخوادم المرشحة للمسار التالي دون قطع اتصال VPN الحالي. الفحص المسبق يتحقق من الملف وDNS فقط؛ اختبار النفق وعنوان الخروج يتم عند التبديل الفعلي."))
        root.addView(action("إيقاف اتصال VPN") { disconnect() })
        root.addView(action("إعادة فحص عنوان الخروج") { verifyExitIp() })
        root.addView(label("الخوادم المحفوظة"))
        profilesBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(profilesBox, LinearLayout.LayoutParams(-1, -2))
        root.addView(label("لا توجد عناوين جاهزة أو وهمية داخل التطبيق. تحتاج ملفات إعدادات صالحة من مزود الخدمة. تُحفظ مفاتيح الاتصال مشفرة في مساحة التطبيق الخاصة."))
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun label(value: String): TextView = TextView(this).apply {
        text = value
        textSize = 14f
        setTextColor(0xFFE5E7EB.toInt())
        setPadding(4, 14, 4, 14)
    }

    private fun action(value: String, callback: () -> Unit): Button = Button(this).apply {
        text = value
        isAllCaps = false
        setOnClickListener { callback() }
        setTextColor(0xFFFFFFFF.toInt())
        setBackgroundColor(0xFF3949AB.toInt())
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.setMargins(0, 7, 0, 7)
        layoutParams = lp
    }

    private fun chooseProfile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        startActivityForResult(intent, requestImport)
    }

    @Deprecated("Uses platform document picker for API 24 compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == requestVpnConsent) {
            val profile = pendingProfile
            val autoConnect = pendingAutoConnect
            val serverTest = pendingServerTest
            pendingProfile = null
            pendingAutoConnect = false
            pendingServerTest = false
            if (resultCode == RESULT_OK) {
                if (serverTest) testAllProfiles()
                else if (autoConnect) connectFirstHealthyProfile()
                else if (profile != null) connect(profile)
                else Toast.makeText(this, "لم يتم تحديد خادم", Toast.LENGTH_SHORT).show()
            } else Toast.makeText(this, "لم يتم منح إذن VPN", Toast.LENGTH_SHORT).show()
            return
        }
        if (resultCode != RESULT_OK || data == null) return
        if (requestCode == requestImport) {
            val selectedUris = mutableListOf<Uri>()
            data.clipData?.let { clip ->
                for (index in 0 until clip.itemCount) selectedUris.add(clip.getItemAt(index).uri)
            }
            if (selectedUris.isEmpty()) data.data?.let { selectedUris.add(it) }
            if (selectedUris.isEmpty()) {
                Toast.makeText(this, "لم يتم اختيار أي ملف", Toast.LENGTH_SHORT).show()
                return
            }
            var imported = 0
            val errors = mutableListOf<String>()
            selectedUris.distinct().forEachIndexed { index, uri ->
                try {
                    importProfile(uri)
                    imported++
                } catch (e: Exception) {
                    errors.add("${index + 1}: ${e.message ?: "ملف غير صالح"}")
                }
            }
            val summary = if (imported > 0) "تم استيراد $imported ملف WireGuard وحفظه مشفرًا." else "لم يتم استيراد أي ملف صالح."
            val details = if (errors.isEmpty()) "" else "\nتعذر استيراد: " + errors.joinToString("؛ ")
            Toast.makeText(this, summary + details, Toast.LENGTH_LONG).show()
            refreshProfiles()
            VpnProfilePreflight.run(this)
        }
    }

    private fun importProfile(uri: Uri) {
        val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalArgumentException("تعذر قراءة الملف")
        val parsed = Config.parse(ByteArrayInputStream(bytes))
        if (parsed.peers.isEmpty()) throw IllegalArgumentException("ملف WireGuard لا يحتوي على Peer")
        val routes = parsed.peers.flatMap { peer -> peer.allowedIps.map { it.toString() } }.toSet()
        if ("0.0.0.0/0" !in routes || "::/0" !in routes) {
            throw IllegalArgumentException("المسار الكامل لـ IPv4 وIPv6 غير موجود")
        }
        val display = (uri.lastPathSegment ?: "server").substringAfterLast('/').substringAfterLast(':')
            .replace(Regex("[^A-Za-z0-9_.-]"), "_").take(28).ifBlank { "server" }
        val target = File(profilesDir, "${System.currentTimeMillis()}_${display}.wgenc")
        encryptToFile(target, bytes)
    }

    private fun refreshProfiles() {
        profilesBox.removeAllViews()
        val files = profilesDir.listFiles()?.filter { it.isFile && it.name.endsWith(".wgenc") }?.sortedBy { it.name } ?: emptyList()
        if (files.isEmpty()) profilesBox.addView(label("لا توجد خوادم بعد. استورد ملف WireGuard من مزود موثوق."))
        files.forEach { file ->
            val title = file.name.removeSuffix(".wgenc").substringAfter('_')
            val isActive = activeProfileName == file.name
            profilesBox.addView(label((if (isActive) "● متصل حاليًا — " else "○ ") + title))
            profilesBox.addView(action(if (isActive) "إعادة الاتصال بهذا الخادم" else "اتصال بهذا الخادم") {
                requestConnect(file.name)
            })
            profilesBox.addView(action("حذف الخادم من ClickNoor") {
                AlertDialog.Builder(this)
                    .setTitle("حذف إعداد الخادم؟")
                    .setMessage("سيتم حذف النسخة المشفرة من الهاتف. لن يؤثر ذلك على حسابك لدى مزود VPN.")
                    .setNegativeButton("إلغاء", null)
                    .setPositiveButton("حذف") { _, _ ->
                        if (activeProfileName == file.name) disconnect()
                        val deleted = file.delete()
                        if (deleted) {
                            Toast.makeText(this, "تم حذف إعداد الخادم", Toast.LENGTH_SHORT).show()
                            refreshProfiles()
                        } else {
                            Toast.makeText(this, "تعذر حذف الملف", Toast.LENGTH_SHORT).show()
                        }
                    }.show()
            })
        }
    }

    private fun requestConnect(fileName: String) {
        val consent = VpnService.prepare(this)
        if (consent != null) {
            pendingProfile = fileName
            startActivityForResult(consent, requestVpnConsent)
        } else connect(fileName)
    }

    private fun connect(fileName: String) {
        Thread {
            try {
                val raw = decryptFile(File(profilesDir, fileName))
                val config = Config.parse(ByteArrayInputStream(raw))
                val routes = config.peers.flatMap { peer -> peer.allowedIps.map { it.toString() } }.toSet()
                require("0.0.0.0/0" in routes && "::/0" in routes) { "ملف الخادم لا يوفر مسار IPv4 وIPv6 كاملًا" }
                backend.setState(tunnel, Tunnel.State.UP, config)
                setActiveProfile(fileName)
                runOnUiThread {
                    status.text = "تم تشغيل نفق WireGuard — جارٍ فحص عنوان الخروج…"
                    refreshProfiles()
                }
                verifyExitIp()
            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "فشل الاتصال: ${e.message ?: e.javaClass.simpleName}"
                    Toast.makeText(this, "تعذر تشغيل هذا الخادم. راجع الملف وحالة الخادم.", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    /** Tries imported profiles in order and stops at the first tunnel with a verified public IPv4. */
    private fun connectFirstHealthyProfile() {
        val storedFiles = profilesDir.listFiles()?.filter { it.isFile && it.name.endsWith(".wgenc") }?.sortedBy { it.name } ?: emptyList()
        val preferredNames = VpnProfilePreflight.preferredOrder(this, storedFiles.map { it.name })
        val byName = storedFiles.associateBy { it.name }
        val files = preferredNames.mapNotNull { byName[it] }
        if (files.isEmpty()) {
            Toast.makeText(this, "استورد ملفات VPN مجانية صالحة أولًا", Toast.LENGTH_LONG).show()
            return
        }
        val consent = VpnService.prepare(this)
        if (consent != null) {
            pendingProfile = null
            pendingAutoConnect = true
            startActivityForResult(consent, requestVpnConsent)
            return
        }
        status.text = "جارٍ تجربة الخوادم المحفوظة بالتتابع…"
        Thread {
            var lastError = "لم ينجح أي خادم"
            var connected = false
            for (file in files) {
                try {
                    val raw = decryptFile(file)
                    val config = Config.parse(ByteArrayInputStream(raw))
                    val routes = config.peers.flatMap { peer -> peer.allowedIps.map { it.toString() } }.toSet()
                    require("0.0.0.0/0" in routes && "::/0" in routes) { "المسار الكامل لـ IPv4 وIPv6 غير موجود" }
                    try { backend.setState(tunnel, Tunnel.State.DOWN, null) } catch (_: Exception) { }
                    backend.setState(tunnel, Tunnel.State.UP, config)
                    var ip: String? = null
                    var probeError: Exception? = null
                    for (attempt in 0 until 3) {
                        try {
                            ip = fetchPublicIpv4()
                            if (!ip.isNullOrBlank()) break
                        } catch (e: Exception) {
                            probeError = e
                            Thread.sleep(1800)
                        }
                    }
                    require(!ip.isNullOrBlank()) { probeError?.message ?: "تعذر التحقق من عنوان الخروج" }
                    setActiveProfile(file.name)
                    connected = true
                    runOnUiThread {
                        status.text = "اتصال تلقائي ناجح عبر: " + file.name.removeSuffix(".wgenc") + "\nعنوان IPv4 العام المرصود: " + ip
                        refreshProfiles()
                    }
                    break
                } catch (e: Exception) {
                    lastError = e.message ?: e.javaClass.simpleName
                    try { backend.setState(tunnel, Tunnel.State.DOWN, null) } catch (_: Exception) { }
                }
            }
            if (!connected) {
                setActiveProfile(null)
                runOnUiThread {
                    status.text = "لم يتم العثور على خادم يعمل. آخر خطأ: " + lastError
                    refreshProfiles()
                }
            }
        }.start()
    }

    /**
     * User-invoked sequential quality test. Each imported profile is connected one at a time,
     * measured, then the previously active profile is restored. This is a pre-run diagnostic,
     * not per-route IP rotation.
     */
    @Volatile private var runningServerTest = false

    private data class ServerTestResult(
        val name: String,
        val ip: String?,
        val latencyMs: Long?,
        val downloadMbps: Double?,
        val error: String?
    )

    private fun testAllProfiles() {
        if (runningServerTest) {
            Toast.makeText(this, "اختبار الخوادم يعمل بالفعل", Toast.LENGTH_SHORT).show()
            return
        }
        val files = profilesDir.listFiles()?.filter { it.isFile && it.name.endsWith(".wgenc") }?.sortedBy { it.name }.orEmpty()
        if (files.isEmpty()) {
            Toast.makeText(this, "استورد ملفات WireGuard أولًا", Toast.LENGTH_LONG).show()
            return
        }
        val consent = VpnService.prepare(this)
        if (consent != null) {
            pendingProfile = null
            pendingAutoConnect = false
            pendingServerTest = true
            startActivityForResult(consent, requestVpnConsent)
            return
        }
        val previous = activeProfileName
        runningServerTest = true
        status.text = "بدأ الفحص الفعلي: سيتم اختبار كل خادم بالتتابع وقد ينقطع الإنترنت لحظيًا أثناء التبديل."
        Thread {
            val results = mutableListOf<ServerTestResult>()
            try {
                files.forEachIndexed { index, file ->
                    runOnUiThread { status.text = "اختبار الخادم ${index + 1}/${files.size}: ${file.name.removeSuffix(".wgenc")}" }
                    try {
                        val raw = decryptFile(file)
                        val config = Config.parse(ByteArrayInputStream(raw))
                        val routes = config.peers.flatMap { peer -> peer.allowedIps.map { it.toString() } }.toSet()
                        require("0.0.0.0/0" in routes && "::/0" in routes) { "المسار الكامل غير متوفر" }
                        try { backend.setState(tunnel, Tunnel.State.DOWN, null) } catch (_: Exception) { }
                        backend.setState(tunnel, Tunnel.State.UP, config)
                        setActiveProfile(file.name)

                        var ip: String? = null
                        var latency: Long? = null
                        var lastError: String? = null
                        // Brief real tunnel readiness check, with bounded retries.
                        repeat(3) {
                            if (ip == null) {
                                try {
                                    val started = System.nanoTime()
                                    ip = fetchPublicIpv4()
                                    latency = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
                                } catch (e: Exception) {
                                    lastError = e.message ?: "تعذر الوصول"
                                    Thread.sleep(900)
                                }
                            }
                        }
                        if (ip == null) throw IllegalStateException(lastError ?: "لم يستجب الخادم")
                        val speed = measureSmallDownloadMbps()
                        results.add(ServerTestResult(file.name, ip, latency, speed, null))
                    } catch (e: Exception) {
                        results.add(ServerTestResult(file.name, null, null, null, e.message ?: e.javaClass.simpleName))
                        try { backend.setState(tunnel, Tunnel.State.DOWN, null) } catch (_: Exception) { }
                    }
                }
            } finally {
                // Restore the user's previous VPN choice; otherwise leave VPN disconnected.
                try {
                    val restore = previous?.let { name -> files.firstOrNull { it.name == name } }
                    if (restore != null) {
                        val raw = decryptFile(restore)
                        backend.setState(tunnel, Tunnel.State.UP, Config.parse(ByteArrayInputStream(raw)))
                        setActiveProfile(restore.name)
                    } else {
                        backend.setState(tunnel, Tunnel.State.DOWN, null)
                        setActiveProfile(null)
                    }
                } catch (_: Exception) {
                    setActiveProfile(null)
                    try { backend.setState(tunnel, Tunnel.State.DOWN, null) } catch (_: Exception) { }
                }
                runningServerTest = false
                val uniqueIps = results.mapNotNull { it.ip }.distinct().size
                val report = buildString {
                    append("نتيجة فحص الخوادم\\n")
                    append("تم اختبار: ${results.size} من ${files.size}\\n")
                    append("عناوين الخروج العامة المختلفة المرصودة: $uniqueIps\\n\\n")
                    results.forEachIndexed { i, row ->
                        append("${i + 1}) ${row.name.removeSuffix(".wgenc")}\\n")
                        if (row.ip != null) {
                            append("IP: ${row.ip} | الاستجابة: ${row.latencyMs} ms")
                            if (row.downloadMbps != null) append(" | تنزيل تقريبي: ${String.format(Locale.US, "%.2f", row.downloadMbps)} Mbps")
                            append("\\n")
                        } else append("فشل: ${row.error}\\n")
                    }
                    append("\\nالسرعة تقديرية بعينة تنزيل صغيرة وتتأثر بالشبكة ومزود القياس.")
                }
                getSharedPreferences("clicknoor_vpn_preflight", MODE_PRIVATE).edit()
                    .putString("last_server_quality_report", report)
                    .putLong("last_server_quality_at", System.currentTimeMillis()).apply()
                runOnUiThread {
                    status.text = "انتهى فحص الخوادم. تم رصد $uniqueIps عنوان خروج مختلف."
                    refreshProfiles()
                    AlertDialog.Builder(this)
                        .setTitle("تقرير جودة الخوادم")
                        .setMessage(report)
                        .setPositiveButton("حسنًا", null)
                        .show()
                }
            }
        }.start()
    }

    /** Downloads at most 256 KiB over the active tunnel to estimate throughput without a large data charge. */
    private fun measureSmallDownloadMbps(): Double {
        val client = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
        val request = Request.Builder().url("https://speed.cloudflare.com/__down?bytes=262144").get().build()
        val started = System.nanoTime()
        var total = 0L
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("فشل اختبار التنزيل HTTP ${response.code}")
            val stream = response.body?.byteStream() ?: throw IllegalStateException("استجابة التنزيل فارغة")
            stream.use { input ->
                val buffer = ByteArray(8192)
                while (total < 262144L) {
                    val count = input.read(buffer, 0, minOf(buffer.size.toLong(), 262144L - total).toInt())
                    if (count <= 0) break
                    total += count
                }
            }
        }
        if (total == 0L) throw IllegalStateException("لم تصل بيانات اختبار السرعة")
        val seconds = (System.nanoTime() - started).coerceAtLeast(1L) / 1_000_000_000.0
        return (total * 8.0 / seconds) / 1_000_000.0
    }

    private fun fetchPublicIpv4(): String {
        val client = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()
        val request = Request.Builder().url("https://api.ipify.org").get().build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("فشل التحقق من IP (HTTP " + response.code + ")")
            val value = response.body?.string()?.trim().orEmpty()
            require(value.matches(Regex("^(?:[0-9]{1,3}\\.){3}[0-9]{1,3}$"))) { "استجابة عنوان IP غير صالحة" }
            value
        }
    }

    private fun verifyExitIp() {
        Thread {
            try {
                val client = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()
                val request = Request.Builder().url("https://api.ipify.org").get().build()
                val ip = client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IllegalStateException("فشل التحقق من IP")
                    response.body?.string()?.trim().orEmpty()
                }
                runOnUiThread { status.text = "متصل عبر WireGuard\nعنوان الخروج المرصود: $ip" }
            } catch (_: Exception) {
                runOnUiThread { status.text = "نفق WireGuard بدأ، لكن تعذر التحقق من عنوان الخروج. لا تعتبر الاتصال متحققًا." }
            }
        }.start()
    }

    private fun disconnect() {
        Thread {
            try {
                backend.setState(tunnel, Tunnel.State.DOWN, null)
                setActiveProfile(null)
                runOnUiThread {
                    status.text = "حالة الاتصال: غير متصل"
                    refreshProfiles()
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "تعذر إيقاف الاتصال: ${e.message ?: "خطأ"}" }
            }
        }.start()
    }

    private fun getOrCreateKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val alias = "clicknoor_vpn_profiles_v1"
        val existing = store.getKey(alias, null)
        if (existing is SecretKey) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }

    private fun encryptToFile(file: File, plain: ByteArray) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(plain)
        FileOutputStream(file).use { it.write(cipher.iv); it.write(encrypted) }
    }

    private fun decryptFile(file: File): ByteArray {
        val bytes = FileInputStream(file).use { it.readBytes() }
        require(bytes.size > 12) { "ملف إعداد الخادم تالف" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        return cipher.doFinal(bytes.copyOfRange(12, bytes.size))
    }
}
