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
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Embedded WireGuard client. Imports provider-issued .conf profiles; never fabricates endpoints. */
class VpnHubActivity : Activity() {
    private val requestImport = 4101
    private val requestVpnConsent = 4102
    private var pendingProfile: String? = null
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
        root.addView(label("مصادر مزودي VPN"))
        root.addView(action("Proton VPN — مجاني مع حساب (ملفات WireGuard)") {
            openProvider("https://account.protonvpn.com/downloads")
        })
        root.addView(action("Windscribe — ملفات WireGuard تتطلب خطة مدفوعة") {
            openProvider("https://windscribe.com/myaccount/config-generator#wireguard")
        })
        root.addView(action("طريقة إنشاء ملف Proton WireGuard") {
            openProvider("https://protonvpn.com/support/wireguard-configurations")
        })
        root.addView(action("hide.me — إعدادات WireGuard من حساب المزود") {
            openProvider("https://hide.me/en/")
        })
        root.addView(action("PrivadoVPN — ملفات WireGuard من لوحة الحساب (Premium)") {
            openProvider("https://privadovpn.com/")
        })
        root.addView(action("Mullvad — مولّد ملفات WireGuard (مدفوع)") {
            openProvider("https://mullvad.net/en/account/#/wireguard-config")
        })
        root.addView(action("IVPN — إعداد WireGuard من الحساب (مدفوع)") {
            openProvider("https://www.ivpn.net/account/")
        })
        root.addView(action("AzireVPN — مولّد WireGuard (اشتراك)") {
            openProvider("https://www.azirevpn.com/")
        })
        root.addView(action("AirVPN — مولّد إعدادات WireGuard (اشتراك)") {
            openProvider("https://airvpn.org/")
        })
        root.addView(action("Surfshark — الإعداد اليدوي WireGuard (اشتراك)") {
            openProvider("https://my.surfshark.com/vpn/manual-setup")
        })
        root.addView(label("بعد تنزيل ملف .conf صالح من حساب المزود، اضغط إضافة خادم لاستيراده. Proton يوفر خطة مجانية لكن اختيار الخوادم والتبديل فيها محدود. Windscribe وPrivadoVPN يتطلبان خطة مدفوعة لملفات الإعداد اليدوي. hide.me قد يتطلب تفعيل WireGuard/صلاحية إعدادات الحساب. Mullvad وIVPN وAzireVPN وAirVPN وSurfshark خدمات مدفوعة. إضافة المزود لا تنشئ خوادم تلقائيًا ولا تضمن عددًا معينًا من عناوين IP؛ كل عنوان خروج يجب أن يأتي من خادم حقيقي وملف صالح."))
        root.addView(action("＋ إضافة خادم WireGuard (.conf)") { chooseProfile() })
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
        }
        startActivityForResult(intent, requestImport)
    }

    @Deprecated("Uses platform document picker for API 24 compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == requestVpnConsent) {
            val profile = pendingProfile
            pendingProfile = null
            if (resultCode == RESULT_OK && profile != null) connect(profile)
            else Toast.makeText(this, "لم يتم منح إذن VPN", Toast.LENGTH_SHORT).show()
            return
        }
        if (resultCode != RESULT_OK || data?.data == null) return
        if (requestCode == requestImport) {
            try {
                val bytes = contentResolver.openInputStream(data.data!!)?.use { it.readBytes() }
                    ?: throw IllegalArgumentException("تعذر قراءة الملف")
                val parsed = Config.parse(ByteArrayInputStream(bytes))
                if (parsed.peers.isEmpty()) throw IllegalArgumentException("ملف WireGuard لا يحتوي على Peer")
                val routes = parsed.peers.flatMap { peer -> peer.allowedIps.map { it.toString() } }.toSet()
                if ("0.0.0.0/0" !in routes || "::/0" !in routes) {
                    throw IllegalArgumentException("هذا الملف لا يوجّه IPv4 وIPv6 بالكامل عبر VPN؛ رفضناه لتجنب تسرب عنوان خارج النفق")
                }
                val display = (data.data!!.lastPathSegment ?: "server").substringAfterLast('/').substringAfterLast(':')
                    .replace(Regex("[^A-Za-z0-9_.-]"), "_").take(28).ifBlank { "server" }
                val target = File(profilesDir, "${System.currentTimeMillis()}_${display}.wgenc")
                encryptToFile(target, bytes)
                Toast.makeText(this, "تم حفظ إعداد الخادم بشكل مشفر", Toast.LENGTH_LONG).show()
                refreshProfiles()
            } catch (e: Exception) {
                Toast.makeText(this, "ملف غير صالح أو غير مدعوم: ${e.message ?: "خطأ"}", Toast.LENGTH_LONG).show()
            }
        }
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
                activeProfileName = fileName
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
                activeProfileName = null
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
