package com.clicknoor.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Environment
import android.os.Build
import android.provider.Settings as SystemSettings
import java.io.File
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.*
import android.text.InputType
import org.json.JSONArray
import org.json.JSONObject
import okhttp3.OkHttpClient
import okhttp3.Request

// The touch barrier is configurable here and only guards active route playback.
class MainActivity : Activity() {
    private val learning by lazy { getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE) }
    private val library by lazy { getSharedPreferences("clicknoor_ai_library", MODE_PRIVATE) }
    private val bg = Color.rgb(8, 13, 30)
    private val panel = Color.rgb(20, 29, 55)
    private val panel2 = Color.rgb(29, 41, 72)
    private val accent = Color.rgb(111, 74, 230)
    private val cyan = Color.rgb(34, 176, 220)
    private val white = Color.rgb(245, 247, 255)
    private val muted = Color.rgb(163, 176, 205)
    private var exportJson: String? = null
    private var exportName = "ClickNoor-path.json"
    private var editingSavedPath: String? = null
    private var cachedThemeBitmap: android.graphics.Bitmap? = null
    private var pendingBackgroundCategory = "main"
    private var pendingGalleryExtractionFolderPicker = false

    companion object {
        private const val REQUEST_IMPORT_PATH = 7101
        private const val REQUEST_EXPORT_PATH = 7102
        private const val REQUEST_BACKGROUND_IMAGE = 7103
        private const val REQUEST_GALLERY_TREE = 7104
        private const val REQUEST_GALLERY_DISPLAY_TREE = 7110
    }

    private inner class ThemedAppAlertBuilder(context:android.content.Context):AlertDialog.Builder(context){
        override fun create():AlertDialog {
            return super.create().also { it.window?.setBackgroundDrawable(backgroundDrawable("app_dialogs")) }
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun shape(color: Int, radius: Int = 20, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (stroke != 0) setStroke(dp(1), stroke)
    }

    private var redirectingToAccount = false

    private fun requireLogin(): Boolean {
        val account = getSharedPreferences("clicknoor_account", MODE_PRIVATE)
        val token = account.getString("token", "").orEmpty()
        val user = account.getString("user", "").orEmpty()
        if (token.isNotBlank() && user.isNotBlank()) return true
        if (!redirectingToAccount) {
            redirectingToAccount = true
            startActivity(Intent(this, AccountActivity::class.java))
            finish()
        }
        return false
    }

    private var diagnosticGatePassed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Always show the read-only diagnostic center before login, permissions,
        // announcements, or any app feature is started.
        showDiagnosticEntry()
    }

    private fun continueIntoApp() {
        diagnosticGatePassed = true
        if (!requireLogin()) return
        upgradeSavedRoutesForSemanticPlayback()
        render()
        handleFailedStepEditorIntent(intent)
        window.decorView.post { checkBuildAnnouncement() }
        if (!learning.getBoolean("features_intro_seen", false)) {
            learning.edit().putBoolean("features_intro_seen", true).apply()
            window.decorView.post { showFeaturesDialog(firstLaunch = true) }
        }
    }

    private fun showDiagnosticEntry() {
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        val report = ClickNoorDiagnostics.export(this)
        val diagnosis = try { JSONObject(report).optJSONObject("diagnosis") ?: JSONObject() } catch (_: Exception) { JSONObject() }
        val issues = diagnosis.optJSONArray("issues") ?: JSONArray()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
            background = backgroundDrawable("main")
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        panel.addView(title("مركز تشخيص ClickNoor"), full())
        panel.addView(note("هذه أول شاشة عند فتح التطبيق. الفحص هنا للقراءة فقط: لا يشغّل المسارات أو الحجب أو VPN ولا يغيّر أي إعداد."), full())
        panel.addView(space(12))
        val summary = TextView(this).apply {
            text = "حالة التقييم: ${diagnosis.optString("assessment", "insufficient_evidence")}\n" +
                "الأحداث المحفوظة: ${diagnosis.optInt("eventCount", 0)}\n" +
                "الملاحظات المرصودة: ${issues.length()}\n" +
                "معرّف البناء: ${diagnosis.optString("adminBuildId", "غير متاح")}"
            textSize = 15f
            setTextColor(white)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = shape(this@MainActivity.panel, 14)
        }
        panel.addView(summary, full())
        panel.addView(space(10))
        val copy = action("نسخ التقرير الكامل", accent) {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("ClickNoor diagnostics", ClickNoorDiagnostics.export(this)))
            Toast.makeText(this, "تم نسخ تقرير التشخيص الكامل. أرسله كما هو.", Toast.LENGTH_LONG).show()
        }
        panel.addView(copy, full())
        panel.addView(space(8))
        panel.addView(action("مشاركة التقرير", cyan) {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_SUBJECT, "ClickNoor diagnostics")
                putExtra(Intent.EXTRA_TEXT, ClickNoorDiagnostics.export(this@MainActivity))
            }
            startActivity(Intent.createChooser(send, "إرسال تقرير التشخيص"))
        }, full())
        panel.addView(space(8))
        panel.addView(action("الدخول إلى التطبيق", Color.rgb(35, 135, 100)) {
            continueIntoApp()
        }, full())
        setContentView(ScrollView(this).apply {
            isFillViewport = true
            addView(panel, android.view.ViewGroup.LayoutParams(-1, -2))
        })
    }


    private fun checkBuildAnnouncement() {
        val buildId = BuildConfig.ADMIN_BUILD_ID
        if (buildId.isBlank() || buildId == "000000") return
        Thread {
            try {
                val request = Request.Builder()
                    .url("https://clicknoor-accounts.bdw423058.workers.dev/v1/config?buildId=" + Uri.encode(buildId))
                    .get().build()
                OkHttpClient().newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use
                    val config = JSONObject(response.body?.string().orEmpty())
                    val notice = config.optJSONObject("buildMessage") ?: return@use
                    val message = notice.optString("message").trim()
                    if (message.isBlank()) return@use
                    val frequency = notice.optString("frequency", "once")
                    val prefs = getSharedPreferences("clicknoor_build_notices", MODE_PRIVATE)
                    val seenKey = "seen_" + buildId
                    if (frequency == "once" && prefs.getBoolean(seenKey, false)) return@use
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        val content = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(dp(20), dp(16), dp(20), dp(8))
                            setBackgroundColor(panel)
                        }
                        val text = TextView(this).apply {
                            this.text = message
                            textSize = 16f
                            setTextColor(white)
                            autoLinkMask = android.text.util.Linkify.WEB_URLS
                            movementMethod = android.text.method.LinkMovementMethod.getInstance()
                            setPadding(0, 0, 0, dp(12))
                        }
                        content.addView(text)
                        val link = notice.optString("link_url").trim()
                        if (link.isNotBlank()) {
                            val linkView = TextView(this).apply {
                                this.text = "فتح الرابط"
                                textSize = 15f
                                setTextColor(cyan)
                                setOnClickListener {
                                    try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) } catch (_:Exception) {}
                                }
                            }
                            content.addView(linkView)
                        }
                        val builder = ThemedAppAlertBuilder(this)
                            .setTitle("رسالة من إدارة ClickNoor • " + buildId)
                            .setView(content)
                        when (notice.optString("skip_mode", "skip")) {
                            // Mandatory notices intentionally have no action buttons at all.
                            "mandatory" -> builder.setCancelable(false)
                            "close" -> builder.setPositiveButton("إغلاق", null)
                            else -> builder.setNegativeButton("تخطي", null)
                        }
                        val dialog = builder.create()
                        dialog.setCancelable(notice.optString("skip_mode", "skip") != "mandatory")
                        dialog.setCanceledOnTouchOutside(false)
                        dialog.setOnDismissListener {
                            if (frequency == "once") prefs.edit().putBoolean(seenKey, true).apply()
                        }
                        dialog.show()
                    }
                }
            } catch (_:Exception) { }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        if (!diagnosticGatePassed) return
        if (!requireLogin()) return
        if (pendingGalleryExtractionFolderPicker && hasAllFilesAccess()) {
            pendingGalleryExtractionFolderPicker = false
            browseGalleryExtractionDirectory(Environment.getExternalStorageDirectory())
        }
        render()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent == null) return
        setIntent(intent)
        handleFailedStepEditorIntent(intent)
    }

    private fun handleFailedStepEditorIntent(source: Intent?) {
        if (source?.getBooleanExtra("clicknoor_open_failed_step_editor", false) != true) return
        val index = source.getIntExtra("clicknoor_failed_step_index", -1)
        val raw = source.getStringExtra("clicknoor_failed_steps").orEmpty()
        val savedPath = source.getStringExtra("clicknoor_failed_saved_path").orEmpty().ifBlank { null }
        val captured = try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
        if (index !in 0 until captured.length()) return
        var steps = captured
        var editorIndex = index
        // Never let a temporary playback/fallback array replace the saved route in preferences.
        if (!savedPath.isNullOrBlank()) {
            val all = readLibrary()
            val full = all.optJSONArray(savedPath)
            if (full != null && full.length() > 0) {
                val failed = captured.optJSONObject(index)
                var match = -1
                if (failed != null) {
                    val stamp = failed.optLong("recordedAt", 0L)
                    if (stamp > 0L) for (i in 0 until full.length()) {
                        if (full.optJSONObject(i)?.optLong("recordedAt", 0L) == stamp) { match = i; break }
                    }
                    if (match < 0) for (i in 0 until full.length()) {
                        val candidate = full.optJSONObject(i) ?: continue
                        val sameType = candidate.optString("type", "tap") == failed.optString("type", "tap")
                        val sameText = candidate.optString("targetLabel").ifBlank { candidate.optString("text") } ==
                            failed.optString("targetLabel").ifBlank { failed.optString("text") }
                        val samePoint = kotlin.math.abs(candidate.optDouble("x", Double.NaN) - failed.optDouble("x", Double.NaN)) < 3.0 &&
                            kotlin.math.abs(candidate.optDouble("y", Double.NaN) - failed.optDouble("y", Double.NaN)) < 3.0
                        if (sameType && (sameText || samePoint)) { match = i; break }
                    }
                }
                steps = JSONArray(full.toString())
                editorIndex = if (match >= 0) match else index.coerceIn(0, steps.length() - 1)
            }
        } else {
            val current = try { JSONArray(learning.getString("steps", "[]").orEmpty()) } catch (_: Exception) { JSONArray() }
            if (current.length() > steps.length()) {
                steps = current
                editorIndex = index.coerceIn(0, steps.length() - 1)
            }
        }
        learning.edit().putString("steps", steps.toString()).putInt("stepCount", steps.length())
            .putInt("failedStepEditorIndex", editorIndex).putBoolean("manualAlternativePending", true).apply()
        window.decorView.post {
            openStepEditorAt(steps, editorIndex, savedPath)
            source.removeExtra("clicknoor_open_failed_step_editor")
        }
    }

    private fun accessibilityEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        return enabled.split(':').any {
            val component = ComponentName.unflattenFromString(it)
            component?.packageName == packageName && component.className == ClickAccessibilityService::class.java.name
        }
    }

    private fun permissionsReady() = accessibilityEnabled() && Settings.canDrawOverlays(this)

    private val backgroundCategories = listOf(
        "main" to "خلفية الصفحات الرئيسية",
        "cards" to "خلفية النوافذ والصفحات الداخلية",
        "app_dialogs" to "خلفية نوافذ التطبيق المنبثقة",
        "floating_menu" to "خلفية القائمة العائمة",
        "floating_dialogs" to "خلفية نوافذ القائمة العائمة"
    )

    private fun backgroundDrawable(category:String): android.graphics.drawable.Drawable {
        val uriText=learning.getString("bg_${category}_uri","").orEmpty()
        if(uriText.isNotBlank()){
            try{
                val bitmap=contentResolver.openInputStream(Uri.parse(uriText))?.use{BitmapFactory.decodeStream(it)}
                if(bitmap!=null)return BitmapDrawable(resources,bitmap).apply{alpha=if(category.contains("dialog")||category=="cards")190 else 155}
            }catch(_:Exception){}
        }
        val preset=learning.getInt("bg_${category}_preset",learning.getInt("appBackgroundPreset",0)).mod(6)
        val colors=arrayOf(
            intArrayOf(Color.rgb(25,92,145),Color.rgb(10,31,73)),
            intArrayOf(Color.rgb(104,48,145),Color.rgb(35,20,77)),
            intArrayOf(Color.rgb(12,116,112),Color.rgb(7,43,72)),
            intArrayOf(Color.rgb(154,65,91),Color.rgb(55,25,70)),
            intArrayOf(Color.rgb(150,91,28),Color.rgb(58,39,24)),
            intArrayOf(Color.rgb(43,94,125),Color.rgb(30,35,91))
        )
        return GradientDrawable(GradientDrawable.Orientation.TL_BR,colors[preset]).apply{
            cornerRadius=dp(if(category=="main")0 else 18).toFloat()
            if(category!="main")setStroke(dp(1),Color.rgb(58,83,128))
        }
    }

    private fun showBackgroundSettings(parent:LinearLayout){
        val box=card()
        box.addView(title("خلفيات ClickNoor المستقلة"))
        box.addView(note("كل قسم له خلفيته الخاصة؛ تغيير خلفية قسم لا يغيّر الأقسام الأخرى. يمكنك اختيار لون جاهز أو صورة من المعرض لكل قسم."))
        backgroundCategories.forEach{(key,label)->
            val section=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(10),dp(10),dp(10),dp(10));background=shape(Color.argb(65,0,0,0),12)}
            section.addView(title(label))
            val current=learning.getInt("bg_${key}_preset",learning.getInt("appBackgroundPreset",0)).mod(6)
            section.addView(note("النمط الجاهز الحالي: ${current+1}"))
            val controls=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER}
            controls.addView(action("تغيير اللون الجاهز",accent){
                val next=(learning.getInt("bg_${key}_preset",learning.getInt("appBackgroundPreset",0))+1).mod(6)
                learning.edit().putInt("bg_${key}_preset",next).remove("bg_${key}_uri").apply()
                cachedThemeBitmap=null
                Toast.makeText(this,"تم تغيير خلفية: "+label,Toast.LENGTH_SHORT).show()
                render()
            },weighted())
            controls.addView(action("اختيار من المعرض",cyan){
                pendingBackgroundCategory=key
                val pick=Intent(Intent.ACTION_OPEN_DOCUMENT).apply{addCategory(Intent.CATEGORY_OPENABLE);type="image/*";addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)}
                startActivityForResult(pick,REQUEST_BACKGROUND_IMAGE)
            },weighted())
            section.addView(controls)
            section.addView(space(6))
            box.addView(section,full())
            box.addView(space(8))
        }
        parent.addView(box,full())
        parent.addView(space(12))
    }

    private fun render() {
        ClickNoorDiagnostics.log(this, "screen", if (permissionsReady()) "home_screen_shown" else "permissions_screen_shown")
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        val ready = permissionsReady()
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            setPadding(if (ready) dp(8) else dp(20), if (ready) dp(6) else dp(22),
                if (ready) dp(8) else dp(20), if (ready) dp(6) else dp(28))
            background = backgroundDrawable("main")
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        if (!ready) {
            buildPermissionPage(page)
        } else {
            buildHomePage(page)
        }
        // Keep every screen vertically scrollable so short displays and large
        // system font settings never hide controls below the fold.
        setContentView(ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            addView(page, android.view.ViewGroup.LayoutParams(-1, -2))
        })
    }

    private fun buildHeader(parent: LinearLayout) {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), dp(7), dp(9), dp(7))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(65, 42, 155), Color.rgb(17, 100, 175))).apply {
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), Color.rgb(109, 155, 255))
            }
        }
        val logo = TextView(this).apply {
            text = "✦"
            textSize = 25f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = shape(Color.rgb(126, 83, 238), 18, Color.WHITE)
        }
        header.addView(logo, LinearLayout.LayoutParams(dp(42), dp(42)))
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
        }
        brand.addView(TextView(this).apply {
            text = "ClickNoor"
            textSize = 21f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        brand.addView(TextView(this).apply {
            text = "نقر تلقائي بذكاء"
            textSize = 10.5f
            setTextColor(Color.rgb(224, 231, 255))
        })
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        parent.addView(header, full())
    }

    private fun buildPermissionPage(parent: LinearLayout) {
        buildHeader(parent)
        parent.addView(space(24))
        parent.addView(title("قبل ما نبدأ"))
        parent.addView(note("فعّل الصلاحيتين التاليتين مرة واحدة. بعد الرجوع إلى ClickNoor ستختفي هذه الشاشة تلقائيًا وتظهر لوحة المسارات."))
        val access = card()
        access.addView(title("١ ـ خدمة إمكانية الوصول"))
        access.addView(note("مطلوبة لتنفيذ اللمسات المسجلة والتنقل بين التطبيقات."))
        access.addView(action("تفعيل إمكانية الوصول", accent) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }, full())
        parent.addView(access, full())
        parent.addView(space(14))
        val overlay = card()
        overlay.addView(title("٢ ـ الظهور فوق التطبيقات"))
        overlay.addView(note("مطلوبة لإظهار زر ClickNoor العائم أثناء استخدام التطبيقات الأخرى."))
        overlay.addView(action("السماح بالزر العائم", cyan) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName)))
        }, full())
        parent.addView(overlay, full())
        parent.addView(space(14))
        parent.addView(action("تحديث حالة الأذونات", panel2) { render() }, full())
        parent.addView(space(10))
        parent.addView(note("ClickNoor لا يستخدم تسجيل الشاشة أو التقاط الصور. يعتمد تنفيذ الخطوات على بيانات اللمس والإحداثيات وخدمات إمكانية الوصول المفعّلة."))
    }

    /**
     * Stores selected external VPN apps and country rotation preferences.
     * This is configuration only; app-specific connect/country actions must be
     * recorded and verified before automatic rotation can be enabled.
     */
    // Separate searchable allow-list: only apps explicitly selected here appear in the VPN manager.
    private fun showExternalVpnAppPicker() {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = try {
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(launcher, 0).mapNotNull { ri ->
                val ai = ri.activityInfo?.applicationInfo ?: return@mapNotNull null
                if (ai.packageName == packageName) return@mapNotNull null
                val label = ri.loadLabel(packageManager)?.toString()?.trim().orEmpty()
                if (label.isBlank()) return@mapNotNull null
                JSONObject().put("package", ai.packageName).put("label", label)
            }.distinctBy { it.optString("package") }.sortedBy { it.optString("label").lowercase() }
        } catch (_: Exception) { emptyList<JSONObject>() }
        val selected = try {
            JSONArray(learning.getString("externalVpnAppWhitelist", "[]").orEmpty()).let { arr ->
                (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }.toMutableSet()
            }
        } catch (_: Exception) { mutableSetOf<String>() }
        val search = EditText(this).apply {
            hint = "ابحث عن التطبيق بالاسم..."
            setSingleLine(true); setTextColor(white); setHintTextColor(muted)
            setPadding(dp(12), dp(10), dp(12), dp(10)); background = shape(panel2, 12)
        }
        val count = TextView(this).apply { setTextColor(cyan); textSize = 13f }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun renderResults(query: String) {
            list.removeAllViews()
            val filtered = apps.filter {
                it.optString("label").contains(query, true) || it.optString("package").contains(query, true)
            }
            count.text = "المحدد: ${selected.size} تطبيق • النتائج: ${filtered.size}"
            for (app in filtered) {
                val pkg = app.optString("package")
                val check = CheckBox(this).apply {
                    text = app.optString("label") + "  ·  " + pkg
                    isChecked = selected.contains(pkg)
                    setTextColor(white); buttonTintList = android.content.res.ColorStateList.valueOf(cyan)
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) selected.add(pkg) else selected.remove(pkg)
                        count.text = "المحدد: ${selected.size} تطبيق • النتائج: ${filtered.size}"
                    }
                }
                list.addView(check)
            }
            if (filtered.isEmpty()) list.addView(note("لا توجد تطبيقات مطابقة للبحث."))
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { renderResults(s?.toString().orEmpty()) }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        renderResults("")
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8))
            addView(note("ابحث عن تطبيقات VPN التي تريد إدارتها وحددها فقط. التطبيقات المحددة وحدها ستظهر في مدير VPN الخارجي."))
            addView(search, full()); addView(space(6)); addView(count); addView(space(6))
            addView(ScrollView(this@MainActivity).apply { addView(list) },
                LinearLayout.LayoutParams(-1, dp(380)))
        }
        ThemedAppAlertBuilder(this).setTitle("اختيار تطبيقات VPN")
            .setView(content)
            .setNegativeButton("إلغاء", null)
            .setPositiveButton("حفظ الاختيار") { _, _ ->
                val arr = JSONArray(); selected.sorted().forEach { arr.put(it) }
                learning.edit().putString("externalVpnAppWhitelist", arr.toString()).apply()
                showExternalVpnManager()
            }.show()
    }

    // External VPN profiles are stored independently of saved automation routes.
    private fun showExternalVpnManager() {
        val prefs = learning
        fun policySpinner(prefKey: String, options: List<String>, defaultIndex: Int): Spinner =
            Spinner(this@MainActivity).apply {
                adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, options)
                setSelection(prefs.getInt(prefKey, defaultIndex).coerceIn(options.indices))
            }
        val chooseServerPolicyOptions = listOf(
            "مرة واحدة فقط — لا تكرار",
            "قبل كل دولة فقط",
            "قبل كل دولة ثم قبل السيرفرات التالية",
            "قبل كل دولة وقبل كل سيرفر",
            "قبل كل سيرفر فقط"
        )
        val openPolicyOptions = listOf(
            "بعد كل دولة/سيرفر — فصل ثم إعادة اتصال إذا كان متصلًا",
            "عند الحاجة فقط — لا تلمس الاتصال إذا كان قائمًا",
            "مرة واحدة عند أول دولة/سيرفر داخل التطبيق",
            "بعد كل سيرفر فقط — تجاهل الدولة التي بلا سيرفر",
            "مرة عند أول اختيار ثم عند الحاجة فقط"
        )
        val chooseServerPolicy = policySpinner("externalVpnChooseServerPolicy", chooseServerPolicyOptions, 2)
        val openPolicy = policySpinner("externalVpnOpenPolicy", openPolicyOptions, 0)
        fun additionalVpnTapsToggle() = Button(this@MainActivity).apply {
            fun refreshLabel() {
                val enabled = prefs.getBoolean("vpnAdditionalReconnectTapsEnabled", true)
                text = if (enabled) "✓ النقرتان الإضافيتان: مفعّلتان (اضغط للإلغاء)"
                    else "⛔ النقرتان الإضافيتان: ملغيتان دائمًا (اضغط للتفعيل)"
            }
            isAllCaps = false
            refreshLabel()
            setOnClickListener {
                val enabled = !prefs.getBoolean("vpnAdditionalReconnectTapsEnabled", true)
                prefs.edit().putBoolean("vpnAdditionalReconnectTapsEnabled", enabled).apply()
                sendBroadcast(Intent(ClickAccessibilityService.VPN_CANCEL_ADDITIONAL_TAPS)
                    .setPackage(packageName).putExtra("enabled", enabled))
                refreshLabel()
                Toast.makeText(this@MainActivity,
                    if (enabled) "تم تفعيل النقرتين الإضافيتين من جديد."
                    else "تم إلغاء النقرتين الإضافيتين نهائيًا حتى تعيد تفعيلهما من مدير VPN.",
                    Toast.LENGTH_LONG).show()
            }
        }
        val saved = try { JSONArray(prefs.getString("externalVpnProfiles", "[]").orEmpty()) } catch (_: Exception) { JSONArray() }
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val chosenPackages = try {
            JSONArray(prefs.getString("externalVpnAppWhitelist", "[]").orEmpty()).let { arr ->
                (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }.toSet()
            }
        } catch (_: Exception) { emptySet<String>() }
        val allLaunchableApps = try {
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(launcher, 0).mapNotNull { ri ->
                val ai = ri.activityInfo?.applicationInfo ?: return@mapNotNull null
                if (ai.packageName == packageName) return@mapNotNull null
                val label = ri.loadLabel(packageManager)?.toString()?.trim().orEmpty()
                if (label.isBlank()) return@mapNotNull null
                JSONObject().put("package", ai.packageName).put("label", label)
            }.distinctBy { it.optString("package") }.sortedBy { it.optString("label").lowercase() }
        } catch (_: Exception) { emptyList<JSONObject>() }
        val apps = allLaunchableApps.filter { chosenPackages.contains(it.optString("package")) }
        if (apps.isEmpty()) {
            // Keep the connection-timeout setting accessible even before the user
            // selects a VPN app. Previously this early return hid the setting entirely.
            val timeoutInput = EditText(this).apply {
                setText((prefs.getLong("externalVpnServerConnectTimeoutMs", 30000L) / 1000L)
                    .coerceIn(5L, 120L).toString())
                hint = "30"
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                setSingleLine(true)
                textSize = 18f
                setTextColor(white)
                setHintTextColor(muted)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = shape(panel2, 12)
            }
            val emptyManagerContent = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(12), dp(18), dp(8))
                addView(TextView(this@MainActivity).apply {
                    text = "مهلة انتظار اتصال VPN (بالثواني)"
                    setTextColor(white)
                    textSize = 16f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                }, full())
                addView(timeoutInput, LinearLayout.LayoutParams(-1, dp(52)).apply {
                    topMargin = dp(8)
                    bottomMargin = dp(8)
                })
                addView(TextView(this@MainActivity).apply { text = "تكرار خطوة «اختر خادم»"; setTextColor(white); textSize = 15f }, full())
                addView(chooseServerPolicy, full())
                addView(note("يتحكم هذا الاختيار في مواضع إعادة استخدام نقرة «اختر خادم» داخل نسخة التنفيذ فقط."))
                addView(TextView(this@MainActivity).apply { text = "سياسة زر Open"; setTextColor(white); textSize = 15f }, full())
                addView(openPolicy, full())
                addView(note("الوضع الذكي يتجنب تبديل اتصال VPN قائم، ويستخدم Open فقط عند الحاجة."))
                addView(additionalVpnTapsToggle(), full())
                addView(TextView(this@MainActivity).apply {
                    text = "اختر مدة من 5 إلى 120 ثانية. لن يبدأ قياس السيرفر إلا بعد التأكد من اتصال VPN الحقيقي والإنترنت."
                    setTextColor(muted)
                    textSize = 13f
                }, full())
                addView(Button(this@MainActivity).apply {
                    text = "＋ اختيار تطبيقات VPN"
                    setOnClickListener { showExternalVpnAppPicker() }
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
            }
            val emptyManagerScroll = ScrollView(this).apply {
                isFillViewport = true
                addView(emptyManagerContent, LinearLayout.LayoutParams(-1, -2))
            }
            ThemedAppAlertBuilder(this).setTitle("مدير VPN الخارجي")
                .setView(emptyManagerScroll)
                .setPositiveButton("حفظ المهلة") { _, _ ->
                    val seconds = timeoutInput.text.toString().trim().toLongOrNull()
                    if (seconds == null || seconds !in 5L..120L) {
                        timeoutInput.error = "أدخل مدة من 5 إلى 120 ثانية"
                        Toast.makeText(this, "المهلة يجب أن تكون من 5 إلى 120 ثانية", Toast.LENGTH_LONG).show()
                    } else {
                        prefs.edit().putLong("externalVpnServerConnectTimeoutMs", seconds * 1000L).apply()
                        prefs.edit().putInt("externalVpnChooseServerPolicy", chooseServerPolicy.selectedItemPosition)
                            .putInt("externalVpnOpenPolicy", openPolicy.selectedItemPosition).apply()
                        Toast.makeText(this, "تم حفظ مهلة VPN وسياسات اختر خادم وOpen", Toast.LENGTH_LONG).show()
                    }
                }
                .setNegativeButton("إغلاق", null).show()
            return
        }
        val oldAssignments = try { JSONObject(prefs.getString("externalVpnPathAssignments", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
        val paths = try { JSONObject(library.getString("paths", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
        val pathNames = mutableListOf("— اختر مسار التطبيق —")
        val it = paths.keys(); while (it.hasNext()) pathNames.add(it.next())
        pathNames.subList(1, pathNames.size).sortBy { it.lowercase() }
        val oldSelected = try { JSONArray(prefs.getString("externalVpnProfiles", "[]").orEmpty()) } catch (_: Exception) { JSONArray() }
        val oldTested = try { JSONObject(prefs.getString("externalVpnTestedProfiles", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
        val oldQuickResults = try { JSONObject(prefs.getString("externalVpnQuickTestResults", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
        val oldPreflightResults = try { JSONObject(prefs.getString("externalVpnPreflightResults", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
        val oldCountryResults = try { JSONObject(prefs.getString("externalVpnCountryPreflightResults", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
        val countries = EditText(this).apply {
            setText(prefs.getString("externalVpnCountries", "").orEmpty())
            hint = "الدولة 1، الدولة 2، الدولة 3..."
            setTextColor(white); setHintTextColor(muted); setPadding(dp(12), dp(12), dp(12), dp(12))
            background = shape(panel2, 12); minLines = 2; maxLines = 4
        }
        val connectTimeoutSeconds = EditText(this).apply {
            setText((prefs.getLong("externalVpnServerConnectTimeoutMs", 30000L) / 1000L).coerceIn(5L, 120L).toString())
            hint = "30"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
            setTextColor(white); setHintTextColor(muted); setPadding(dp(12), dp(10), dp(12), dp(10))
            background = shape(panel2, 12)
        }
        val checks = LinkedHashMap<String, CheckBox>()
        val spinners = LinkedHashMap<String, Spinner>()
        val adBlockChecks = LinkedHashMap<String, CheckBox>()
        val savedAdBlockPolicies = try { JSONObject(prefs.getString("externalVpnAdBlockByPackage", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
        val testedLabel = LinkedHashMap<String, TextView>()
        fun save(): Boolean {
            val timeoutSeconds = connectTimeoutSeconds.text.toString().trim().toLongOrNull()
            if (timeoutSeconds == null || timeoutSeconds !in 5L..120L) {
                connectTimeoutSeconds.error = "أدخل مهلة من 5 إلى 120 ثانية"
                Toast.makeText(this, "مهلة انتظار الاتصال يجب أن تكون بين 5 و120 ثانية", Toast.LENGTH_LONG).show()
                return false
            }
            val selected = JSONArray(); val assignments = JSONObject()
            val adBlockPolicies = JSONObject()
            for (app in apps) {
                val pkg = app.optString("package")
                adBlockPolicies.put(pkg, adBlockChecks[pkg]?.isChecked ?: savedAdBlockPolicies.optBoolean(pkg, true))
                if (checks[pkg]?.isChecked == true) {
                    val route = spinners[pkg]?.selectedItem?.toString().orEmpty()
                    if (route.isBlank() || route == pathNames.first()) {
                        Toast.makeText(this, "اختر مسارًا واحدًا كاملًا لكل تطبيق محدد", Toast.LENGTH_LONG).show(); return false
                    }
                    selected.put(app); assignments.put(pkg, route)
                }
            }
            if (selected.length() == 0) { Toast.makeText(this, "اختر تطبيق VPN واحدًا على الأقل", Toast.LENGTH_LONG).show(); return false }
            // Build the country list from explicit per-step metadata.
            // Server steps carry their own country name, so their association does
            // not depend on neighboring steps or the position of Open/menu actions.
            // Legacy country-selection markers remain supported and are not removed.
            val orderedCountries = LinkedHashMap<String, String>()
            for (app in apps) {
                val pkg = app.optString("package")
                val routeName = assignments.optString(pkg).trim()
                val routeSteps = paths.optJSONArray(routeName) ?: continue
                for (stepIndex in 0 until routeSteps.length()) {
                    val routeStep = routeSteps.optJSONObject(stepIndex) ?: continue
                    val countryName = when {
                        routeStep.optBoolean("vpnServerSelectStep", false) ->
                            routeStep.optString("vpnServerCountryName").trim()
                        routeStep.optBoolean("vpnCountrySelectStep", false) ->
                            routeStep.optString("vpnCountryName").trim()
                                .ifBlank { routeStep.optString("targetLabel").trim() }
                                .ifBlank { routeStep.optString("text").trim() }
                        else -> ""
                    }
                    if (countryName.isNotBlank()) {
                        val normalized = countryName.lowercase(java.util.Locale.ROOT)
                            .replace(Regex("\\s+"), " ").trim()
                        if (!orderedCountries.containsKey(normalized)) orderedCountries[normalized] = countryName
                    }
                }
            }
            val list = orderedCountries.values.toList()
            if (list.isEmpty()) {
                Toast.makeText(this, "لم أجد خطوة محددة بعلامة «اختيار دولة VPN» داخل المسار المحدد. حدّد علامة الدولة في خطوة واحدة على الأقل ثم احفظها.", Toast.LENGTH_LONG).show()
                return false
            }
            val normalizedCountries = list.joinToString(", ")
            countries.setText(normalizedCountries)
            val retained = JSONObject()
            val retainedProfileResults = JSONObject()
            val retainedCountryResults = JSONObject()
            val oldCountries = prefs.getString("externalVpnTestedCountries", "").orEmpty()
            val keys = assignments.keys()
            while (keys.hasNext()) {
                val pkg = keys.next()
                val unchanged = oldAssignments.optString(pkg) == assignments.optString(pkg) && oldCountries == normalizedCountries
                if (unchanged && oldTested.optBoolean(pkg, false)) retained.put(pkg, true)
                if (unchanged && oldPreflightResults.has(pkg)) retainedProfileResults.put(pkg, oldPreflightResults.get(pkg))
            }
            val oldCountryResults = try { JSONObject(prefs.getString("externalVpnCountryPreflightResults", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
            val countryKeys = oldCountryResults.keys()
            while (countryKeys.hasNext()) {
                val key = countryKeys.next()
                val pkg = key.substringBefore("|")
                if (assignments.has(pkg) && oldAssignments.optString(pkg) == assignments.optString(pkg) && oldCountries == normalizedCountries) {
                    retainedCountryResults.put(key, oldCountryResults.get(key))
                }
            }
            prefs.edit().putLong("externalVpnServerConnectTimeoutMs", timeoutSeconds * 1000L)
                .putInt("externalVpnChooseServerPolicy", chooseServerPolicy.selectedItemPosition)
                .putInt("externalVpnOpenPolicy", openPolicy.selectedItemPosition)
                .putString("externalVpnProfiles", selected.toString())
                .putString("externalVpnCountries", normalizedCountries)
                .putString("externalVpnTestedCountries", normalizedCountries)
                .putString("externalVpnPathAssignments", assignments.toString())
                .putString("externalVpnAdBlockByPackage", adBlockPolicies.toString())
                .putString("externalVpnTestedProfiles", retained.toString())
                .putString("externalVpnPreflightResults", retainedProfileResults.toString())
                .putString("externalVpnCountryPreflightResults", retainedCountryResults.toString())
                .remove("externalVpnCountryPathAssignments")
                .putInt("externalVpnLastProfileIndex", -1).apply()
            return true
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(8), dp(14), dp(4))
            addView(additionalVpnTapsToggle(), full())
            addView(TextView(this@MainActivity).apply {
                text = "⚙ تكرار «اختر خادم»"
                setTextColor(white); textSize = 16f; setTypeface(typeface, android.graphics.Typeface.BOLD)
            }, full())
            addView(chooseServerPolicy, full())
            addView(note("مرة واحدة: نقرة القائمة الأولى فقط. قبل كل دولة: لا تكررها بين سيرفرات الدولة. قبل كل دولة والسيرفرات: أعد فتح القائمة عند كل انتقال. قبل كل سيرفر: افتح القائمة قبل كل سيرفر دون فتحها قبل اختيار الدولة."))
            addView(TextView(this@MainActivity).apply {
                text = "⚙ سياسة زر Open"
                setTextColor(white); textSize = 16f; setTypeface(typeface, android.graphics.Typeface.BOLD)
            }, full())
            addView(openPolicy, full())
            addView(note("الوضع الافتراضي يحافظ على الفصل ثم إعادة الاتصال بعد كل دولة/سيرفر. وضع «عند الحاجة فقط» يتخطى Open إذا كان نفق VPN قائمًا بالفعل."))
            addView(Button(this@MainActivity).apply {
                text = "＋ اختيار التطبيقات وإدارتها"
                setOnClickListener { showExternalVpnAppPicker() }
            }, full())
            addView(note("اختر مسار التطبيق فقط. سيقرأ ClickNoor علامات «اختيار دولة VPN» و«اختيار سيرفر VPN» من الخطوات نفسها وبترتيب ظهورها داخل المسار، ويتجاهل خطوات Open وفتح القوائم. لا تحتاج إلى كتابة الدول أو ترتيبها هنا، ويُقبل وجود دولة واحدة أو عدة دول، كما يُقبل عدم وجود سيرفرات."))
            addView(note("مهلة انتظار اتصال VPN الحقيقي قبل بدء قياس السيرفر (بالثواني) — من 5 إلى 120 ثانية. لا تُحسب علامة VPN وحدها اتصالًا ناجحًا."))
            addView(connectTimeoutSeconds, full())
            addView(note("الدول المستخرجة تلقائيًا من المسارات المحددة:"))
            addView(countries.apply { isFocusable = false; isFocusableInTouchMode = false; isEnabled = false }, full())
            addView(note("اختبار المسار الكامل ينفذ خطوات التطبيق والدول والسيرفرات ويتحقق من اتصال VPN والإنترنت فقط، من غير قياس سرعة. أما الفحص الفوري وفحص جميع التطبيقات فهما الفحص الحقيقي: يقيسان سرعة الإنترنت الأصلي ثم سرعة واستجابة كل سيرفر أو الدولة وحدها عند عدم وجود سيرفر."))
            addView(Button(this@MainActivity).apply {
                text = "فحص جميع تطبيقات VPN المحددة بالتتابع"
                setOnClickListener {
                    if (!save()) return@setOnClickListener
                    val selected = try { JSONArray(prefs.getString("externalVpnProfiles", "[]").orEmpty()) } catch (_: Exception) { JSONArray() }
                    val queue = JSONArray()
                    for (i in 0 until selected.length()) {
                        val pkg = selected.optJSONObject(i)?.optString("package").orEmpty()
                        if (pkg.isNotBlank()) queue.put(pkg)
                    }
                    if (queue.length() == 0) {
                        Toast.makeText(this@MainActivity, "لا توجد تطبيقات VPN محددة للفحص", Toast.LENGTH_LONG).show()
                        return@setOnClickListener
                    }
                    val firstPkg = queue.optString(0)
                    val assignments = try { JSONObject(prefs.getString("externalVpnPathAssignments", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
                    val firstRoute = assignments.optString(firstPkg, "")
                    val firstSteps = paths.optJSONArray(firstRoute)
                    if (firstSteps == null || firstSteps.length() == 0) {
                        Toast.makeText(this@MainActivity, "المسار الكامل غير موجود للتطبيق الأول", Toast.LENGTH_LONG).show()
                        return@setOnClickListener
                    }
                    // Start each full preflight with a fresh physical Wi-Fi/mobile baseline.
                    // The measured baseline is then attached to every server/country result.
                    prefs.edit().remove("externalVpnPreflightPhysicalBaseline")
                        .remove("externalVpnPreflightPhysicalBaselineAt")
                        .putString("externalVpnPreflightQueue", queue.toString()).putInt("externalVpnPreflightIndex", 0)
                        .putString("externalVpnPreflightResults", "{}").putString("externalVpnTestedProfiles", "{}")
                        .putString("externalVpnCountryPreflightResults", "{}").apply()
                    runVpnRouteTest(firstPkg, firstRoute, 0, speedInspection = true)
                    Toast.makeText(this@MainActivity, "بدأ الفحص المتتابع. اترك التطبيقات مفتوحة أثناء الاختبار.", Toast.LENGTH_LONG).show()
                }
            }, full())
            addView(Button(this@MainActivity).apply {
                text = "🔔 نتائج السيرفرات والدول — التفاصيل والتصنيف"
                setOnClickListener { showVpnServerCountryResults() }
            }, full())
            addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    for (app in apps) {
                        val pkg = app.optString("package")
                        val row = LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(8), dp(10), dp(8)); background = shape(panel2, 10)
                        }
                        val check = CheckBox(this@MainActivity).apply {
                            text = app.optString("label") + " · " + pkg
                            isChecked = (0 until oldSelected.length()).any { oldSelected.optJSONObject(it)?.optString("package") == pkg }
                            setTextColor(white); buttonTintList = android.content.res.ColorStateList.valueOf(cyan)
                        }
                        checks[pkg] = check; row.addView(check)
                        val adBlockCheck = CheckBox(this@MainActivity).apply {
                            text = "🛡️ تشغيل الحجب تلقائيًا أثناء فحص هذا التطبيق والتنقل داخله"
                            isChecked = savedAdBlockPolicies.optBoolean(pkg, true)
                            setTextColor(white)
                            buttonTintList = android.content.res.ColorStateList.valueOf(cyan)
                        }
                        adBlockChecks[pkg] = adBlockCheck
                        row.addView(adBlockCheck)
                        row.addView(TextView(this@MainActivity).apply { text = "المسار الكامل لهذا التطبيق"; setTextColor(muted) })
                        val spinner = Spinner(this@MainActivity).apply {
                            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, pathNames)
                            setSelection(pathNames.indexOf(oldAssignments.optString(pkg)).coerceAtLeast(0))
                        }
                        spinners[pkg] = spinner; row.addView(spinner)
                        val state = TextView(this@MainActivity).apply {
                            val result = oldPreflightResults.optJSONObject(pkg)
                            val passed = oldTested.optBoolean(pkg, false)
                            var countryPassed = 0
                            var countryFailed = 0
                            var latencyTotal = 0.0
                            var latencyCount = 0
                            val countryQuality = ArrayList<Triple<String, Double, String>>()
                            val countryKeys = oldCountryResults.keys()
                            while (countryKeys.hasNext()) {
                                val key = countryKeys.next()
                                if (key.startsWith("$pkg|")) {
                                    val countryResult = oldCountryResults.optJSONObject(key)
                                    if (countryResult?.optBoolean("passed", false) == true) countryPassed++ else countryFailed++
                                    val latency = countryResult?.optDouble("latencyAverageMs", -1.0) ?: -1.0
                                    if (latency > 0) { latencyTotal += latency; latencyCount++ }
                                    val score = countryResult?.optDouble("qualityScore", -1.0) ?: -1.0
                                    val countryName = countryResult?.optString("country").orEmpty().ifBlank { key.substringAfter("|") }
                                    val down = countryResult?.optDouble("downloadMbps", -1.0) ?: -1.0
                                    val up = countryResult?.optDouble("uploadMbps", -1.0) ?: -1.0
                                    val speed = if (down > 0 && up > 0) "↓" + String.format(java.util.Locale.US, "%.1f", down) + " ↑" + String.format(java.util.Locale.US, "%.1f", up) + " Mbps" else "سرعة غير مقاسة"
                                    if (score >= 0 && countryName.isNotBlank()) countryQuality.add(Triple(countryName, score, speed))
                                }
                            }
                            countryQuality.sortByDescending { it.second }
                            val bestCountriesSummary = if (countryQuality.isNotEmpty())
                                " • الأفضل حسب الجودة: " + countryQuality.take(3).mapIndexed { index, item -> "${index + 1}) ${item.first} (${item.third})" }.joinToString("، ")
                                else ""
                            val latencySummary = if (latencyCount > 0) " • متوسط الاستجابة " + (latencyTotal / latencyCount).toLong() + "ms" else ""
                            val quickResult = oldQuickResults.optJSONObject(pkg)
                            val quickSummary = if (quickResult != null) {
                                if (quickResult.optBoolean("passed", false)) " • اختبار التنقل السريع: ناجح"
                                else " • اختبار التنقل السريع: تعثر"
                            } else ""
                            text = when {
                                passed && countryPassed + countryFailed > 0 -> "✓ VPN والإنترنت — الدول: $countryPassed نجحت / $countryFailed فشلت$latencySummary$bestCountriesSummary$quickSummary"
                                passed -> "✓ اجتاز اختبار VPN والإنترنت$quickSummary"
                                result != null -> "✕ فشل آخر اختبار اتصال$quickSummary"
                                quickSummary.isNotBlank() -> quickSummary.removePrefix(" • ")
                                else -> "لم يُختبر بعد"
                            }
                            setTextColor(if (passed) cyan else if (result != null) Color.rgb(245, 130, 130) else muted)
                            textSize = 12f
                        }
                        testedLabel[pkg] = state; row.addView(state)
                        row.addView(Button(this@MainActivity).apply {
                            text = "⚡ اختبار VPN سريع — تجربة دخول الدول والسيرفرات"
                            setOnClickListener {
                                if (!check.isChecked || !save()) return@setOnClickListener
                                runVpnRouteTest(pkg, spinner.selectedItem.toString(), 0, quickRoute = true)
                            }
                        }, full())
                        row.addView(Button(this@MainActivity).apply {
                            text = "اختبار المسار الكامل — بدون قياس سرعة"
                            setOnClickListener {
                                if (!check.isChecked || !save()) return@setOnClickListener
                                runVpnRouteTest(pkg, spinner.selectedItem.toString(), 0)
                            }
                        }, full())
                        row.addView(Button(this@MainActivity).apply {
                            text = "⚡ الفحص الفوري — كل السيرفرات"
                            setOnClickListener {
                                if (!check.isChecked || !save()) return@setOnClickListener
                                runVpnRouteTest(pkg, spinner.selectedItem.toString(), 0, speedInspection = true)
                            }
                        }, full())
                        row.addView(Button(this@MainActivity).apply {
                            text = "كأن التكرار التالي — اختبر التطبيق التالي"
                            setOnClickListener {
                                if (!save()) return@setOnClickListener
                                runVpnRouteTest(pkg, spinner.selectedItem.toString(), 1)
                            }
                        }, full())
                        addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
                    }
            }, full())
        }
        val managerScroll = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(box, LinearLayout.LayoutParams(-1, -2))
        }
        val managerMaxHeight = (resources.displayMetrics.heightPixels * 0.72f).toInt()
            .coerceAtMost(dp(600)).coerceAtLeast(dp(280))
        managerScroll.layoutParams = LinearLayout.LayoutParams(-1, managerMaxHeight)
        ThemedAppAlertBuilder(this).setTitle("مدير VPN الخارجي").setView(managerScroll)
            .setNegativeButton("إغلاق", null)
            .setPositiveButton("حفظ إعدادات التطبيقات") { _, _ ->
                if (save()) Toast.makeText(this, "تم حفظ مسار واحد كامل لكل تطبيق", Toast.LENGTH_LONG).show()
            }.show()
    }

    private fun showVpnServerCountryResults() {
        val prefs = learning
        val profiles = try { JSONArray(prefs.getString("externalVpnProfiles", "[]").orEmpty()) } catch (_: Exception) { JSONArray() }
        val results = try { JSONObject(prefs.getString("externalVpnCountryPreflightResults", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
        val labels = HashMap<String, String>()
        for (i in 0 until profiles.length()) {
            val p = profiles.optJSONObject(i) ?: continue
            labels[p.optString("package")] = p.optString("label").ifBlank { p.optString("package") }
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            addView(note("تفاصيل مرتبة لكل تطبيق ودولة: اسم الدولة، واسم السيرفر حسب ترتيبه في المسار، وسرعة الاتصال، والاستجابة، والثبات، والتصنيف. إذا لم يتضمن المسار سيرفرًا ستظهر عبارة «لا يوجد سرفر»."))
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val rows = ArrayList<Triple<String, JSONObject, String>>()
        val keys = results.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val item = results.optJSONObject(key) ?: continue
            val pkg = key.substringBefore("|")
            val country = item.optString("country").ifBlank { key.substringAfter("|", "").substringBefore("|").ifBlank { "دولة غير محددة" } }
            val serverIndex = if (key.contains("|server:")) key.substringAfterLast("server:").toIntOrNull() else null
            val appName = labels[pkg].orEmpty().ifBlank { pkg }
            val sortKey = appName + "|" + country + "|" + (serverIndex ?: Int.MAX_VALUE).toString().padStart(8, '0')
            rows.add(Triple(sortKey, item, key))
        }
        rows.sortBy { it.first.lowercase(java.util.Locale.ROOT) }
        val serverRows = rows.filter { it.third.contains("|server:") }
        var strongCount = 0
        var mediumCount = 0
        var weakCount = 0
        for ((_, item, key) in serverRows) {
            val latencyValue = item.optDouble("latencyAverageMs", Double.NaN)
            val downValue = item.optDouble("downloadMbps", Double.NaN)
            val stabilityValue = item.optInt("probeSuccessPercent", 0)
            val grade = item.optString("grade").ifBlank {
                when {
                    !item.optBoolean("passed", false) -> "فشل"
                    !latencyValue.isNaN() && latencyValue < 250 && !downValue.isNaN() && downValue >= 10 && stabilityValue >= 90 -> "ممتاز"
                    !latencyValue.isNaN() && latencyValue < 400 && !downValue.isNaN() && downValue >= 5 && stabilityValue >= 80 -> "قوي"
                    !latencyValue.isNaN() && latencyValue < 700 && !downValue.isNaN() && downValue >= 2 && stabilityValue >= 60 -> "متوسط"
                    else -> "ضعيف"
                }
            }
            when (grade) {
                "ممتاز", "قوي" -> strongCount++
                "متوسط" -> mediumCount++
                else -> weakCount++
            }
        }
        list.addView(note("ملخص فحص السيرفرات: قوي " + strongCount + "  •  متوسط " + mediumCount + "  •  ضعيف " + weakCount + "  •  إجمالي السيرفرات " + serverRows.size))
        if (rows.isEmpty()) list.addView(note("لا توجد نتائج محفوظة حاليًا. شغّل الفحص لبدء تسجيل النتائج."))
        val serverOrderByCountry = HashMap<String, Int>()
        rows.forEach { (_, item, key) ->
            val pkg = key.substringBefore("|")
            val country = item.optString("country").ifBlank { key.substringAfter("|", "").substringBefore("|").ifBlank { "دولة غير محددة" } }
            val serverIndex = if (key.contains("|server:")) key.substringAfterLast("server:").toIntOrNull() else null
            val serverRaw = item.optString("unit").trim()
            val serverName = if (serverIndex != null) serverRaw.substringAfter(" / ", serverRaw).ifBlank { "سيرفر غير مسمى" } else "لا يوجد سرفر"
            val latencyValue = item.optDouble("latencyAverageMs", Double.NaN)
            val downValue = item.optDouble("downloadMbps", Double.NaN)
            val upValue = item.optDouble("uploadMbps", Double.NaN)
            val stabilityValue = item.optInt("probeSuccessPercent", 0)
            val grade = item.optString("grade").ifBlank {
                when {
                    !item.optBoolean("passed", false) -> "فشل"
                    !latencyValue.isNaN() && latencyValue < 250 && !downValue.isNaN() && downValue >= 10 && stabilityValue >= 90 -> "ممتاز"
                    !latencyValue.isNaN() && latencyValue < 400 && !downValue.isNaN() && downValue >= 5 && stabilityValue >= 80 -> "قوي"
                    !latencyValue.isNaN() && latencyValue < 700 && !downValue.isNaN() && downValue >= 2 && stabilityValue >= 60 -> "متوسط"
                    else -> "ضعيف"
                }
            }
            val gradeColor = when (grade) {
                "ممتاز", "قوي" -> Color.rgb(45, 190, 145)
                "متوسط" -> Color.rgb(230, 174, 65)
                "ضعيف", "فشل" -> Color.rgb(235, 105, 105)
                else -> cyan
            }
            val appName = labels[pkg].orEmpty().ifBlank { pkg }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = shape(panel2, 14)
            }
            val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            head.addView(TextView(this).apply {
                text = appName; setTextColor(white); textSize = 14f; typeface = Typeface.DEFAULT_BOLD
            }, LinearLayout.LayoutParams(0, -2, 1f))
            head.addView(TextView(this).apply {
                text = grade; setTextColor(gradeColor); textSize = 13f; typeface = Typeface.DEFAULT_BOLD
            })
            card.addView(head)
            card.addView(note("اسم الدولة: $country"))
            val orderKey = pkg + "|" + country
            val serverOrder = if (serverIndex != null) (serverOrderByCountry.getOrDefault(orderKey, 0) + 1).also { serverOrderByCountry[orderKey] = it } else 0
            val orderedServer = if (serverIndex != null) "السيرفر رقم $serverOrder: $serverName" else "اسم السيرفر: لا يوجد سرفر"
            card.addView(note(orderedServer))
            val latency = if (!latencyValue.isNaN() && latencyValue >= 0) String.format(java.util.Locale.US, "%.0f ms", latencyValue) else "غير متاحة"
            val down = if (!downValue.isNaN() && downValue >= 0) String.format(java.util.Locale.US, "%.1f Mbps", downValue) else "غير متاحة"
            val up = if (!upValue.isNaN() && upValue >= 0) String.format(java.util.Locale.US, "%.1f Mbps", upValue) else "غير متاحة"
            card.addView(note("سرعة VPN: تنزيل $down • رفع $up"))
            val baseDownValue = item.optDouble("baselineDownloadMbps", Double.NaN)
            val baseUpValue = item.optDouble("baselineUploadMbps", Double.NaN)
            val baseDown = if (!baseDownValue.isNaN() && baseDownValue >= 0) String.format(java.util.Locale.US, "%.1f Mbps", baseDownValue) else "غير متاحة"
            val baseUp = if (!baseUpValue.isNaN() && baseUpValue >= 0) String.format(java.util.Locale.US, "%.1f Mbps", baseUpValue) else "غير متاحة"
            card.addView(note("سرعة الإنترنت الحقيقي للجهاز بدون VPN: تنزيل $baseDown • رفع $baseUp"))
            val relative = item.optDouble("vpnVsBaseDownloadPercent", Double.NaN)
            val comparison = if (!relative.isNaN() && relative >= 0 && !baseDownValue.isNaN() && baseDownValue > 0) {
                val delta = downValue - baseDownValue
                val deltaText = (if (delta >= 0) "+" else "") + String.format(java.util.Locale.US, "%.1f Mbps", delta)
                String.format(java.util.Locale.US, "%.0f%%", relative) + " من سرعة الإنترنت الأصلي (فرق $deltaText)"
            } else "المقارنة غير متاحة لعدم اكتمال قياس السرعة"
            card.addView(note("مقارنة السيرفر بالإنترنت الحقيقي: $comparison"))
            card.addView(note("زمن الاستجابة: $latency • ثبات الاتصال: $stabilityValue%"))
            card.addView(note("التصنيف: $grade"))
            if (item.optString("failureReason").isNotBlank()) card.addView(note("سبب المشكلة: " + item.optString("failureReason")))
            if (item.optLong("checkedAt", 0L) > 0L) card.addView(note("آخر فحص: " + java.text.SimpleDateFormat("yyyy/MM/dd  HH:mm", java.util.Locale.getDefault()).format(java.util.Date(item.optLong("checkedAt")))))
            list.addView(card, full())
            list.addView(space(7))
        }
        content.addView(ScrollView(this).apply { isFillViewport = true; addView(list) }, LinearLayout.LayoutParams(-1, dp(440)))
        val dialog = ThemedAppAlertBuilder(this).setTitle("نتائج السيرفرات والدول").setView(content)
            .setPositiveButton("تحديث النتائج") { _, _ -> showVpnServerCountryResults() }
            .setNeutralButton("حذف سجل النتائج") { _, _ ->
                ThemedAppAlertBuilder(this)
                    .setTitle("حذف سجل النتائج")
                    .setMessage("سيتم حذف نتائج فحص السيرفرات والدول والتفاصيل والتصنيف فقط. لن يتم حذف التطبيقات أو المسارات أو إعدادات VPN. هل تريد المتابعة؟")
                    .setNegativeButton("إلغاء", null)
                    .setPositiveButton("حذف") { _, _ ->
                        prefs.edit().putString("externalVpnCountryPreflightResults", "{}")
                            .putString("externalVpnCountryRanking", "{}").apply()
                        Toast.makeText(this, "تم حذف سجل نتائج السيرفرات والدول", Toast.LENGTH_LONG).show()
                        showVpnServerCountryResults()
                    }.show()
            }
            .setNegativeButton("إغلاق", null)
            .create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setTextColor(Color.rgb(235, 105, 105))
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(cyan)
    }

    private fun runVpnRouteTest(pkg: String, routeName: String, nextApp: Int, quickRoute: Boolean = false, speedInspection: Boolean = false) {
        val paths = try { JSONObject(library.getString("paths", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
        var chosenPackage = pkg
        var chosenRoute = routeName
        if (nextApp == 1) {
            val profiles = try { JSONArray(learning.getString("externalVpnProfiles", "[]").orEmpty()) } catch (_: Exception) { JSONArray() }
            val assignments = try { JSONObject(learning.getString("externalVpnPathAssignments", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
            val current = (0 until profiles.length()).indexOfFirst { profiles.optJSONObject(it)?.optString("package") == pkg }
            var found = false
            for (offset in 1..profiles.length()) {
                val candidate = profiles.optJSONObject((current + offset + profiles.length()) % profiles.length())?.optString("package").orEmpty()
                val candidateRoute = assignments.optString(candidate, "")
                if (candidate.isNotBlank() && candidateRoute.isNotBlank() && (paths.optJSONArray(candidateRoute)?.length() ?: 0) > 0) {
                    chosenPackage = candidate; chosenRoute = candidateRoute; found = true; break
                }
            }
            if (!found) { Toast.makeText(this, "لا يوجد تطبيق VPN آخر له مسار كامل محفوظ", Toast.LENGTH_LONG).show(); return }
        }
        val route = paths.optJSONArray(chosenRoute)
        if (route == null || route.length() == 0) { Toast.makeText(this, "المسار غير موجود أو فارغ", Toast.LENGTH_LONG).show(); return }
        val launch = packageManager.getLaunchIntentForPackage(chosenPackage)
        if (launch == null) { Toast.makeText(this, "تعذر فتح تطبيق VPN", Toast.LENGTH_LONG).show(); return }
        ClickNoorDiagnostics.log(this, "vpn_ui", "vpn_route_request", "package=$chosenPackage; route=$chosenRoute; quickTest=$quickRoute; speedInspection=$speedInspection; nextApp=$nextApp")
        learning.edit().putString("externalVpnTestPackage", chosenPackage).putString("externalVpnTestPath", chosenRoute)
            .putString("activeReferenceRouteName", chosenRoute)
            .putBoolean("externalVpnTestPending", true).putBoolean("externalVpnTestPassed", false).apply()
        // Do not launch the external VPN here. The accessibility route engine
        // must first cycle DNS protection (and measure the physical baseline in
        // full mode), then it opens the selected VPN app at the recorded Open step.
        // Launching here bypassed the entire protection preflight.
        sendBroadcast(Intent(ClickAccessibilityService.AI_EXECUTE).setPackage(packageName)
            .putExtra("steps", route.toString()).putExtra("cycles", 1).putExtra("startIndex", 0)
            .putExtra("vpnProfileTest", !quickRoute).putExtra("vpnQuickRouteTest", quickRoute)
            .putExtra("vpnSpeedInspection", speedInspection)
            .putExtra("vpnTestPackage", chosenPackage)
            .putExtra("vpnTestCountry", "").putExtra("vpnTestNextApp", nextApp == 1))
        Toast.makeText(this, when { nextApp == 1 -> "بدأ اختبار التكرار التالي: $chosenRoute"; speedInspection -> "بدأ الفحص الحقيقي وقياس سرعة الإنترنت الأصلي والسيرفرات: $chosenRoute"; quickRoute -> "بدأ الاختبار السريع دون قياس سرعة: $chosenRoute"; else -> "بدأ اختبار المسار الكامل دون قياس سرعة: $chosenRoute" }, Toast.LENGTH_LONG).show()
    }

    private fun toggleBuiltInDnsBlocking() {
        val active = learning.getBoolean("clickNoorDnsVpnEnabled", false)
        if (active) {
            startService(Intent(this, ClickNoorDnsVpnService::class.java).setAction(ClickNoorDnsVpnService.ACTION_STOP))
            learning.edit().putBoolean("clickNoorDnsVpnEnabled", false).putString("protectionMode", "off").apply()
            Toast.makeText(this, "تم إيقاف حجب DNS المدمج. يمكن تشغيل VPN خارجي الآن.", Toast.LENGTH_LONG).show()
            render()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("تشغيل حجب DNS المدمج")
            .setMessage("سيحل ClickNoor مؤقتًا محل أي VPN آخر لأن أندرويد يسمح باتصال VPN واحد فقط. سيحجب نطاقات إعلانية عبر DNS فقط، ولا يخفي عنوان IP ولا يحجب إعلانات DNS المشفر داخل التطبيقات. عند تشغيل VPN خارجي سيتوقف هذا الحجب.")
            .setNegativeButton("إلغاء", null)
            .setPositiveButton("متابعة") { _, _ ->
                val consent = android.net.VpnService.prepare(this)
                if (consent != null) startActivityForResult(consent, 6202)
                else {
                    val intent = Intent(this, ClickNoorDnsVpnService::class.java).setAction(ClickNoorDnsVpnService.ACTION_START)
                    if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
                    learning.edit().putBoolean("clickNoorDnsVpnEnabled", true)
                        .putBoolean("clickNoorDnsVpnConsentGranted", true)
                        .putString("protectionMode", "ad_block_only").apply()
                    render()
                }
            }.show()
    }

    /** True when Android reports an active VPN as the current default network. */
    private fun isExternalVpnConnected(): Boolean {
        // ClickNoor's DNS-only tunnel must never be presented as IP hiding.
        if (learning.getBoolean("clickNoorDnsVpnEnabled", false)) return false
        return try {
            val manager = getSystemService(android.net.ConnectivityManager::class.java)
            val network = manager?.activeNetwork ?: return false
            manager.getNetworkCapabilities(network)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) == true
        } catch (_: Exception) { false }
    }

    private fun buildHomePage(parent: LinearLayout) {
        buildHeader(parent)
        parent.addView(title("لوحة التحكم"), LinearLayout.LayoutParams(-1, dp(28)))
        val issueRows = try {
            val saved = JSONArray(getSharedPreferences("clicknoor_ai_issues", MODE_PRIVATE).getString("issues", "[]").orEmpty())
            (0 until saved.length()).mapNotNull { i -> try { saved.getJSONObject(i) } catch (_: Exception) { null } }
        } catch (_: Exception) { emptyList<JSONObject>() }
        val issuesCount = issueRows.size
        val movedIssuesCount = issueRows.count { it.optString("status") == "moved" }
        val screenWidthDp = resources.configuration.screenWidthDp
        val screenHeightDp = resources.configuration.screenHeightDp
        val stabilityEnabled = learning.getBoolean("monitorUiStability", true)
        val overlayGuardEnabled = learning.getBoolean("overlayGuardEnabled", true)
        // Keep the two help entry points as the first adjacent square icon tiles.
        val cards = listOf(
            Triple("✦" to "مميزات التطبيق", Color.rgb(75, 104, 174), { showFeaturesDialog(firstLaunch = false) }),
            Triple("▤" to "طريقة الاستخدام", Color.rgb(24, 132, 151), { showUsageGuideDialog() }),
            Triple("▣" to "حفظ هذه", Color.rgb(24, 142, 128), { showLearningReviewDialog() }),
            Triple("AI" to "مساعد ClickNoor الذكي", cyan, { startActivity(Intent(this, ClickNoorChatActivity::class.java)) }),
            Triple("♙" to "الحساب والاشتراك", Color.rgb(28, 125, 155), { startActivity(Intent(this, AccountActivity::class.java)) }),
            Triple("▤" to "إدارة المسارات", Color.rgb(35, 135, 115), { showRouteFilesDialog() }),
            Triple("▧" to "إخفاء صور المعرض", Color.rgb(104, 78, 165), { showGalleryImageManager() }),
            Triple("▶" to "تشغيل المسار الحالي", Color.rgb(22, 145, 116), { runCurrentPath() }),
            Triple("✎" to "تعديل النقرات", panel2, { showStepEditor(null) }),
            Triple("＋" to (learning.getString("activeSavedPath", "").orEmpty().takeIf { it.isNotBlank() }?.let { "حفظ: $it" } ?: "حفظ المسار الحالي"), accent, { saveCurrentPathDialog() }),
            Triple("▧" to "الخلفيات", Color.rgb(91, 82, 175), { showHomeBackgroundDialog() }),
            Triple("⚠ $issuesCount" to "رسائل الأخطاء", Color.rgb(135, 48, 68), { showPathIssuesDialog() }),
            Triple("ⓘ" to "مركز تشخيص الأخطاء", Color.rgb(150, 76, 48), { showPathIssuesDialog() }),
            Triple("▤" to "سجل التشخيص الشامل", Color.rgb(25, 125, 150), { showDiagnosticsDialog() }),
            Triple("✓" to "التكرارات الناجحة", Color.rgb(25, 135, 105), { showSuccessfulCyclesDialog() }),
            Triple("↗ $movedIssuesCount" to "أخطاء الزر المنقول", Color.rgb(24, 125, 132), { showPathIssuesDialog(movedOnly = true) }),
            Triple("🔔" to "إشعارات التشغيل", Color.rgb(91, 72, 170), { showRunNotificationsDialog() }),
            Triple("⚡" to "السرعة والتكرار", Color.rgb(40, 117, 160), { showPlaybackSettingsDialog() }),
            Triple("🌐" to "مدير VPN الخارجي", Color.rgb(72, 91, 166), { showExternalVpnManager() }),
            Triple((if (learning.getBoolean("autoAndroidPermissionOnceEnabled", true)) "✓" else "○") to
                (if (learning.getBoolean("autoAndroidPermissionOnceEnabled", true)) "أذونات Android التلقائية: تعمل" else "أذونات Android التلقائية: متوقفة"),
                Color.rgb(26, 132, 112), {
                    val enabled = !learning.getBoolean("autoAndroidPermissionOnceEnabled", true)
                    learning.edit().putBoolean("autoAndroidPermissionOnceEnabled", enabled).apply()
                    Toast.makeText(this, if (enabled)
                        "سيتم التعامل تلقائيًا مع نوافذ أذونات Android العادية عند ظهورها. الأذونات الخاصة تتطلب موافقتك."
                        else "تم إيقاف التعامل التلقائي مع أذونات Android.", Toast.LENGTH_LONG).show()
                    render()
                }),
            Triple((if (stabilityEnabled) "⏸" else "▶") to (if (stabilityEnabled) "استقرار الهاتف: يعمل" else "استقرار الهاتف: متوقف"), Color.rgb(45, 112, 153), {
                learning.edit().putBoolean("monitorUiStability", !learning.getBoolean("monitorUiStability", true)).apply(); render()
            }),
            Triple((if (overlayGuardEnabled) "◉" else "○") to (if (overlayGuardEnabled) "فحص الأغطية: يعمل" else "فحص الأغطية: متوقف"), Color.rgb(22, 125, 116), {
                learning.edit().putBoolean("overlayGuardEnabled", !learning.getBoolean("overlayGuardEnabled", true)).apply(); render()
            }),
            Triple((if (learning.getBoolean("protectionAndAdBlockEnabled", true)) "🛡" else "○") to
                (if (learning.getBoolean("protectionAndAdBlockEnabled", true)) "حماية المسار عند انقطاع VPN: تعمل" else "حماية المسار عند انقطاع VPN: متوقفة"),
                Color.rgb(35, 105, 145), {
                    val enabled = !learning.getBoolean("protectionAndAdBlockEnabled", true)
                    learning.edit()
                        .putBoolean("protectionAndAdBlockEnabled", enabled)
                        .putBoolean("vpnFailClosedEnabled", enabled)
                        .apply()
                    Toast.makeText(this, if (enabled)
                        "تم تشغيل إيقاف المسار عند انقطاع VPN. هذا لا يغيّر DNS ولا يضيف حجب إعلانات داخل نفق VPN خارجي."
                        else "تم إيقاف إيقاف المسار عند انقطاع VPN. إعداد DNS في أندرويد لا يتغير تلقائيًا.",
                        Toast.LENGTH_LONG).show()
                    render()
                }),
            Triple((if (learning.getBoolean("clickNoorDnsVpnEnabled", false)) "🧱" else "○") to
                (if (learning.getBoolean("clickNoorDnsVpnEnabled", false)) "إيقاف الحجب المدمج" else "تشغيل الحجب المدمج"),
                Color.rgb(24, 125, 112), { toggleBuiltInDnsBlocking() }),
            Triple((if (learning.getBoolean("vpnManagerEnabled", true)) "🌐" else "🚫") to
                (if (learning.getBoolean("vpnManagerEnabled", true)) "إدارة VPN للمسارات: تعمل" else "إدارة VPN للمسارات: متوقفة"),
                Color.rgb(95, 75, 155), {
                    val enabled = !learning.getBoolean("vpnManagerEnabled", true)
                    learning.edit().putBoolean("vpnManagerEnabled", enabled).apply()
                    Toast.makeText(this, if (enabled)
                        "تم تفعيل إعداد إدارة VPN. يلزم إعداد تطبيقات VPN وخطواتها قبل التشغيل التلقائي."
                        else "تم تعطيل إدارة VPN بواسطة ClickNoor؛ ستعمل المسارات دون انتظار VPN. لن يفصل هذا أي VPN متصل بالفعل.",
                        Toast.LENGTH_LONG).show()
                    render()
                }),
            Triple("⚙" to "إعدادات إضافية", panel2, { showCompactAdvancedSettings() }),
            Triple("■" to "إيقاف التنفيذ", Color.rgb(178, 55, 77), {
                sendBroadcast(Intent(ClickAccessibilityService.STOP).setPackage(packageName))
                Toast.makeText(this, "تم إرسال أمر الإيقاف", Toast.LENGTH_SHORT).show()
            })
        )
        val columns = when {
            screenWidthDp >= 600 -> 5
            screenWidthDp >= 390 -> 4
            screenWidthDp >= 330 -> 3
            else -> 2
        }
        val tileHeightDp = when {
            screenHeightDp < 600 -> 56
            screenHeightDp < 680 -> 62
            screenHeightDp < 760 -> 68
            else -> 76
        }
        val iconTextSize = when {
            screenWidthDp < 350 -> 16f
            screenWidthDp < 410 -> 18f
            screenWidthDp < 600 -> 20f
            else -> 22f
        }
        val labelTextSize = when {
            screenWidthDp < 350 || screenHeightDp < 600 -> 8f
            screenWidthDp < 410 -> 9f
            else -> 10f
        }
        val grid = GridLayout(this).apply {
            columnCount = columns
            useDefaultMargins = false
            alignmentMode = GridLayout.ALIGN_BOUNDS
            setPadding(0, dp(2), 0, dp(4))
        }
        cards.forEachIndexed { index, item ->
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(dp(4), dp(4), dp(4), dp(4))
                background = shape(item.second, 13, Color.argb(75, 220, 235, 255))
                elevation = dp(1).toFloat(); isClickable = true; isFocusable = true
                setOnClickListener { item.third.invoke() }
            }
            tile.addView(TextView(this).apply {
                text = item.first.first
                textSize = if (index == 6) (iconTextSize - 2f).coerceAtLeast(14f) else iconTextSize
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                includeFontPadding = true
            }, LinearLayout.LayoutParams(-1, dp((tileHeightDp * 0.40f).toInt())))
            tile.addView(TextView(this).apply {
                text = item.first.second
                textSize = labelTextSize
                gravity = Gravity.CENTER
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                maxLines = 2
                minLines = 2
                includeFontPadding = true
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(-1, -2))
            val lp = GridLayout.LayoutParams(
                GridLayout.spec(index / columns, 1f),
                GridLayout.spec(index % columns, 1f)
            ).apply {
                width = 0
                height = dp(tileHeightDp)
                setMargins(dp(2), dp(2), dp(2), dp(2))
            }
            grid.addView(tile, lp)
        }
        parent.addView(grid, full())
        parent.addView(TextView(this).apply {
            text = "المسار الحالي: ${currentSteps().length()} خطوة  •  الأذونات مفعّلة ✓"
            textSize = 10f; gravity = Gravity.CENTER; setTextColor(muted); setPadding(0, dp(2), 0, 0)
        }, full())
    }

    private fun showFeaturesDialog(firstLaunch: Boolean) {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        content.addView(title(if (firstLaunch) "أهلاً بك في ClickNoor AI" else "دليل مميزات ClickNoor"))
        content.addView(note("دليل مرتب للمميزات الأساسية والمتقدمة. بعض الوظائف تعتمد على نوع التطبيق وإصدار Android والصلاحيات وإعداد كل خطوة."))
        val sections = listOf(
            "١ ـ إنشاء المسارات والتسجيل" to listOf(
                "ابدأ مسارًا جديدًا من زر (+)، ثم استخدم القائمة العائمة لتسجيل اللمسات الحقيقية داخل أي تطبيق.",
                "يسجل التطبيق النقرات والضغط المطوّل والسحب مع إحداثيات البداية والنهاية والمدة، ويحافظ على ترتيب الخطوات.",
                "لا ينفذ ClickNoor نقرة إضافية أثناء التسجيل؛ التسجيل يلتقط ما تفعله أنت.",
                "أضف خطوة أو نقرة جديدة، أو كرر خطوة موجودة، أو استبدلها أو أدرج خطوة في موضع محدد.",
                "يحفظ التطبيق مرجع الشاشة والهدف تلقائيًا مع كل خطوة داخل المسار الحالي؛ لا يحتاج المرجع إلى اعتماد أو ضغط «حفظ هذه» لتفعيله."
            ),
            "٢ ـ التعرف على الهدف ومطابقة الصفحة" to listOf(
                "يتعرف على العنصر من النص أو وصفه أو معرّفه عند توفره، ويمكن استخدام صورة/مرجع بصري للعنصر حيث تدعمه الخطوة.",
                "لا ينفذ النقرة قبل تحقق مطابقة الهدف والصفحة المحددين؛ وإذا تحرك العنصر يحاول العثور على موضعه الجديد.",
                "خطوات الإحداثيات فقط لا تنفذ لمجرد وصول المؤشر إليها؛ تتحقق مطابقة الصفحة أولًا ثم تستخدم الإحداثيات المسجلة.",
                "يمكن إيقاف رصد الهدف في خطوة بعينها عند الحاجة إلى تنفيذها بالإحداثيات بعد مطابقة الصفحة.",
                "تظل خطوة البحث كما سجلتها دون تغيير عند إضافة حلول أو خطوات مساعدة."
            ),
            "٣ ـ تعديل الخطوات والحلول البديلة" to listOf(
                "افتح «تعديل النقرات» لمراجعة اسم كل خطوة والتنقل للسابق أو التالي وتغيير التأخير قبلها.",
                "احذف أو استبدل أو أدرج خطوة، أو كرر نفس الخطوة/النقرة مع إعداداتها.",
                "أضف حلولًا أو خطوات إضافية عند عدم ظهور الهدف، وتظهر بوضوح كخطوات مساعدة وليست أساسية.",
                "يمكن تجربة بديل يدويًا من تعديل الخطوة، وبعد نجاحه اختر «تنفيذ هذا الحل دائمًا» بنطاق النقرة أو الخطوة أو المسار.",
                "لا يعتمد الحل البديل نهائيًا لمجرد اختياره؛ أنت تختبره ثم تؤكد اعتماده الدائم."
            ),
            "٤ ـ التشغيل الذكي والتحكم" to listOf(
                "شغّل المسار كاملًا أو ابدأ من رقم خطوة أو شغّل آخر خطوة، مع الإيقاف المؤقت والاستئناف والإيقاف.",
                "اضبط سرعة التشغيل والتأخير العام والتأخير الخاص بكل خطوة وعدد مرات تكرار المسار.",
                "عند فشل خطوة يمكن مراجعة المشكلة والانتقال إلى تعديلها وتجربة حل بديل.",
                "تُسجل المحاولات والأخطاء والتكرارات الناجحة، ويمكن متابعة إشعارات التشغيل وسجل المشكلات.",
                "يمكن تخطي عدد من الخطوات إذا لم يظهر نص/كلمة شرطية مطلوبة، وفق إعداد الخطوة."
            ),
            "٥ ـ القائمة العائمة وأدوات الإدخال" to listOf(
                "تسجيل الخطوة التالية، تشغيل المسار، تشغيل آخر خطوة، الإيقاف المؤقت، والاستئناف.",
                "أدوات النقر المتعدد والضغط المطوّل والسحب اليدوي مع إعداد العدد والمدة والاتجاه والسرعة.",
                "اللصق من الكلمات المحفوظة أو النص العشوائي، واستبدال خطوة أو إدراج خطوة جديدة.",
                "أوامر الرجوع والرئيسية والتطبيقات الأخيرة وفتح التطبيقات ولوحة الإشعارات وبعض أوامر النظام المتاحة.",
                "يمكن التحكم في ترتيب أزرار القائمة العائمة وحجمها وفق الخيارات المتاحة."
            ),
            "٦ ـ VPN الخارجي وإدارة الدول والسيرفرات" to listOf(
                "اختر تطبيقات VPN من قائمة بحث وتحديد؛ التطبيقات المحددة فقط تظهر في مدير VPN الخارجي.",
                "أنشئ خطوات فتح التطبيق واختيار الدولة والسيرفر، مع البحث عن الدولة أو السيرفر والتمرير عند عدم ظهوره.",
                "في خطوة الدولة يمكنك اختيار الدولة مرة واحدة لعدة سيرفرات، أو إلغاء الاختيار ليعاد تحديدها كل مرة.",
                "في خطوة Open يوجد خيار «مرة عند دخول التطبيق»: عند تفعيله لا يعيد Open في دورات المسار داخل التطبيق نفسه، ويعيده عند الانتقال إلى تطبيق VPN آخر ثم الرجوع؛ وعند إلغائه ينفذ Open كلما وصل المسار للخطوة.",
                "إذا كان تطبيق VPN يتصل تلقائيًا بعد اختيار السيرفر ولا توجد خطوة Open، يستمر المسار دون انتظار نقرة تشغيل غير موجودة.",
                "يمكن تهيئة الحجب/الحماية المؤقتة قبل فتح VPN الخارجي وبين تبديل التطبيقات أو السيرفرات وفق إعدادات الخطوات. لا يعمل VPN المدمج بالتزامن مع VPN خارجي."
            ),
            "٧ ـ الانتظار والحماية ومراقبة الواجهة" to listOf(
                "ينتظر عودة الاتصال عند الحاجة للخطوات التي تتطلب الإنترنت، مع مراعاة خطوات تشغيل/إيقاف وضع الطيران.",
                "يراقب الأغطية أو النوافذ التي تمنع الوصول إلى الهدف، ويتعامل مع أزرار الإغلاق أو التخطي الظاهرة عندما يمكن التعرف عليها.",
                "مراقبة استقرار الهاتف اختيارية؛ لا يفترض أن تبطئ المسار إذا كان الجهاز مستقرًا.",
                "الحجب المدمج عبر DNS ميزة مستقلة عن مدير VPN الخارجي، ولا ينبغي تشغيل خدمتي VPN معًا.",
                "إعدادات الحماية عند انقطاع VPN لا تعني تغيير عنوان IP ولا تضمن حجب الإعلانات داخل كل نفق VPN."
            ),
            "٨ ـ حفظ المسارات والملفات والتخصيص" to listOf(
                "احفظ المسارات بأسماء مختلفة، وافتحها وعدّلها وكررها من إدارة المسارات.",
                "استورد وصدّر ملف المسار من متصفح الملفات داخل التطبيق، مع بيانات المسار والبيانات المساندة المتاحة.",
                "«حفظ هذه» لمراجعة سجل التعلّم والتغييرات الاختيارية؛ مراجع الخطوات الأساسية تُحفظ تلقائيًا ولا تنتظر اعتمادًا.",
                "خصص خلفية الصفحة الرئيسية والبطاقات والنوافذ والقائمة العائمة بصورة أو لون مستقل.",
                "استخدم مساعد ClickNoor الذكي ورسائل الأخطاء وسجل التكرارات لمتابعة المسار وتحسينه."
            ),
            "٩ ـ التوافق والإعداد الأولي" to listOf(
                "يعمل دون الحاجة إلى Root، مع الالتزام بقيود Android وصلاحياته.",
                "يلزم تفعيل خدمة إمكانية الوصول والظهور فوق التطبيقات لتسجيل الخطوات وتشغيل القائمة العائمة.",
                "بعد منح الصلاحيات تختفي شاشة الإعداد الأولي وتظهر لوحة التحكم.",
                "قد تختلف دقة التعرف على العناصر وأوامر النظام من تطبيق لآخر؛ راجع الخطوة يدويًا عند الحاجة."
            )
        )
        sections.forEach { (heading, bullets) ->
            val section = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(6))
                background = shape(panel, 14, Color.rgb(58, 83, 128))
            }
            section.addView(title(heading))
            bullets.forEach { bullet ->
                section.addView(TextView(this).apply {
                    text = "•  $bullet"
                    textSize = 13f
                    setTextColor(white)
                    setPadding(0, 0, 0, dp(8))
                })
            }
            content.addView(section, full())
            content.addView(space(9))
        }
        content.addView(note("أزرار القائمة الرئيسية: «مميزات التطبيق» يفتح هذا الدليل، «طريقة الاستخدام» يشرح خطوات العمل، «حفظ هذه» يراجع سجل التعلم، «مساعد ClickNoor الذكي» يفتح المساعد، «الحساب والاشتراك» لإدارة الحساب، «إدارة المسارات» لفتح/حفظ/استيراد/تصدير المسارات، «تشغيل المسار الحالي» للتنفيذ، «تعديل النقرات» لتحرير الخطوات، «حفظ المسار الحالي» لحفظ الاسم والبيانات، «الخلفيات» لتخصيص المظهر، «رسائل الأخطاء» و«أخطاء الزر المنقول» لمراجعة الأعطال، «التكرارات الناجحة» لمراجعة النتائج، «إشعارات التشغيل» لسجل التنفيذ، «السرعة والتكرار» لضبط الأداء، «مدير VPN الخارجي» لإعداد تطبيقات VPN، وأزرار أذونات Android والاستقرار وفحص الأغطية والحماية وDNS وإدارة VPN لتشغيل هذه الوظائف أو إيقافها، و«إعدادات إضافية» للإعدادات المتقدمة، و«إيقاف التنفيذ» لإيقاف المسار."));
        content.addView(note("القائمة العائمة: زر الفقاعة يفتح القائمة أو يعيد إظهارها بعد إخفائها/تصغيرها. اضغط مطولًا على أي زر داخل القائمة لعرض اسمه لمدة قصيرة؛ كما يظهر الاسم عند الإتاحة في وصف الزر. زر إخفاء/تصغير القائمة يخفي اللوحة مؤقتًا ويُبقي فقاعة الفتح. أزرار القائمة تشمل تسجيل الخطوة التالية، تشغيل المسار أو آخر خطوة أو من رقم محدد، الإيقاف المؤقت والاستئناف والإيقاف، إضافة/استبدال/إدراج خطوة، النقر المتعدد والضغط المطول والسحب والتمرير، لصق الكلمات المحفوظة والنص العشوائي وأسماء الأولاد والبنات، الرجوع والرئيسية والتطبيقات الأخيرة والإشعارات ووضع الطيران وفتح التطبيقات، واختيار مسار محفوظ وإعداد التكرار والسرعة."));
        content.addView(note("ملاحظة: الميزات التي تتعامل مع تطبيقات خارجية تعتمد على واجهة التطبيق المستهدف وإصدار Android. لا يمكن ضمان العثور على كل عنصر أو إغلاق كل إعلان في جميع التطبيقات."))
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }
        val dialog = ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setView(scroll)
            .setPositiveButton(if (firstLaunch) "ابدأ استخدام ClickNoor" else "إغلاق", null)
            .create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(cyan)
    }

    private fun showUsageGuideDialog() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        content.addView(title("طريقة الاستخدام — من البداية إلى مسار كامل"))
        content.addView(note("اتبع الخطوات بالترتيب مرة واحدة، ثم اختبر المسار قبل الاعتماد عليه للتكرار."))
        val steps = listOf(
            "١ ـ جهّز ClickNoor" to "فعّل خدمة إمكانية الوصول والظهور فوق التطبيقات. بعد السماح بالأذونات تظهر لوحة التحكم، وتجد في أولها أيقونتي «مميزات التطبيق» و«طريقة الاستخدام».",
            "٢ ـ ابدأ التسجيل من القائمة العائمة" to "بعد منح الأذونات ستظهر القائمة العائمة فوق التطبيقات. استخدم أزرار التشغيل والنظام والتحكم؛ ابدأ مسارًا جديدًا من زر (+) في القائمة، أو تابع المسار الحالي. لا تبدأ مسارًا جديدًا إذا كنت تريد إضافة خطوات للمسار المفتوح.",
            "٣ ـ افتح التطبيق المستهدف" to "من القائمة العائمة استخدم فتح التطبيق أو انتقل إليه بنفسك. ابدأ من الشاشة التي تريد أن يبدأ منها المسار.",
            "٤ ـ أضف كل أنواع الخطوات" to "من زر الخطوات والتحكم أضف نقرة عادية أو ضغطًا مطولًا أو سحبًا، واستبدل خطوة موجودة أو أدرج خطوة بين خطوتين. يمكنك إضافة خطوة لصق نص عشوائي، أو كلمة محفوظة تختارها، أو اسم ولد أو بنت، وتحديد عدد مرات التكرار؛ ويمكن استبدال النص الموجود في الخانة بهذه القيم.",
            "٥ ـ أضف خطوات التطبيقات وVPN عند الحاجة" to "إذا كان المسار يستخدم VPN خارجيًا، اختر تطبيقه في مدير VPN أولًا، ثم سجّل فتحه واختيار الدولة والسيرفر. اضبط خطوة Open وخيار اختيار الدولة حسب طريقة عمل التطبيق. إذا كان الاتصال تلقائيًا فلا تضف خطوة Open غير موجودة.",
            "٦ ـ أوقف التسجيل وراجع الخطوات" to "افتح «تعديل النقرات». تأكد من ترتيب الخطوات وأسمائها، وأن كل نقرة مرتبطة بالهدف والصفحة الصحيحين، واضبط التأخير قبل الخطوات البطيئة.",
            "٧ ـ راجع المراجع التلقائية" to "يحفظ ClickNoor مرجع الشاشة والهدف تلقائيًا مع كل خطوة أثناء التشغيل، بما في ذلك خطوات VPN والدولة والسيرفر. لا تحتاج إلى اعتماد المرجع؛ يمكنك إضافة نص أو صورة يدويًا عند الحاجة.",
            "٨ ـ جرّب البديل بنفسك" to "من تعديل الخطوة اختر الحل البديل وشغّل المسار للاختبار. إذا نجح الحل، ارجع إلى التعديل واضغط «تنفيذ هذا الحل دائمًا»، ثم اختر هل الاعتماد للنقرة أو الخطوة أو المسار.",
            "٩ ـ اختبر المسار كاملًا" to "شغّل المسار مرة واحدة من بدايته. راقب الانتقال بين الشاشات والدول والسيرفرات، وتأكد أن النقر لا يحدث قبل مطابقة الصفحة والهدف. أصلح أي خطوة غير دقيقة قبل التكرار.",
            "١٠ ـ احفظ المسار وكرره" to "اضغط «حفظ المسار الحالي» ليظهر الاسم المحفوظ به. غيّر الاسم إذا أردت تحديثه، ثم اضبط السرعة والتكرار وشغّل المسار. زر «حفظ هذه» مخصص لمراجعة سجل التعلم وليس بديلًا عن حفظ المسار.",
            "١١ ـ استورد وصدّر بأمان" to "من إدارة المسارات صدّر ملف JSON باسم المسار. عند استيراد مسار اسمه موجود بالفعل اختر «استبدال» لتحديث النسخة الحالية، أو «الاحتفاظ بالاثنين» ليُضاف تلقائيًا باسم مثل «اسم المسار 1» ثم 2 و3 دون الكتابة فوق القديم."
        )
        steps.forEachIndexed { index, pair ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = shape(if (index % 2 == 0) panel else panel2, 14, Color.rgb(58, 83, 128))
            }
            item.addView(title(pair.first))
            item.addView(TextView(this).apply {
                text = pair.second
                textSize = 13f
                setTextColor(white)
            })
            content.addView(item, full())
            content.addView(space(8))
        }
        val reminder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(8))
            background = shape(Color.rgb(20, 83, 91), 14, cyan)
        }
        reminder.addView(title("قبل تشغيل المسار"))
        reminder.addView(note("تأكد أن المسار محفوظ، والتطبيقات المطلوبة متاحة، وأن كل خطوة تنتظر المطابقة الصحيحة. ابدأ بتشغيل واحد تجريبي قبل رفع عدد التكرارات."))
        content.addView(reminder, full())
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }
        val dialog = ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("📖 طريقة الاستخدام")
            .setView(scroll)
            .setPositiveButton("فهمت", null)
            .create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(cyan)
    }

    private fun showRunNotificationsDialog() {
        val prefs = getSharedPreferences("clicknoor_run_history", MODE_PRIVATE)
        val history = try { JSONArray(prefs.getString("history", "[]").orEmpty()) } catch (_: Exception) { JSONArray() }
        val activeStart = prefs.getLong("activeStartTime", 0L)
        val dateTime = java.text.SimpleDateFormat("yyyy/MM/dd  HH:mm:ss", java.util.Locale.getDefault())
        val dateOnly = java.text.SimpleDateFormat("yyyy/MM/dd", java.util.Locale.getDefault())
        val timeOnly = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(10)); layoutDirection = View.LAYOUT_DIRECTION_RTL }
        var historyDialog: AlertDialog? = null

        if (history.length() > 0) {
            val clearAll = android.widget.Button(this).apply {
                text = "حذف سجل التشغيل بالكامل"
                setTextColor(Color.WHITE)
                background = shape(Color.rgb(150, 45, 55), 12)
                setOnClickListener {
                    ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this@MainActivity, android.R.style.Theme_Material_Dialog_Alert))
                        .setTitle("حذف سجل التشغيل")
                        .setMessage("هل تريد حذف جميع إشعارات التشغيل المحفوظة؟ لن يؤثر ذلك على المسار الجاري تشغيله.")
                        .setNegativeButton("إلغاء", null)
                        .setPositiveButton("حذف الكل") { _, _ ->
                            prefs.edit().putString("history", "[]").apply()
                            historyDialog?.dismiss()
                            showRunNotificationsDialog()
                        }.show()
                }
            }
            content.addView(clearAll, full())
            content.addView(space(10))
        }

        if (activeStart > 0L) {
            val activeCard = card()
            activeCard.addView(title("المسار قيد التشغيل الآن"))
            activeCard.addView(note("بدأ الساعة " + timeOnly.format(java.util.Date(activeStart)) + " بتاريخ " + dateOnly.format(java.util.Date(activeStart))))
            content.addView(activeCard, full())
            content.addView(space(10))
        }
        if (history.length() == 0) {
            content.addView(note(if (activeStart > 0L) "لا توجد تشغيلات مكتملة محفوظة حتى الآن." else "لا توجد إشعارات تشغيل محفوظة حتى الآن. عند انتهاء أي مسار ستظهر تفاصيله هنا."))
        } else {
            for (i in history.length() - 1 downTo 0) {
                val item = history.optJSONObject(i) ?: continue
                val start = item.optLong("start", 0L)
                val end = item.optLong("end", 0L)
                val duration = item.optLong("duration", 0L).coerceAtLeast(0L) / 1000L
                val durationText = String.format(java.util.Locale.getDefault(), "%02d:%02d:%02d", duration / 3600L, (duration % 3600L) / 60L, duration % 60L)
                val entry = card()
                entry.addView(title("✓ " + item.optString("label", "تشغيل المسار")))
                entry.addView(note("بدأ: " + dateTime.format(java.util.Date(start))))
                entry.addView(note("انتهى: " + dateTime.format(java.util.Date(end))))
                entry.addView(TextView(this).apply { text = "إجمالي وقت التشغيل: " + durationText + " (ساعة:دقيقة:ثانية)"; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(cyan); setPadding(0, dp(4), 0, dp(2)) })
                val deleteOne = android.widget.Button(this).apply {
                    text = "حذف هذا الإشعار"
                    setTextColor(Color.WHITE)
                    background = shape(Color.rgb(125, 48, 58), 10)
                    setOnClickListener {
                        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this@MainActivity, android.R.style.Theme_Material_Dialog_Alert))
                            .setTitle("حذف إشعار التشغيل")
                            .setMessage("هل تريد حذف هذا السجل فقط؟")
                            .setNegativeButton("إلغاء", null)
                            .setPositiveButton("حذف") { _, _ ->
                                val updated = try { JSONArray(prefs.getString("history", "[]").orEmpty()) } catch (_: Exception) { JSONArray() }
                                if (i >= 0 && i < updated.length()) {
                                    updated.remove(i)
                                    prefs.edit().putString("history", updated.toString()).apply()
                                }
                                historyDialog?.dismiss()
                                showRunNotificationsDialog()
                            }.show()
                    }
                }
                entry.addView(deleteOne, full())
                content.addView(entry, full())
                content.addView(space(9))
            }
        }
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(content) }
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("إشعارات تشغيل المسارات").setView(scroll).setNegativeButton("إغلاق", null)
            .create().also { historyDialog = it; it.show() }
    }
    private fun showRouteFilesDialog() {
        val options = arrayOf("فتح وإدارة المسارات المحفوظة", "استيراد مسار من الهاتف", "تصدير مسار إلى ملف")
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("إدارة المسارات والملفات")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showPathsDialog()
                    1 -> showPhoneFileBrowser()
                    2 -> choosePathToExport()
                }
            }.setNegativeButton("إغلاق", null).show()
    }

    private fun showHomeBackgroundDialog() {
        val labels = backgroundCategories.map { it.second }.toTypedArray()
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("إدارة جميع الخلفيات")
            .setItems(labels) { _, index ->
                val key = backgroundCategories[index].first
                val label = backgroundCategories[index].second
                val options = arrayOf("تغيير اللون الجاهز", "اختيار صورة من المعرض", "مسح الصورة والعودة للألوان")
                ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
                    .setTitle(label)
                    .setItems(options) { _, action ->
                        when (action) {
                            0 -> {
                                val next = (learning.getInt("bg_${key}_preset", learning.getInt("appBackgroundPreset", 0)) + 1).mod(6)
                                learning.edit().putInt("bg_${key}_preset", next).remove("bg_${key}_uri").apply()
                                Toast.makeText(this, "تم تغيير خلفية: $label", Toast.LENGTH_SHORT).show()
                                render()
                            }
                            1 -> {
                                pendingBackgroundCategory = key
                                val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                                    addCategory(Intent.CATEGORY_OPENABLE)
                                    type = "image/*"
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                                }
                                startActivityForResult(pick, REQUEST_BACKGROUND_IMAGE)
                            }
                            2 -> {
                                learning.edit().remove("bg_${key}_uri").apply()
                                render()
                            }
                        }
                    }.setNegativeButton("رجوع", null).show()
            }.setNegativeButton("إغلاق", null).show()
    }

    private fun showPlaybackSettingsDialog() {
        val count = EditText(this).apply {
            setText(learning.getInt("repeatCount", 1).coerceIn(1, 100000).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
            setTextColor(white); setHintTextColor(muted)
            gravity = Gravity.CENTER
            background = shape(panel2, 10)
        }
        val retryWholeCycle = CheckBox(this).apply {
            text = "إعادة التكرار الحالي من أوله مرة واحدة إذا فشلت أي خطوة"
            setTextColor(white)
            isChecked = learning.getBoolean("retryWholeCycleOnFailure", false)
        }
        val savedSpeed = learning.getInt("playbackSpeedPercent", 100).coerceIn(50, 400)
        val speedLabel = TextView(this).apply {
            text = "سرعة المسار: $savedSpeed%"
            setTextColor(Color.rgb(100, 220, 235)); gravity = Gravity.CENTER
        }
        val speed = SeekBar(this).apply {
            max = 350
            progress = savedSpeed - 50
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    speedLabel.text = "سرعة المسار: ${progress + 50}%"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), 0)
            addView(note("عدد مرات تكرار المسار الحالي"))
            addView(count, LinearLayout.LayoutParams(-1, dp(46)))
            addView(space(8))
            addView(retryWholeCycle)
            addView(space(10))
            addView(speedLabel, full())
            addView(speed, full())
            addView(note("تحكم من 50% إلى 400% في فواصل التنفيذ والفحص التلقائي. عند 400% يستهدف أسرع تنفيذ آمن، مع بقاء ترتيب الخطوات والإحداثيات والضغط المطوّل والسحب كما سُجلت."))
            addView(note("إذا انشغل الهاتف أو ضعفت الشبكة، يخفض التطبيق السرعة تلقائيًا. لا يختصر الانتظار اليدوي الذي حددته، ولا مدة الضغط أو السحب، ولا ينتقل قبل اختفاء التحميل الفعلي أو عودة الإنترنت."))
            addView(note("عند فشل خطوة لا تملك بدائل، أو فشل تنفيذ البدائل، يعيد ClickNoor نفس التكرار من البداية مرة واحدة فقط."))
        }
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("السرعة والتكرار").setView(box)
            .setNegativeButton("إغلاق", null)
            .setPositiveButton("حفظ", null).create().also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val value = count.text.toString().toIntOrNull()
                        if (value == null || value !in 1..100000) {
                            Toast.makeText(this, "أدخل عددًا من 1 إلى 100000", Toast.LENGTH_SHORT).show()
                        } else {
                            learning.edit()
                                .putInt("repeatCount", value)
                                .putInt("playbackSpeedPercent", (speed.progress + 50).coerceIn(50, 400))
                                .putBoolean("retryWholeCycleOnFailure", retryWholeCycle.isChecked)
                                .apply()
                            dialog.dismiss()
                        }
                    }
                }
                dialog.show()
            }
    }

    private fun showCompactAdvancedSettings() {
        val movedEnabled = CheckBox(this).apply {
            text = "تشغيل مراقبة الزر المنقول"
            setTextColor(white)
            isChecked = learning.getBoolean("movedButtonFeatureEnabled", true)
        }
        val movedStep = EditText(this).apply {
            hint = "رقم الخطوة (0 = كل الخطوات)"
            setText(learning.getInt("movedButtonStepNumber", 0).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(white); setHintTextColor(muted)
        }
        val keepMenu = CheckBox(this).apply {
            text = "إبقاء القائمة العائمة ظاهرة بعد التشغيل"
            setTextColor(white)
            isChecked = !learning.getBoolean("floatingAutoHideAfterRun", true)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), 0)
            addView(movedEnabled)
            addView(movedStep, LinearLayout.LayoutParams(-1, dp(46)))
            addView(keepMenu)
        }
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("إعدادات إضافية").setView(box)
            .setNegativeButton("إلغاء", null)
            .setPositiveButton("حفظ", null).create().also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val selected = movedStep.text.toString().toIntOrNull()
                        if (selected == null || selected < 0 || selected > currentSteps().length()) {
                            Toast.makeText(this, "أدخل 0 أو رقم خطوة موجودًا في المسار الحالي", Toast.LENGTH_LONG).show()
                            return@setOnClickListener
                        }
                        learning.edit()
                            .putBoolean("movedButtonFeatureEnabled", movedEnabled.isChecked)
                            .putInt("movedButtonStepNumber", selected)
                            .putBoolean("floatingAutoHideAfterRun", !keepMenu.isChecked)
                            .apply()
                        dialog.dismiss()
                    }
                }
                dialog.show()
            }
    }

    private fun showDiagnosticsDialog() {
        ClickNoorDiagnostics.log(this, "diagnostics", "report_screen_opened")
        val diagnosis = ClickNoorDiagnostics.diagnose(this)
        val recent = ClickNoorDiagnostics.recent(this, 80)
        val panel = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(12))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val details = android.widget.TextView(this).apply {
            text = "نتيجة الفحص الآلي:\\n${diagnosis.toString(2)}\\n\\nآخر ٨٠ حدثًا بالترتيب:\\n\\n$recent"
            textSize = 14f
            setTextIsSelectable(true)
            setPadding(0, 0, 0, dp(12))
        }
        panel.addView(android.widget.ScrollView(this).apply {
            addView(details)
        }, android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.MATCH_PARENT, dp(360)
        ))
        val dialog = AlertDialog.Builder(this)
            .setTitle("سجل التشخيص الشامل — ${ClickNoorDiagnostics.count(this)} حدث")
            .setView(panel)
            .setNegativeButton("إغلاق", null)
            .create()
        val actions = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val copyButton = android.widget.Button(this).apply { text = "نسخ التقرير الكامل" }
        val shareButton = android.widget.Button(this).apply { text = "مشاركة التقرير" }
        val deleteButton = android.widget.Button(this).apply { text = "🗑 حذف السجل بالكامل" }
        actions.addView(copyButton)
        actions.addView(shareButton)
        actions.addView(deleteButton)
        panel.addView(actions)
        copyButton.setOnClickListener {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("ClickNoor diagnostics", ClickNoorDiagnostics.export(this)))
            Toast.makeText(this, "تم نسخ تقرير التشخيص الكامل", Toast.LENGTH_LONG).show()
        }
        shareButton.setOnClickListener {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_SUBJECT, "ClickNoor diagnostics")
                putExtra(Intent.EXTRA_TEXT, ClickNoorDiagnostics.export(this@MainActivity))
            }
            startActivity(Intent.createChooser(send, "إرسال تقرير التشخيص"))
        }
        deleteButton.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("حذف سجل التشخيص بالكامل؟")
                .setMessage("سيتم حذف جميع الأحداث المحفوظة نهائيًا من هذا الهاتف، ولن يمكن استعادتها. هل تريد المتابعة؟")
                .setNegativeButton("إلغاء", null)
                .setPositiveButton("حذف نهائي") { _, _ ->
                    ClickNoorDiagnostics.clear(this)
                    details.text = "السجل فارغ — تم حذف جميع الأحداث."
                    Toast.makeText(this, "تم حذف سجل التشخيص بالكامل", Toast.LENGTH_LONG).show()
                    dialog.setTitle("سجل التشخيص الشامل — 0 حدث")
                }
                .show()
        }
        dialog.show()
    }

    private fun showPathIssuesDialog(movedOnly: Boolean = false) {
        val prefs = getSharedPreferences("clicknoor_ai_issues", MODE_PRIVATE)
        val issues = try { JSONArray(prefs.getString("issues", "[]").orEmpty()) } catch (_: Exception) { JSONArray() }
        val allRows = (0 until issues.length()).mapNotNull { index ->
            try { issues.getJSONObject(index) } catch (_: Exception) { null }
        }
        val rows = if (movedOnly) allRows.filter { it.optString("status") == "moved" } else allRows
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(14))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        if (!movedOnly) {
            val categoryOf: (JSONObject) -> String = { issue ->
                val raw = (issue.optString("stepType") + " " + issue.optString("target") + " " +
                    issue.optString("pathName") + " " + issue.optString("description")).lowercase(java.util.Locale.ROOT)
                when {
                    raw.contains("gallery") || raw.contains("صورة") || raw.contains("معرض") -> "الصور والمعرض"
                    raw.contains("vpn") || raw.contains("open") || raw.contains("خادم") || raw.contains("سيرفر") -> "VPN والاتصال"
                    raw.contains("permission") || raw.contains("صلاح") -> "الصلاحيات"
                    raw.contains("import") || raw.contains("export") || raw.contains("استيراد") || raw.contains("تصدير") -> "الاستيراد والتصدير"
                    else -> "المسارات والتنفيذ"
                }
            }
            val categoryCounts = allRows.filter { it.optString("status") == "failed" || it.optString("status") == "second_attempt_failed" }
                .groupingBy(categoryOf).eachCount()
            val categorySummary = if (categoryCounts.isEmpty()) "لا توجد إخفاقات مصنفة بعد" else
                categoryCounts.entries.sortedByDescending { it.value }.joinToString("   •   ") { "${it.key}: ${it.value}" }
            content.addView(TextView(this).apply {
                text = "تصنيف المشاكل\\n$categorySummary"
                textSize = 12f
                setTextColor(Color.rgb(170, 205, 230))
                setPadding(dp(10), dp(10), dp(10), dp(10))
                background = shape(Color.rgb(28, 40, 66), 12)
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
            content.addView(TextView(this).apply {
                text = "نسخ تقرير التشخيص الكامل"
                textSize = 14f
                gravity = Gravity.CENTER
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                setPadding(dp(12), dp(13), dp(12), dp(13))
                background = shape(Color.rgb(42, 104, 145), 12)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    val report = buildString {
                        append("ClickNoor AI — تقرير التشخيص الكامل\\n")
                        append("وقت إنشاء التقرير: ").append(java.text.SimpleDateFormat("yyyy/MM/dd HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())).append("\\n")
                        append("إجمالي السجلات: ").append(allRows.size).append("\\n")
                        append("تصنيف الإخفاقات: ").append(categorySummary).append("\\n\\n")
                        allRows.forEachIndexed { i, row ->
                            append("========== المشكلة ").append(i + 1).append(" ==========\\n")
                            append(row.toString()).append("\\n\\n")
                        }
                    }
                    val clip = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clip.setPrimaryClip(android.content.ClipData.newPlainText("ClickNoor Diagnostic Report", report))
                    Toast.makeText(this@MainActivity, "تم نسخ تقرير التشخيص الكامل", Toast.LENGTH_LONG).show()
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
            val finalFailures = allRows.filter { it.optString("status") == "failed" || it.optString("status") == "second_attempt_failed" }
                .filter { it.optInt("cycle") > 0 }
                .distinctBy { it.optString("pathName") + ":" + it.optInt("cycle") }
                .sortedWith(compareBy<JSONObject> { it.optString("pathName") }.thenBy { it.optInt("cycle") })
            val failedRouteNumbers = finalFailures.map { item ->
                val path = item.optString("pathName", "مسار غير محدد").ifBlank { "مسار غير محدد" }
                "$path — التكرار ${item.optInt("cycle")}"
            }
            val totalCycles = allRows.map { it.optInt("totalCycles") }.maxOrNull()
                ?: learning.getInt("interruptedRunCycles", 0)
            content.addView(TextView(this).apply {
                text = "التكرارات الفاشلة: ${finalFailures.size} من أصل ${totalCycles.coerceAtLeast(finalFailures.size)}"
                textSize = 14f
                setTextColor(Color.rgb(255, 170, 150))
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setPadding(0, dp(8), 0, dp(8))
            })
            val numbersText = "التكرارات الفاشلة للمسارات:\n" + if (failedRouteNumbers.isEmpty()) "لا يوجد" else failedRouteNumbers.joinToString("\n")
            content.addView(TextView(this).apply {
                text = "نسخ أرقام التكرارات الفاشلة كلها"
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setPadding(dp(12), dp(11), dp(12), dp(11))
                background = shape(Color.rgb(42, 104, 145), 12)
                isClickable = true
                setOnClickListener {
                    val clip = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clip.setPrimaryClip(android.content.ClipData.newPlainText("التكرارات الفاشلة للمسارات", numbersText + "\nالعدد: ${finalFailures.size} من أصل ${totalCycles.coerceAtLeast(finalFailures.size)}"))
                    Toast.makeText(this@MainActivity, "تم نسخ ${finalFailures.size} تكرار فاشل مع اسم المسار", Toast.LENGTH_SHORT).show()
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
        content.addView(TextView(this).apply {
            text = if (movedOnly) "سجل أخطاء الزر المنقول" else "سجل متابعة المسارات"
            textSize = 18f
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER_VERTICAL
        })
        content.addView(TextView(this).apply {
            text = if (movedOnly) "هذا القسم يعرض رسائل اكتشاف الزر المنقول فقط، من الأقدم إلى الأحدث. أحدث رسالة تظهر في الأسفل." else "يتم الاحتفاظ بآخر 1000 رسالة، مرتبة من الأقدم إلى الأحدث. أحدث رسالة تظهر في الأسفل."
            textSize = 12f
            setTextColor(Color.rgb(170, 184, 210))
            setPadding(0, dp(5), 0, dp(12))
        })
        if (rows.isEmpty()) {
            content.addView(TextView(this).apply {
                text = if (movedOnly) "لا توجد رسائل للزر المنقول حتى الآن." else "لا توجد رسائل أخطاء مسجلة حتى الآن. عند تعثر أي تكرار ستظهر رسالته هنا."
                textSize = 14f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(dp(18), dp(28), dp(18), dp(28))
                background = shape(Color.rgb(28, 40, 66), 14)
            })
        } else {
            rows.forEachIndexed { index, issue ->
                val state = when (issue.optString("status")) {
                    "needs_confirmation" -> "تحتاج تأكيد"
                    "moved" -> "زر منقول"
                    "cycle_succeeded" -> "اكتمل التكرار بنجاح"
                    "retrying" -> "إعادة المحاولة"
                    "fallback_succeeded" -> "نجحت خطوة بديلة"
                    "fallback_failed" -> "فشلت خطوة بديلة"
                    "second_attempt_failed" -> "فشل للمرة الثانية"
                    else -> "فشل"
                }
                val time = try {
                    java.text.SimpleDateFormat("yyyy/MM/dd  HH:mm:ss", java.util.Locale.getDefault())
                        .format(java.util.Date(issue.optLong("time")))
                } catch (_: Exception) { "وقت غير معروف" }
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(13), dp(10), dp(13), dp(10))
                    background = shape(Color.rgb(25, 38, 63), 14)
                    isClickable = true
                    isFocusable = true
                }
                card.addView(TextView(this).apply {
                    text = "${index + 1}. $state   •   التكرار ${issue.optInt("cycle")}   •   الخطوة ${issue.optInt("step")}"
                    textSize = 13f
                    setTextColor(when (issue.optString("status")) {
                        "moved", "cycle_succeeded", "fallback_succeeded" -> Color.rgb(90, 205, 160)
                        "needs_confirmation", "retrying" -> Color.rgb(255, 190, 90)
                        else -> Color.rgb(255, 125, 135)
                    })
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                })
                card.addView(TextView(this).apply {
                    text = issue.optString("reason", "خطأ غير محدد")
                    textSize = 14f
                    setTextColor(Color.WHITE)
                    setPadding(0, dp(6), 0, dp(5))
                    maxLines = 4
                })
                card.addView(TextView(this).apply {
                    text = time + "   •   اضغط لعرض التفاصيل"
                    textSize = 11f
                    setTextColor(Color.rgb(155, 174, 205))
                })
                card.setOnClickListener {
                    val statusText = when(issue.optString("status","failed")) {
                        "needs_confirmation" -> "تحتاج تأكيدك"
                        "failed" -> "فشل مؤكد"
                        "second_attempt_failed" -> "فشلت المحاولة الثانية وتم تجاوز هذا التكرار"
                        "cycle_succeeded" -> "اكتمل هذا التكرار بنجاح"
                        "retrying" -> "فشلت المحاولة الأولى وأعيد التكرار من أوله"
                        "moved" -> "تم اكتشاف زر منقول — سيتم النقر على موضعه الحالي"
                        else -> issue.optString("status")
                    }
                    val detailContent = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(18), dp(10), dp(18), dp(8))
                    }
                    detailContent.addView(TextView(this@MainActivity).apply {
                        text = "الحالة: $statusText\n" +
                            "المسار: ${issue.optString("pathName","غير محدد")}\n" +
                            "التكرار رقم: ${issue.optInt("cycle")}\n" +
                            "الخطوة رقم: ${issue.optInt("step")}\n" +
                            "نوع الخطوة: ${issue.optString("stepType","غير معروف")}\n" +
                            "الهدف: ${issue.optString("target","غير محدد")}\n" +
                            "وصف الخطوة: ${issue.optString("description", "غير متاح")}\n" +
                            "سبب المشكلة: ${issue.optString("reason", "غير محدد")}\n" +
                            "التطبيق الظاهر: ${issue.optString("packageName","غير معروف")}\n" +
                            "آخر حدث: ${issue.optString("lastUiEvent","لا يوجد")} — ${issue.optString("lastUiEventText","")}\n" +
                            "وقت التسجيل: $time\n\n" +
                            "تقرير التشخيص بدون صور:\n" +
                            issue.optString("diagnosticReport", issue.optString("screenSnapshot","غير متاح")).take(6500)
                        textSize = 13f
                        setTextColor(Color.WHITE)
                    })
                    detailContent.addView(TextView(this@MainActivity).apply {
                        text = "لم يتم التقاط أو حفظ أي صورة. التقرير مبني على عناصر الواجهة وأحداث أندرويد فقط."
                        textSize = 12f
                        setTextColor(Color.rgb(120, 220, 180))
                        setPadding(0, dp(10), 0, dp(4))
                    })
                    val detailScroll = ScrollView(this@MainActivity).apply { addView(detailContent) }
                    val detailDialog = ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this@MainActivity, android.R.style.Theme_Material_Dialog_Alert))
                        .setTitle("تفاصيل المشكلة")
                        .setView(detailScroll)
                        .setNeutralButton("نسخ التقرير") { _, _ ->
                            val fullReport = "ClickNoor AI — تقرير مشكلة\\n" + issue.toString()
                            val clip = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            clip.setPrimaryClip(android.content.ClipData.newPlainText("ClickNoor Issue", fullReport))
                            Toast.makeText(this@MainActivity, "تم نسخ تفاصيل المشكلة", Toast.LENGTH_SHORT).show()
                        }
                        .setPositiveButton("رجوع") { _, _ -> showPathIssuesDialog(movedOnly) }
                        .create()
                    detailDialog.setOnShowListener {
                        detailDialog.window?.setLayout(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        detailScroll.isFillViewport = true
                    }
                    detailDialog.show()
                }
                content.addView(card, LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = dp(9)
                })
            }
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }
        val dialog = ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle(if (movedOnly) "أخطاء الزر المنقول (${rows.size})" else "رسائل فشل المسارات (${rows.size}/1000)")
            .setView(scroll)
            .setPositiveButton("إغلاق", null)
            .setNeutralButton(if (movedOnly) "مسح أخطاء الزر المنقول" else "مسح السجل") { _, _ ->
                if (movedOnly) {
                    val remaining = JSONArray()
                    for (i in 0 until issues.length()) {
                        val item = try { issues.getJSONObject(i) } catch (_: Exception) { null }
                        if (item != null && item.optString("status") != "moved") remaining.put(item)
                    }
                    prefs.edit().putString("issues", remaining.toString()).apply()
                } else {
                    prefs.edit().putString("issues", "[]").apply()
                }
                Toast.makeText(this, if (movedOnly) "تم مسح سجل أخطاء الزر المنقول فقط" else "تم مسح سجل الأخطاء", Toast.LENGTH_SHORT).show()
                render()
            }
            .create()
        dialog.show()
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun showSuccessfulCyclesDialog() {
        val prefs = getSharedPreferences("clicknoor_ai_issues", MODE_PRIVATE)
        val issues = try { JSONArray(prefs.getString("issues", "[]").orEmpty()) } catch (_: Exception) { JSONArray() }
        val successes = (0 until issues.length()).mapNotNull { i ->
            try { issues.getJSONObject(i) } catch (_: Exception) { null }
        }.filter { it.optString("status") == "cycle_succeeded" }.distinctBy { it.optString("pathName") + ":" + it.optInt("cycle") }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(14))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        content.addView(TextView(this).apply {
            text = "التكرارات الناجحة: ${successes.size}"
            textSize = 16f
            setTextColor(Color.rgb(100, 220, 170))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        if (successes.isEmpty()) {
            content.addView(TextView(this).apply {
                text = "لا توجد تكرارات ناجحة مسجلة حتى الآن."
                textSize = 14f
                setTextColor(Color.WHITE)
                setPadding(0, dp(18), 0, dp(18))
            })
        } else {
            successes.asReversed().forEach { item ->
                val whenText = try {
                    java.text.SimpleDateFormat("yyyy/MM/dd  HH:mm:ss", java.util.Locale.getDefault())
                        .format(java.util.Date(item.optLong("time")))
                } catch (_: Exception) { "وقت غير معروف" }
                content.addView(TextView(this).apply {
                    text = "✓ التكرار رقم ${item.optInt("cycle")} من أصل ${item.optInt("totalCycles")}\nالمسار: ${item.optString("pathName", "غير محدد")}\nالنتيجة: ${item.optString("reason")}\n$whenText"
                    textSize = 13f
                    setTextColor(Color.WHITE)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = shape(Color.rgb(25, 65, 57), 12)
                }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            }
        }
        val scroll = ScrollView(this).apply { addView(content) }
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("سجل التكرارات الناجحة")
            .setView(scroll)
            .setPositiveButton("إغلاق", null)
            .setNeutralButton("مسح سجل التكرارات الناجحة") { _, _ ->
                val remaining = JSONArray()
                for (i in 0 until issues.length()) {
                    val item = try { issues.getJSONObject(i) } catch (_: Exception) { null }
                    if (item != null && item.optString("status") != "cycle_succeeded") remaining.put(item)
                }
                prefs.edit().putString("issues", remaining.toString()).apply()
                Toast.makeText(this, "تم مسح سجل التكرارات الناجحة فقط", Toast.LENGTH_SHORT).show()
                render()
            }
            .show()
    }

    private fun sanitizeSavedVpnRoute(source: JSONArray): JSONArray {
        val cleaned = JSONArray()
        for (index in 0 until source.length()) {
            val original = source.optJSONObject(index) ?: continue
            if (original.optBoolean("vpnNavigationReplayClone", false) ||
                original.optBoolean("_vpnOpenGeneratedCheck", false)) continue
            val step = JSONObject(original.toString())
            if (step.optBoolean("_vpnSkippedByPreflight", false)) step.put("enabled", true)
            listOf(
                "_referenceSourceIndex", "_vpnExecutionCopy", "vpnNavigationExpanded",
                "vpnNavigationReplayClone", "_vpnOpenGeneratedCheck", "_vpnOpenCheckAfterType",
                "_vpnOpenCheckAfterName", "_vpnOpenCheckAfterSourceIndex", "_vpnSkippedByPreflight",
                "_vpnTestUnitBoundary", "_vpnTestUnitName", "_vpnTestUnitCountry", "_vpnTestUnitKey",
                "_vpnOpenVerificationPending", "_vpnExpectedPackage", "_vpnWasConnectedBeforeTap",
                "_repeatDoneRuntime", "_repeatCheckedAtNextIndex"
            ).forEach { step.remove(it) }
            cleaned.put(step)
        }
        return cleaned
    }

    private fun currentSteps(): JSONArray {
        val raw = try { JSONArray(learning.getString("steps", "[]").orEmpty()) } catch (_: Exception) { JSONArray() }
        val cleaned = sanitizeSavedVpnRoute(raw)
        if (cleaned.toString() != raw.toString()) {
            learning.edit().putString("steps", cleaned.toString()).putInt("stepCount", cleaned.length()).apply()
        }
        return cleaned
    }

    // One-time, non-destructive upgrade for routes created by older ClickNoor builds.
    // Only steps with a real semantic label are switched from fixed coordinates to
    // live accessibility lookup. Coordinates/timing/order/gesture data are retained.
    private fun upgradeLegacyTapSteps(source: JSONArray): Pair<JSONArray, Int> {
        val upgraded = JSONArray()
        var changed = 0
        val ignoredLabels = setOf(
            "متعرف عليها", "click without text", "recognized by image",
            "نقرة بدون نص", "ضغط بدون نص", "بدون نص", "tap", "click"
        )
        for (index in 0 until source.length()) {
            val original = source.optJSONObject(index)
            if (original == null) {
                upgraded.put(source.get(index))
                continue
            }
            val step = JSONObject(original.toString())
            val type = step.optString("type").lowercase(java.util.Locale.ROOT)
            if (type == "tap" || type == "tap_text") {
                val existingVersion = step.optInt("semanticUpgradeVersion", 0)
                val candidates = listOf(
                    "targetLabel", "text", "contentDescription",
                    "viewIdResourceName", "viewId", "resourceId", "elementId"
                ).map { step.optString(it).trim() }
                    .filter { it.isNotBlank() && it.lowercase(java.util.Locale.ROOT) !in ignoredLabels }
                val label = candidates.firstOrNull().orEmpty()
                if (existingVersion < 1 && label.isNotBlank()) {
                    if (step.optString("targetLabel").isBlank()) step.put("targetLabel", label)
                    if (step.optString("text").isBlank()) step.put("text", label)
                    // Preserve an explicit per-step coordinate-only choice from older
                    // route versions. Migration must never silently re-enable monitoring.
                    val coordinateOnlyWasSelected =
                        step.optBoolean("coordinateOnly", false) ||
                        (step.has("monitor") && !step.optBoolean("monitor", true))
                    step.put("monitor", !coordinateOnlyWasSelected)
                        .put("coordinateOnly", coordinateOnlyWasSelected)
                        .put("semanticUpgradeVersion", 1)
                        .put("semanticFallbackEnabled", true)
                        .put("legacyCoordinatesPreserved", true)
                    step.remove("visualReferencePath")
                    step.remove("visualCaptureId")
                    changed++
                }
            }
            upgraded.put(step)
        }
        return upgraded to changed
    }

    private fun upgradeSavedRoutesForSemanticPlayback() {
        val all = readLibrary()
        val keys = all.keys()
        var upgradedPaths = 0
        var upgradedSteps = 0
        val updated = JSONObject()
        while (keys.hasNext()) {
            val name = keys.next()
            val original = all.optJSONArray(name) ?: continue
            val (steps, count) = upgradeLegacyTapSteps(original)
            updated.put(name, steps)
            if (count > 0) {
                upgradedPaths++
                upgradedSteps += count
            }
        }
        if (upgradedPaths > 0) {
            // Keep a complete copy of the original library once, so the migration
            // can always be reversed without losing the user's previous route data.
            if (!library.contains("paths_before_semantic_upgrade_v1")) {
                library.edit().putString("paths_before_semantic_upgrade_v1", all.toString()).apply()
            }
            library.edit().putString("paths", updated.toString())
                .putBoolean("semantic_route_upgrade_v1", true).apply()
        }
        val current = currentSteps()
        val (upgradedCurrent, currentCount) = upgradeLegacyTapSteps(current)
        if (currentCount > 0) {
            if (!learning.contains("steps_before_semantic_upgrade_v1")) {
                learning.edit().putString("steps_before_semantic_upgrade_v1", current.toString()).apply()
            }
            learning.edit().putString("steps", upgradedCurrent.toString())
                .putInt("stepCount", upgradedCurrent.length()).apply()
            val activeName = learning.getString("activeSavedPath", "").orEmpty()
            if (activeName.isNotBlank() && updated.has(activeName)) {
                updated.put(activeName, upgradedCurrent)
                library.edit().putString("paths", updated.toString()).apply()
            }
            upgradedSteps += currentCount
        }
        if (upgradedPaths > 0 || currentCount > 0) {
            Toast.makeText(
                this,
                "تم تطوير $upgradedPaths مسار محفوظ و $upgradedSteps خطوة للتعرف على الأزرار بالاسم ومكانها الحالي. النسخة الأصلية محفوظة.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun hasActivePaidSubscription(): Boolean {
        return try {
            val raw = getSharedPreferences("clicknoor_account", MODE_PRIVATE).getString("subscription", "").orEmpty()
            if (raw.isBlank()) false else {
                val expires = org.json.JSONObject(raw).optString("expires_at", "")
                val parser = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US)
                parser.timeZone = java.util.TimeZone.getTimeZone("UTC")
                val expiry = parser.parse(expires)
                expiry != null && expiry.after(java.util.Date())
            }
        } catch (_: Exception) { false }
    }

    private fun freePlanAllowed(steps: JSONArray, savingName: String? = null): Boolean {
        if (hasActivePaidSubscription()) return true
        val saved = readLibrary()
        val keys = saved.keys()
        var count = 0
        while (keys.hasNext()) { keys.next(); count++ }
        val activePath = learning.getString("activeSavedPath", "").orEmpty()
        val tooManyPaths = if (savingName == "__run__") {
            count > 1 || (count == 1 && (activePath.isBlank() || !saved.has(activePath)))
        } else count > 1 || (count >= 1 && (savingName == null || !saved.has(savingName)))
        if (steps.length() > 5 || tooManyPaths) {
            ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
                .setTitle("حدود الخطة المجانية")
                .setMessage("الخطة المجانية تسمح بمسار واحد بحد أقصى 5 خطوات. اشترك لفتح جميع الميزات.")
                .setPositiveButton("عرض الاشتراكات") { _, _ -> startActivity(Intent(this, AccountActivity::class.java)) }
                .setNegativeButton("لاحقًا", null).show()
            return false
        }
        return true
    }

    private fun runCurrentPath() {
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7103)
        }
        val steps = currentSteps()
        if (steps.length() == 0) {
            Toast.makeText(this, "ابدأ مسارًا جديدًا وسجّل خطوة أولاً", Toast.LENGTH_LONG).show()
            return
        }
        if (!freePlanAllowed(steps, "__run__")) return
        val activePathName = learning.getString("activeSavedPath", "").orEmpty()
        val cycles = if (activePathName.isNotBlank()) getPathRepeatCount(activePathName)
            else learning.getInt("repeatCount", 1).coerceIn(1, 100000)
        val currentNumber = learning.getInt("currentStepNumber", 1).coerceIn(1, steps.length())
        val currentCycle = if (learning.getBoolean("interruptedRunPending", false)) (learning.getInt("interruptedRunCyclesDone", 0) + 1).coerceIn(1, cycles) else 1
        val input = editField(currentNumber.toString(), InputType.TYPE_CLASS_NUMBER).apply { hint = "رقم الخطوة"; selectAll() }
        val cycleInput = editField(currentCycle.toString(), InputType.TYPE_CLASS_NUMBER).apply { hint = "رقم التكرار"; selectAll() }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(note("الخطوة الحالية: $currentNumber من ${steps.length()}"))
            addView(fieldLabel("رقم الخطوة التي يبدأ منها المسار"))
            addView(input)
            addView(fieldLabel("رقم التكرار الذي يبدأ منه المسار (يمكن تغييره)"))
            addView(cycleInput)
        }
        val dialog = ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle("تشغيل وتحكم — تشغيل من المسار هذا")
            .setView(form).setNegativeButton("إلغاء", null).setPositiveButton("تشغيل", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val requested = parseNumber(input.text.toString(), -1)
                val requestedCycle = parseNumber(cycleInput.text.toString(), -1)
                if (requested !in 1..steps.length()) {
                    Toast.makeText(this, "أدخل رقم خطوة من 1 إلى ${steps.length()}", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                if (requestedCycle !in 1..cycles) {
                    Toast.makeText(this, "أدخل رقم تكرار من 1 إلى $cycles", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                sendBroadcast(Intent(ClickAccessibilityService.AI_EXECUTE).setPackage(packageName)
                    .putExtra("steps", steps.toString())
                    .putExtra("cycles", cycles)
                    .putExtra("startIndex", requested - 1)
                    .putExtra("startCycle", requestedCycle))
                Toast.makeText(this, "بدأ التشغيل من الخطوة $requested — التكرار $requestedCycle", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        }
        dialog.show()
    }
    private fun showLearningReviewDialog() {
        val pending = try { JSONArray(learning.getString("pendingLearningRuns", "[]").orEmpty()) } catch (_: Exception) { JSONArray() }
        val selectedRouteBySnapshot = mutableMapOf<String, String>()
        val savedRouteNames = readLibrary().keys().asSequence().toList().sorted()
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(14)); layoutDirection = View.LAYOUT_DIRECTION_RTL }
        content.addView(title("مراجعة تحديثات المسارات"))
        content.addView(note("يعرض هذا القسم أحدث تشغيل ناجح فقط. بدء تشغيل جديد يمسح مسودة التشغيل السابق؛ لن يتغير المسار المحفوظ إلا بعد مراجعتك والضغط على اعتماد التحديث."))
        if (pending.length() == 0) content.addView(note("لا توجد تشغيلات ناجحة جديدة بانتظار المراجعة."))
        else {
            content.addView(note("أحدث تشغيل بانتظار المراجعة: ${pending.length()}"))
            for (i in pending.length() - 1 downTo 0) {
                val item = pending.optJSONObject(i) ?: continue
                val route = item.optString("routeName", "المسار الحالي")
                val date = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(item.optLong("createdAt", 0L)))
                val transitions = item.optJSONArray("transitions") ?: JSONArray()
                var pageRefs = 0; var elementRefs = 0; var coordinateRefs = 0
                val transitionLines = mutableListOf<String>()
                for (t in 0 until transitions.length()) {
                    val transition = transitions.optJSONObject(t) ?: continue
                    if (transition.optJSONObject("pageReference") != null) pageRefs++
                    if (transition.optJSONObject("targetReference") != null) elementRefs++
                    if (transition.optJSONObject("coordinateFallback")?.optBoolean("available", false) == true) coordinateRefs++
                    val targetRef = transition.optJSONObject("targetReference") ?: JSONObject()
                    val pageRef = transition.optJSONObject("pageReference") ?: JSONObject()
                    val coordinateRef = transition.optJSONObject("coordinateFallback") ?: JSONObject()
                    val target = targetRef.optString("exactLabel").ifBlank { targetRef.optString("label") }
                    val change = when (transition.optString("changeType")) {
                        "page_changed" -> "تغيرت الصفحة"
                        "positions_only" -> "تغير موضع عناصر"
                        "unchanged" -> "لم تتغير الصفحة"
                        else -> "التغيير غير محدد"
                    }
                    val referenceDetails = buildList {
                        if (target.isNotBlank()) add("النص المرجعي كما سُجل: $target")
                        targetRef.optString("normalizedLabel").takeIf { it.isNotBlank() }?.let { add("صيغة المطابقة المساعدة: $it") }
                        targetRef.optString("matchedLabel").takeIf { it.isNotBlank() }?.let { add("النص الذي طابقه النظام وقت التسجيل: $it") }
                        targetRef.optString("className").takeIf { it.isNotBlank() }?.let { add("نوع العنصر: $it") }
                        targetRef.optString("viewIdResourceName").takeIf { it.isNotBlank() }?.let { add("معرّف العنصر الكامل: $it") }
                        targetRef.optString("capabilities").takeIf { it.isNotBlank() }?.let { add("قدرات العنصر: $it") }
                        targetRef.optString("bounds").takeIf { it.isNotBlank() }?.let { add("حدود العنصر المسجلة: $it") }
                        targetRef.optString("matchStrategy").takeIf { it.isNotBlank() }?.let { add("طريقة المطابقة: $it") }
                        targetRef.optString("packageName").takeIf { it.isNotBlank() }?.let { add("حزمة التطبيق: $it") }
                        pageRef.optString("package").takeIf { it.isNotBlank() }?.let { add("التطبيق: $it") }
                        if (pageRef.has("beforeHash") || pageRef.has("afterHash")) {
                            add("بصمة الشاشة قبل/بعد: ${pageRef.optString("beforeHash")} / ${pageRef.optString("afterHash")}")
                        }
                        if (coordinateRef.optBoolean("available", false)) {
                            add("إحداثيات احتياطية: ${coordinateRef.optString("x")}, ${coordinateRef.optString("y")} على شاشة ${coordinateRef.optInt("screenWidth")}×${coordinateRef.optInt("screenHeight")}")
                            add("نوع اللمسة: ${coordinateRef.optString("gestureType")} • المدة: ${coordinateRef.optLong("durationMs")}ms")
                        }
                    }
                    transitionLines.add("الخطوة ${transition.optInt("stepIndex") + 1}: $change" +
                        if (referenceDetails.isNotEmpty()) "\n  " + referenceDetails.joinToString(" • ") else " • لا توجد تفاصيل مرجع كافية")
                }
                val observedSteps = item.optJSONArray("steps") ?: JSONArray()
                val stepReferenceLines = mutableListOf<String>()
                val totalReferenceSteps = maxOf(item.optInt("stepCount"), observedSteps.length())
                for (stepIndex in 0 until totalReferenceSteps) {
                    val observed = observedSteps.optJSONObject(stepIndex) ?: JSONObject()
                    var stepTransition: JSONObject? = null
                    for (t in 0 until transitions.length()) {
                        val candidate = transitions.optJSONObject(t) ?: continue
                        if (candidate.optInt("stepIndex", -1) == stepIndex) stepTransition = candidate
                    }
                    val targetRef = stepTransition?.optJSONObject("targetReference") ?: JSONObject()
                    val label = observed.optString("targetLabel").ifBlank { observed.optString("text") }
                        .ifBlank { targetRef.optString("exactLabel").ifBlank { targetRef.optString("label") } }
                    val viewId = observed.optString("viewIdResourceName").ifBlank { observed.optString("viewId") }
                        .ifBlank { targetRef.optString("viewIdResourceName") }
                    val type = observed.optString("type").ifBlank { "نوع غير محدد" }
                    val x = observed.optString("x")
                    val y = observed.optString("y")
                    val touch = when {
                        observed.optLong("longPressMs", 0L) > 0L -> "ضغط مطوّل ${observed.optLong("longPressMs")}ms"
                        observed.optInt("tapCount", 1) > 1 -> "${observed.optInt("tapCount")} نقرات"
                        else -> "نقرة/لمسة"
                    }
                    stepReferenceLines.add("الخطوة ${stepIndex + 1} • $type • $touch" +
                        if (label.isNotBlank()) "\n  المرجع: $label" else "\n  المرجع النصي: غير متوفر")
                    if (viewId.isNotBlank()) stepReferenceLines.add("  معرّف العنصر: $viewId")
                    if (x.isNotBlank() && y.isNotBlank()) stepReferenceLines.add("  موضع التسجيل الاحتياطي: $x, $y")
                    targetRef.optString("bounds").takeIf { it.isNotBlank() }?.let { stepReferenceLines.add("  حدود العنصر وقت التعلم: $it") }
                }
                val references = "مراجع الصفحة: $pageRefs • مراجع العناصر: $elementRefs • بدائل الإحداثيات: $coordinateRefs"
                val details = "الخطوات: ${item.optInt("stepCount")} • التكرارات: ${item.optInt("cyclesCompleted")}\nالمدة: ${item.optLong("durationMs") / 1000} ثانية\n$references\nكل مراجع الخطوات (دون اختصار):\n" +
                    stepReferenceLines.joinToString("\n") + "\nتفاصيل تغيّر الشاشة والمطابقة:\n" +
                    transitionLines.joinToString("\n") + "\n$date"
                val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(10), dp(12), dp(10)); background = shape(Color.rgb(34, 48, 76), 12, Color.argb(80, 160, 190, 230)) }
                card.addView(TextView(this).apply { text = route; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.WHITE) })
                card.addView(TextView(this).apply { text = details; textSize = 12f; setTextColor(Color.rgb(232, 239, 250)); setTextIsSelectable(true) })
                val snapshotKey = item.optString("id").ifBlank { "snapshot_" + item.optLong("createdAt") + "_" + i }
                if (savedRouteNames.isNotEmpty()) {
                    card.addView(note("اختر المسار المحفوظ الذي تريد تطبيق هذا التحديث عليه:"))
                    val routePicker = Spinner(this).apply {
                        adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_item, savedRouteNames).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
                        val active = learning.getString("activeSavedPath", "").orEmpty()
                        val preferred = when { route in savedRouteNames -> route; active in savedRouteNames -> active; else -> savedRouteNames.first() }
                        setSelection(savedRouteNames.indexOf(preferred).coerceAtLeast(0))
                    }
                    selectedRouteBySnapshot[snapshotKey] = routePicker.selectedItem?.toString().orEmpty()
                    routePicker.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                        override fun onNothingSelected(parent: android.widget.AdapterView<*>?) { selectedRouteBySnapshot.remove(snapshotKey) }
                        override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) { selectedRouteBySnapshot[snapshotKey] = savedRouteNames.getOrNull(position).orEmpty() }
                    }
                    card.addView(routePicker, full())
                } else card.addView(note("لا توجد مسارات محفوظة حاليًا. احفظ مسارًا أولًا ثم ارجع لاعتماد التحديث."))
                val deleteRecord = Button(this).apply {
                    text = "حذف هذا السجل"
                    isAllCaps = false
                    setOnClickListener {
                        val latest = try { JSONArray(learning.getString("pendingLearningRuns", "[]").orEmpty()) } catch (_: Exception) { JSONArray() }
                        val filtered = JSONArray()
                        val recordId = item.optString("id")
                        for (entryIndex in 0 until latest.length()) {
                            val entry = latest.optJSONObject(entryIndex) ?: continue
                            val sameRecord = if (recordId.isNotBlank()) entry.optString("id") == recordId else entry.toString() == item.toString()
                            if (!sameRecord) filtered.put(entry)
                        }
                        learning.edit().putString("pendingLearningRuns", filtered.toString()).apply()
                        content.removeView(card)
                        Toast.makeText(this@MainActivity, "تم حذف سجل التشغيل من «حفظ هذه»", Toast.LENGTH_SHORT).show()
                    }
                }
                card.addView(deleteRecord, full())
                content.addView(card, full()); content.addView(space(7))
            }
        }
        // Previously approved records are listed separately so they can be removed later.
        val savedApprovals = try { JSONObject(learning.getString("approvedLearningProfiles", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
        val approvalCards = mutableListOf<Triple<String, Long, JSONObject>>()
        val approvalKeys = savedApprovals.keys()
        while (approvalKeys.hasNext()) {
            val routeName = approvalKeys.next()
            val routeApprovals = savedApprovals.optJSONArray(routeName) ?: continue
            for (approvalIndex in routeApprovals.length() - 1 downTo 0) {
                val approval = routeApprovals.optJSONObject(approvalIndex) ?: continue
                approvalCards.add(Triple(routeName, approval.optLong("createdAt"), JSONObject(approval.toString())))
            }
        }
        content.addView(title("الاعتمادات المحفوظة"))
        if (approvalCards.isEmpty()) {
            content.addView(note("لا توجد اعتمادات محفوظة حاليًا."))
        } else {
            content.addView(note("يمكنك حذف أي اعتماد محفوظ. حذف أحدث اعتماد للمسار يعيد نسخة المسار السابقة إذا كانت النسخة الاحتياطية متاحة."))
            for ((routeName, approvalCreatedAt, approval) in approvalCards) {
                val approvalDate = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(approvalCreatedAt))
                val approvalCard = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = shape(Color.rgb(28, 58, 66), 12, Color.argb(90, 100, 210, 190))
                }
                approvalCard.addView(TextView(this).apply {
                    text = routeName
                    textSize = 14f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                })
                approvalCard.addView(TextView(this).apply {
                    text = "اعتماد محفوظ • ${approval.optInt("stepCount")} خطوة • $approvalDate"
                    textSize = 12f
                    setTextColor(Color.rgb(224, 241, 238))
                })
                val deleteApproval = Button(this).apply {
                    text = "حذف هذا الاعتماد"
                    isAllCaps = false
                    setOnClickListener {
                        val latestApproved = try { JSONObject(learning.getString("approvedLearningProfiles", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
                        val routeItems = latestApproved.optJSONArray(routeName) ?: JSONArray()
                        val filteredApprovals = JSONArray()
                        var removedIndex = -1
                        for (i in 0 until routeItems.length()) {
                            val entry = routeItems.optJSONObject(i) ?: continue
                            val sameApproval = entry.optLong("createdAt") == approvalCreatedAt &&
                                entry.optString("result") == approval.optString("result") &&
                                entry.optJSONArray("transitions")?.toString() == approval.optJSONArray("transitions")?.toString()
                            if (sameApproval && removedIndex < 0) removedIndex = i
                            else filteredApprovals.put(JSONObject(entry.toString()))
                        }
                        if (removedIndex < 0) {
                            Toast.makeText(this@MainActivity, "هذا الاعتماد لم يعد موجودًا", Toast.LENGTH_SHORT).show()
                            return@setOnClickListener
                        }
                        val deletingLatest = removedIndex == routeItems.length() - 1
                        if (filteredApprovals.length() > 0) latestApproved.put(routeName, filteredApprovals)
                        else latestApproved.remove(routeName)

                        val libraryEditor = library.edit()
                        if (deletingLatest) {
                            val executableProfiles = try { JSONObject(library.getString("screenProfiles", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
                            val activeProfile = executableProfiles.optJSONObject(routeName)
                            if (activeProfile != null && activeProfile.optLong("createdAt") == approvalCreatedAt) {
                                executableProfiles.remove(routeName)
                                libraryEditor.putString("screenProfiles", executableProfiles.toString())

                                val allBackups = try { JSONArray(library.getString("learningBackups", "[]").orEmpty()) } catch (_: Exception) { JSONArray() }
                                var restoreIndex = -1
                                var newestSavedAt = Long.MIN_VALUE
                                for (i in 0 until allBackups.length()) {
                                    val backup = allBackups.optJSONObject(i) ?: continue
                                    if (backup.optString("routeName") == routeName && backup.optLong("savedAt") >= newestSavedAt) {
                                        newestSavedAt = backup.optLong("savedAt")
                                        restoreIndex = i
                                    }
                                }
                                if (restoreIndex >= 0) {
                                    val backup = allBackups.optJSONObject(restoreIndex)
                                    val restoredSteps = backup?.optJSONArray("steps")
                                    if (restoredSteps != null) {
                                        val allPaths = readLibrary()
                                        allPaths.put(routeName, JSONArray(restoredSteps.toString()))
                                        libraryEditor.putString("paths", allPaths.toString())
                                    }
                                    allBackups.remove(restoreIndex)
                                    libraryEditor.putString("learningBackups", allBackups.toString())
                                }
                                val lastProfile = try { JSONObject(learning.getString("lastSuccessfulRouteScreenProfile", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
                                if (lastProfile.optLong("createdAt") == approvalCreatedAt) {
                                    learning.edit().remove("lastSuccessfulRouteScreenProfile").apply()
                                }
                            }
                        }
                        libraryEditor.apply()
                        learning.edit().putString("approvedLearningProfiles", latestApproved.toString()).apply()
                        content.removeView(approvalCard)
                        Toast.makeText(this@MainActivity, "تم حذف الاعتماد المحفوظ للمسار: $routeName", Toast.LENGTH_SHORT).show()
                    }
                }
                approvalCard.addView(deleteApproval, full())
                content.addView(approvalCard, full())
                content.addView(space(7))
            }
        }
        val dialog = ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("حفظ هذه").setView(ScrollView(this).apply { addView(content) })
            .setNegativeButton("إغلاق", null).setNeutralButton("اعتماد التحديثات", null).create()
        dialog.setOnShowListener {
            val approve = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            approve.isEnabled = pending.length() > 0
            approve.setOnClickListener {
                val paths = readLibrary()
                val backups = try { JSONArray(library.getString("learningBackups", "[]").orEmpty()) } catch (_: Exception) { JSONArray() }
                var applied = 0
                val retained = JSONArray()
                val currentPending = try { JSONArray(learning.getString("pendingLearningRuns", "[]").orEmpty()) } catch (_: Exception) { JSONArray() }
                if (currentPending.length() == 0) {
                    Toast.makeText(this, "لا توجد سجلات متبقية للاعتماد", Toast.LENGTH_SHORT).show()
                    dialog.dismiss(); render(); return@setOnClickListener
                }
                val approvedProfiles = try { JSONObject(learning.getString("approvedLearningProfiles", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
                for (i in 0 until currentPending.length()) {
                    val snapshot = currentPending.optJSONObject(i) ?: continue
                    val snapshotName = snapshot.optString("routeName").trim()
                    val activeName = learning.getString("activeSavedPath", "").orEmpty().trim()
                    val observed = snapshot.optJSONArray("steps")
                    val snapshotKey = snapshot.optString("id").ifBlank { "snapshot_" + snapshot.optLong("createdAt") + "_" + i }
                    val userSelectedName = selectedRouteBySnapshot[snapshotKey].orEmpty().trim()
                    // User-selected destination takes priority over inferred route identity.
                    var name = when {
                        userSelectedName.isNotBlank() && paths.has(userSelectedName) -> userSelectedName
                        snapshotName.isNotBlank() && snapshotName != "المسار الحالي" && paths.has(snapshotName) -> snapshotName
                        activeName.isNotBlank() && paths.has(activeName) -> activeName
                        else -> ""
                    }
                    // If the active route name was lost, use an exact saved-step match;
                    // never guess from step count alone or apply learning to another route.
                    if (name.isBlank() && observed != null) {
                        val keys = paths.keys()
                        var exactMatch = ""
                        var ambiguous = false
                        while (keys.hasNext()) {
                            val candidate = keys.next()
                            val candidateSteps = paths.optJSONArray(candidate) ?: continue
                            if (candidateSteps.toString() == observed.toString()) {
                                if (exactMatch.isNotBlank()) { ambiguous = true; break }
                                exactMatch = candidate
                            }
                        }
                        if (!ambiguous) name = exactMatch
                    }
                    val oldSteps = paths.optJSONArray(name)
                    val snapshotStepCount = snapshot.optInt("stepCount", -1)
                    val completeRun = snapshot.optString("result") == "complete_success" &&
                        snapshot.optBoolean("completeFromStart", false) &&
                        snapshot.optInt("startIndex", -1) == 0 &&
                        snapshotStepCount > 0 &&
                        snapshot.optInt("lastStepIndex", -1) == snapshotStepCount - 1 &&
                        observed != null && observed.length() == snapshotStepCount &&
                        snapshot.optInt("plannedCycles", 0) > 0 &&
                        snapshot.optInt("cyclesCompleted", -1) == snapshot.optInt("plannedCycles", 0) &&
                        snapshot.optInt("failedCycles", -1) == 0
                    if (name.isBlank() || oldSteps == null || (oldSteps.length() != snapshotStepCount && userSelectedName.isBlank()) || observed == null || !completeRun) {
                        retained.put(snapshot)
                        continue
                    }
                    backups.put(JSONObject().put("routeName", name).put("savedAt", System.currentTimeMillis()).put("steps", JSONArray(oldSteps.toString())))
                    val merged = JSONArray()
                    for (j in 0 until oldSteps.length()) {
                        val old = oldSteps.optJSONObject(j)
                        if (old == null) { merged.put(oldSteps.opt(j)); continue }
                        val copy = JSONObject(old.toString())
                        val seen = observed.optJSONObject(j)
                        var transitionForStep: JSONObject? = null
                        val transitions = snapshot.optJSONArray("transitions") ?: JSONArray()
                        for (t in 0 until transitions.length()) {
                            val candidate = transitions.optJSONObject(t) ?: continue
                            if (candidate.optInt("stepIndex", -1) == j) transitionForStep = candidate
                        }
                        if (seen != null || transitionForStep != null) {
                            val review = JSONObject().put("reviewedAt", System.currentTimeMillis())
                            if (seen != null) review.put("observedStep", JSONObject(seen.toString()))
                            transitionForStep?.let { transition ->
                                transition.optJSONObject("pageReference")?.let { review.put("pageReference", JSONObject(it.toString())) }
                                transition.optJSONObject("targetReference")?.let { review.put("targetReference", JSONObject(it.toString())) }
                                transition.optJSONObject("coordinateFallback")?.let { review.put("coordinateFallback", JSONObject(it.toString())) }
                                review.put("screenChange", transition.optString("changeType", "unknown"))
                            }
                            copy.put("learningReview", review)
                        }
                        merged.put(copy)
                    }
                    paths.put(name, merged)
                    val routeProfiles = try { approvedProfiles.optJSONArray(name) ?: JSONArray() } catch (_: Exception) { JSONArray() }
                    routeProfiles.put(JSONObject().put("createdAt", snapshot.optLong("createdAt"))
                        .put("transitions", JSONArray(snapshot.optJSONArray("transitions")?.toString() ?: "[]"))
                        .put("stepCount", snapshot.optInt("stepCount")).put("result", "approved"))
                    while (routeProfiles.length() > 30) routeProfiles.remove(0)
                    approvedProfiles.put(name, routeProfiles)
                    // The replay engine reads screenProfiles from clicknoor_ai_library,
                    // and validates the hash against the saved route steps.
                    val executableProfiles = try { JSONObject(library.getString("screenProfiles", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
                    val executableProfile = JSONObject()
                        .put("routeName", name)
                        .put("stepCount", oldSteps.length())
                        .put("stepsHash", merged.toString().hashCode())
                        .put("createdAt", snapshot.optLong("createdAt"))
                        .put("transitions", JSONArray(snapshot.optJSONArray("transitions")?.toString() ?: "[]"))
                    executableProfiles.put(name, executableProfile)
                    library.edit().putString("screenProfiles", executableProfiles.toString()).apply()
                    learning.edit().putString("lastSuccessfulRouteScreenProfile", executableProfile.toString()).apply()
                    applied++
                }
                if (applied > 0) {
                    val keep = JSONArray(); for (i in (backups.length() - 30).coerceAtLeast(0) until backups.length()) keep.put(backups.getJSONObject(i))
                    library.edit().putString("paths", paths.toString()).putString("learningBackups", keep.toString()).apply()
                    learning.edit().putString("approvedLearningProfiles", approvedProfiles.toString())
                        .putString("pendingLearningRuns", retained.toString())
                        .apply()
                    Toast.makeText(this, "تم اعتماد $applied تحديث مع الاحتفاظ بالإعدادات القديمة والنسخ الاحتياطية", Toast.LENGTH_LONG).show()
                } else Toast.makeText(this, if (savedRouteNames.isEmpty()) "لا توجد مسارات محفوظة. احفظ مسارًا أولًا ثم ارجع لاعتماد التحديث." else "لم يتم اعتماد أي تحديث: راجع اختيار المسار وشروط اكتمال التشغيل؛ بقيت السجلات كما هي.", Toast.LENGTH_LONG).show()
                dialog.dismiss(); render()
            }
        }
        dialog.show()
    }
    private fun saveCurrentPathDialog() {
        val steps = currentSteps()
        if (steps.length() == 0) {
            Toast.makeText(this, "لا توجد خطوات لحفظها", Toast.LENGTH_SHORT).show()
            return
        }
        val all = readLibrary()
        val activeName = learning.getString("activeSavedPath", "").orEmpty().trim()
        val previousName = when {
            activeName.isNotBlank() && all.has(activeName) -> activeName
            !editingSavedPath.isNullOrBlank() && all.has(editingSavedPath!!) -> editingSavedPath!!
            else -> ""
        }
        if (!freePlanAllowed(steps, previousName.ifBlank { null })) return
        val input = EditText(this).apply {
            hint = "اسم المسار"
            setText(previousName.ifBlank { "المسار الحالي" })
            setSingleLine(true)
            setSelection(text.length)
        }
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle(
            if (previousName.isBlank()) "حفظ المسار الحالي" else "حفظ التعديلات على: $previousName"
        )
            .setView(input).setNegativeButton("إلغاء", null)
            .setPositiveButton("حفظ") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isBlank()) {
                    Toast.makeText(this, "اكتب اسمًا للمسار", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val latest = readLibrary()
                if (!hasActivePaidSubscription() && latest.length() >= 1 && previousName.isBlank() && !latest.has(name)) {
                    ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
                        .setTitle("حدود الخطة المجانية").setMessage("الخطة المجانية تسمح بحفظ مسار واحد فقط. اشترك لإضافة مسارات أخرى.")
                        .setPositiveButton("عرض الاشتراكات") { _, _ -> startActivity(Intent(this, AccountActivity::class.java)) }
                        .setNegativeButton("إلغاء", null).show()
                    return@setPositiveButton
                }
                if (name != previousName && latest.has(name)) {
                    ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
                        .setTitle("الاسم مستخدم بالفعل")
                        .setMessage("يوجد مسار محفوظ بهذا الاسم. هل تريد استبداله بالمسار الحالي؟")
                        .setNegativeButton("إلغاء", null)
                        .setPositiveButton("استبدال") { _, _ -> persistCurrentPath(name, previousName, steps) }
                        .show()
                    return@setPositiveButton
                }
                persistCurrentPath(name, previousName, steps)
            }.show()
    }

    private fun persistCurrentPath(name: String, previousName: String, steps: JSONArray) {
        val all = readLibrary()
        val repeats = readPathRepeatCounts()
        val previousRepeat = if (previousName.isNotBlank()) repeats.optInt(previousName, learning.getInt("repeatCount", 1)) else learning.getInt("repeatCount", 1)
        if (previousName.isNotBlank() && previousName != name) {
            all.remove(previousName)
            repeats.remove(previousName)
            renameRouteObjectKey("screenProfiles", previousName, name)
            val approvals = try { JSONObject(learning.getString("approvedLearningProfiles", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
            if (approvals.has(previousName)) {
                val value = approvals.opt(previousName)
                approvals.remove(previousName)
                approvals.put(name, value)
            }
            learning.edit().putString("approvedLearningProfiles", approvals.toString()).apply()
            renameRouteArrayOwners(library, "learningBackups", previousName, name)
            renameRouteArrayOwners(learning, "pendingLearningRuns", previousName, name)
            renameRouteArrayOwners(getSharedPreferences("clicknoor_run_history", MODE_PRIVATE), "history", previousName, name)
            renameRouteArrayOwners(getSharedPreferences("clicknoor_ai_issues", MODE_PRIVATE), "issues", previousName, name)
        }
        all.put(name, steps)
        repeats.put(name, previousRepeat.coerceIn(1, 100000))
        library.edit().putString("paths", all.toString())
            .putString("pathRepeatCounts", repeats.toString()).apply()
        learning.edit().putString("steps", steps.toString()).putInt("stepCount", steps.length())
            .putString("activeSavedPath", name).putInt("repeatCount", repeats.optInt(name, previousRepeat))
            .putString("lastAutoSavedRouteSnapshot", steps.toString()).apply()
        editingSavedPath = name
        Toast.makeText(this, "تم حفظ المسار باسم: $name", Toast.LENGTH_LONG).show()
        render()
        exportPath(name)
    }

    private fun renameRouteObjectKey(preferencesKey: String, oldName: String, newName: String) {
        val obj = try { JSONObject(library.getString(preferencesKey, "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
        if (obj.has(oldName)) {
            val value = obj.opt(oldName)
            obj.remove(oldName)
            obj.put(newName, value)
            library.edit().putString(preferencesKey, obj.toString()).apply()
        }
    }

    private fun renameRouteArrayOwners(
        prefs: android.content.SharedPreferences, key: String, oldName: String, newName: String
    ) {
        try {
            val source = JSONArray(prefs.getString(key, "[]").orEmpty())
            var changed = false
            for (i in 0 until source.length()) {
                val item = source.optJSONObject(i) ?: continue
                if (item.optString("routeName") == oldName) { item.put("routeName", newName); changed = true }
                if (item.optString("pathName") == oldName) { item.put("pathName", newName); changed = true }
            }
            if (changed) prefs.edit().putString(key, source.toString()).apply()
        } catch (_: Exception) {}
    }

    private fun readLibrary(): JSONObject {
        val all = try { JSONObject(library.getString("paths", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
        var changed = false
        val names = ArrayList<String>()
        val keys = all.keys()
        while (keys.hasNext()) names.add(keys.next())
        for (name in names) {
            val raw = all.optJSONArray(name) ?: continue
            val cleaned = sanitizeSavedVpnRoute(raw)
            if (cleaned.toString() != raw.toString()) {
                all.put(name, cleaned)
                changed = true
            }
        }
        if (changed) library.edit().putString("paths", all.toString()).apply()
        return all
    }

    private fun pathNames(all: JSONObject = readLibrary()): Array<String> {
        val names = ArrayList<String>()
        val keys = all.keys()
        while (keys.hasNext()) names.add(keys.next())
        return names.sorted().toTypedArray()
    }

    private fun showHiddenGalleryImages() {
        val images = GalleryImageRotation.listHiddenImages(this)
        if (images.isEmpty()) {
            ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
                .setTitle("الصور المخفية")
                .setMessage("لا توجد صور مسجلة حاليًا. اختر مجلدًا وأخفِ صوره أولًا.")
                .setPositiveButton("حسنًا", null).show()
            return
        }
        val scroll = ScrollView(this)
        val grid = GridLayout(this).apply {
            columnCount = 3
            setPadding(dp(6), dp(6), dp(6), dp(6))
            useDefaultMargins = true
        }
        val size = dp(104)
        images.forEachIndexed { index, item ->
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(4), dp(4), dp(8))
                background = shape(panel2, 12)
            }
            val preview = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(size, size)
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(panel)
            }
            try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                val firstStream = if (item.uri.scheme == "file")
                    java.io.FileInputStream(java.io.File(item.uri.path ?: ""))
                else contentResolver.openInputStream(item.uri)
                firstStream?.use { BitmapFactory.decodeStream(it, null, bounds) }
                val sample = BitmapFactory.Options().apply {
                    inSampleSize = maxOf(1, minOf(bounds.outWidth / 220, bounds.outHeight / 220))
                }
                val secondStream = if (item.uri.scheme == "file")
                    java.io.FileInputStream(java.io.File(item.uri.path ?: ""))
                else contentResolver.openInputStream(item.uri)
                secondStream?.use { input ->
                    BitmapFactory.decodeStream(input, null, sample)?.let { preview.setImageBitmap(it) }
                }
            } catch (_: Exception) {}
            val label = TextView(this).apply {
                text = item.name + if (item.revealed) "\n(ظاهرة حاليًا)" else ""
                setTextColor(white)
                textSize = 10f
                gravity = Gravity.CENTER
                maxLines = 2
                setPadding(0, dp(4), 0, 0)
            }
            cell.addView(preview)
            cell.addView(label, LinearLayout.LayoutParams(-1, -2))
            val params = GridLayout.LayoutParams().apply {
                width = 0
                height = -2
                columnSpec = GridLayout.spec(index % 3, 1f)
                setMargins(dp(3), dp(3), dp(3), dp(3))
            }
            grid.addView(cell, params)
        }
        scroll.addView(grid)
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("كل الصور المخفية (" + images.size + ")")
            .setView(scroll)
            .setPositiveButton("إغلاق", null)
            .show()
    }

    private fun showGalleryImageManager() {
        val status = TextView(this).apply {
            setTextColor(white); textSize = 13f
            text = "الصور المخفية: ${GalleryImageRotation.count(this@MainActivity)}\n" +
                "التدوير التلقائي: " + if (GalleryImageRotation.isEnabled(this@MainActivity)) "يعمل" else "متوقف"
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val rotationCategory = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("الكل — بنات وأولاد وأخرى", "بنات فقط", "أولاد فقط", "أخرى فقط"))
            setSelection(when (GalleryImageRotation.getRotationCategory(this@MainActivity)) {
                "girls" -> 1
                "boys" -> 2
                "other" -> 3
                else -> 0
            })
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                    GalleryImageRotation.setRotationCategory(this@MainActivity, when (position) {
                        1 -> "girls"
                        2 -> "boys"
                        3 -> "other"
                        else -> "all"
                    })
                }
            }
        }
        var galleryManagerDialog: AlertDialog? = null
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(4))
            addView(status)
            addView(note("حدد نوع الصور التي يستخدمها ClickNoor مع كل تكرار للمسار. هذا اختيار عام محفوظ لكل المسارات."))
            addView(rotationCategory, LinearLayout.LayoutParams(-1, dp(48)))
            addView(Button(this@MainActivity).apply {
                text = "المعرض الذكي — البحث في Google Images وتنزيل الصور"
                isAllCaps = false
                setOnClickListener { startActivity(Intent(this@MainActivity, SmartGalleryActivity::class.java)) }
            }, LinearLayout.LayoutParams(-1, dp(48)))
            addView(note("اختر مجلدًا من المعرض. يحفظ ClickNoor نسخة آمنة داخل مساحة التطبيق الخاصة، ويتحقق منها قبل إزالة الأصل من المعرض؛ لن تحتاج إلى مجلد مخفي ظاهر في مدير الملفات."))
            addView(Button(this@MainActivity).apply {
                text = "تحديد مجلد عرض الصور مع كل تكرار"
                isAllCaps = false
                setOnClickListener { startGalleryDisplayFolderBrowser() }
            }, LinearLayout.LayoutParams(-1, dp(48)))
            addView(note("مجلد العرض المحفوظ: " + (GalleryImageRotation.getRotationDisplayFolder(this@MainActivity)?.lastPathSegment ?: "لم يتم تحديده بعد") + ". سيُستخدم تلقائيًا مع كل تكرار دون سؤالك مرة أخرى."))
            addView(Button(this@MainActivity).apply {
                text = "عرض جميع الصور المخفية"
                isAllCaps = false
                setOnClickListener { showHiddenGalleryImages() }
            }, LinearLayout.LayoutParams(-1, dp(46)))
            addView(Button(this@MainActivity).apply {
                text = "حذف جميع الصور المخفية نهائيًا"
                isAllCaps = false
                setOnClickListener {
                    ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this@MainActivity, android.R.style.Theme_Material_Dialog_Alert))
                        .setTitle("حذف جميع الصور المخفية")
                        .setMessage("سيحذف هذا الخيار الصور التي أخفاها ClickNoor وسجلاتها نهائيًا، ولن يستعيدها إلى المعرض. الصور التي يتعذر الوصول إليها بسبب صلاحيات النظام ستبقى مسجلة لحمايتها.")
                        .setNegativeButton("إلغاء", null)
                        .setPositiveButton("حذف الكل") { _, _ ->
                            galleryManagerDialog?.dismiss()
                            Thread {
                                val result = GalleryImageRotation.deleteAllHidden(this@MainActivity)
                                runOnUiThread {
                                    Toast.makeText(this@MainActivity, result.message, Toast.LENGTH_LONG).show()
                                    showGalleryImageManager()
                                }
                            }.start()
                        }.show()
                }
            }, LinearLayout.LayoutParams(-1, dp(46)))
            val restoreButton = Button(this@MainActivity).apply {
                text = "استعادة الصور إلى مجلداتها الأصلية"
                isAllCaps = false
            }
            addView(restoreButton, LinearLayout.LayoutParams(-1, dp(46)))
        }
        val dialog = ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("إدارة صور المعرض")
            .setView(box)
            .setNeutralButton("إغلاق", null)
            .setNegativeButton("استخراج جميع الصور للمعرض", null)
            .setPositiveButton("اختيار مجلد وإخفاء صوره", null)
            .create()
        galleryManagerDialog = dialog
        (box.getChildAt(box.childCount - 1) as? Button)?.setOnClickListener {
            dialog.dismiss()
            Thread {
                val result = GalleryImageRotation.restoreAll(this)
                runOnUiThread {
                    Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                    showGalleryImageManager()
                }
            }.start()
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                }
                try { startActivityForResult(intent, REQUEST_GALLERY_TREE) }
                catch (_: Exception) { Toast.makeText(this, "تعذر فتح اختيار مجلد الصور", Toast.LENGTH_LONG).show() }
                dialog.dismiss()
            }
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                dialog.dismiss()
                startGalleryExtractionFolderBrowser()
            }
        }
        val enabledButton = Button(this).apply {
            text = if (GalleryImageRotation.isEnabled(this@MainActivity)) "إيقاف التدوير التلقائي" else "تشغيل التدوير التلقائي"
            isAllCaps = false
            setOnClickListener {
                val enable = !GalleryImageRotation.isEnabled(this@MainActivity)
                if (enable && GalleryImageRotation.countForRotationCategory(this@MainActivity) < 2) {
                    Toast.makeText(this@MainActivity, "أخفِ صورتين على الأقل من القسم المحدد أولاً حتى لا تتكرر الصورة نفسها متتالياً.", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                GalleryImageRotation.setEnabled(this@MainActivity, enable)
                dialog.dismiss()
                showGalleryImageManager()
            }
        }
        box.addView(enabledButton, LinearLayout.LayoutParams(-1, dp(48)))
        dialog.show()
    }

    private fun showPathsDialog() {
        val all = readLibrary()
        val names = pathNames(all)
        if (names.isEmpty()) {
            ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle("المسارات المحفوظة")
                .setMessage("لا توجد مسارات محفوظة بعد. احفظ المسار الحالي أو استورد ملفًا من الهاتف.")
                .setPositiveButton("حسنًا", null).show()
            return
        }
        val checked = BooleanArray(names.size)
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("المسارات المحفوظة — حدد المسارات التي تريد حذفها")
            .setMultiChoiceItems(names, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setNeutralButton("فتح مسار") { _, _ ->
                val chosen = names.indices.firstOrNull { checked[it] }
                if (chosen != null) showPathActions(names[chosen])
                else ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
                    .setItems(names) { _, index -> showPathActions(names[index]) }.show()
            }
            .setPositiveButton("حذف المحدد") { _, _ ->
                val selected = names.indices.filter { checked[it] }.map { names[it] }
                if (selected.isEmpty()) {
                    Toast.makeText(this, "حدد مسارًا واحدًا على الأقل للحذف", Toast.LENGTH_SHORT).show()
                } else {
                    val updated = readLibrary()
                    val repeats = readPathRepeatCounts()
                    selected.forEach { updated.remove(it); repeats.remove(it) }
                    val profiles = try { JSONObject(library.getString("screenProfiles", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
                    selected.forEach { profiles.remove(it) }
                    library.edit().putString("paths", updated.toString())
                        .putString("pathRepeatCounts", repeats.toString())
                        .putString("screenProfiles", profiles.toString()).apply()
                    val approvals = try { JSONObject(learning.getString("approvedLearningProfiles", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
                    selected.forEach { approvals.remove(it) }
                    learning.edit().putString("approvedLearningProfiles", approvals.toString()).apply()
                    if (selected.contains(learning.getString("activeSavedPath", "").orEmpty())) {
                        learning.edit().remove("activeSavedPath").apply()
                    }
                    Toast.makeText(this, "تم حذف ${selected.size} مسار", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("إغلاق", null).show()
    }

    private fun readPathRepeatCounts(): JSONObject = try {
        JSONObject(library.getString("pathRepeatCounts", "{}").orEmpty())
    } catch (_: Exception) { JSONObject() }

    private fun getPathRepeatCount(name: String): Int =
        readPathRepeatCounts().optInt(name, learning.getInt("repeatCount", 1)).coerceIn(1, 100000)

    private fun editPathRepeatCount(name: String) {
        val countInput = editField(getPathRepeatCount(name).toString(), InputType.TYPE_CLASS_NUMBER).apply {
            hint = "عدد التكرارات من 1 إلى 100000"
            selectAll()
        }
        val dialog = ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("عدد تكرار المسار: $name")
            .setMessage("هذا العدد مستقل عن باقي المسارات، وسيظل محفوظًا بعد إغلاق التطبيق.")
            .setView(countInput).setNegativeButton("إلغاء", null)
            .setPositiveButton("حفظ", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val count = countInput.text.toString().toIntOrNull()
                if (count == null || count !in 1..100000) {
                    Toast.makeText(this, "أدخل عددًا من 1 إلى 100000", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                val counts = readPathRepeatCounts()
                counts.put(name, count)
                library.edit().putString("pathRepeatCounts", counts.toString()).apply()
                if (learning.getString("activeSavedPath", "").orEmpty() == name) {
                    learning.edit().putInt("repeatCount", count).apply()
                }
                Toast.makeText(this, "تم حفظ $count تكرار للمسار $name", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun readPathNumbering(): JSONObject = try {
        JSONObject(library.getString("pathNumbering", "{}").orEmpty())
    } catch (_: Exception) { JSONObject() }

    private fun fileNumberParts(value: String): Triple<String, String, Int>? {
        val match = Regex("([0-9]+)(?!.*[0-9])").find(value) ?: return null
        val number = match.value.toIntOrNull() ?: return null
        return Triple(value.substring(0, match.range.first), value.substring(match.range.last + 1), number)
    }

    private fun editPathNumbering(name: String) {
        val saved = readPathNumbering().optJSONObject(name) ?: JSONObject()
        val first = editField(saved.optString("firstName"), InputType.TYPE_CLASS_TEXT).apply {
            hint = "مثال: Report_001.txt"
        }
        val last = editField(saved.optString("lastName"), InputType.TYPE_CLASS_TEXT).apply {
            hint = "مثال: Report_010.txt"
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), 0)
            addView(fieldLabel("اسم أول ملف (رقم البداية)")); addView(first)
            addView(fieldLabel("اسم آخر ملف (رقم النهاية)")); addView(last)
            addView(note("يجب أن يتطابق الجزء قبل الرقم وبعده في الاسمين. عدد التكرارات يُحسب تلقائيًا ويُحفظ لهذا المسار فقط."))
        }
        val dialog = ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("ترقيم الملفات — $name").setView(box)
            .setNegativeButton("إلغاء", null).setPositiveButton("حفظ", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val a = first.text.toString().trim()
                val b = last.text.toString().trim()
                val pa = fileNumberParts(a)
                val pb = fileNumberParts(b)
                if (pa == null || pb == null || pa.first != pb.first || pa.second != pb.second ||
                    pb.third < pa.third || (pb.third - pa.third + 1) > 100000) {
                    Toast.makeText(this, "تأكد من وجود رقم في الاسمين وتطابق النص قبله وبعده، وأن رقم النهاية لا يقل عن البداية", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                val config = readPathNumbering()
                config.put(name, JSONObject().put("firstName", a).put("lastName", b)
                    .put("prefix", pa.first).put("suffix", pa.second)
                    .put("start", pa.third).put("end", pb.third)
                    .put("width", Regex("[0-9]+(?!.*[0-9])").find(a)?.value?.length ?: 1))
                val allPaths = readLibrary()
                val routeSteps = allPaths.optJSONArray(name) ?: JSONArray()
                var numberedSteps = 0
                for (i in 0 until routeSteps.length()) {
                    val routeStep = routeSteps.optJSONObject(i) ?: continue
                    if (routeStep.optString("type", "tap") != "tap") continue
                    val label = routeStep.optString("targetLabel").ifBlank { routeStep.optString("text") }
                    val labelParts = fileNumberParts(label)
                    if (labelParts != null && labelParts.first == pa.first && labelParts.second == pa.second) {
                        routeStep.put("numberedFileByCycle", true)
                        numberedSteps++
                    }
                }
                allPaths.put(name, routeSteps)
                val count = pb.third - pa.third + 1
                val counts = readPathRepeatCounts().put(name, count)
                library.edit().putString("paths", allPaths.toString())
                    .putString("pathNumbering", config.toString())
                    .putString("pathRepeatCounts", counts.toString()).apply()
                if (learning.getString("activeSavedPath", "").orEmpty() == name) {
                    learning.edit().putInt("repeatCount", count).apply()
                }
                Toast.makeText(this, "تم ضبط ترقيم $name من $a إلى $b — $count تشغيلات، وتم تفعيل الترقيم في $numberedSteps خطوة مطابقة", Toast.LENGTH_LONG).show()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun showPathActions(name: String) {
        val options = arrayOf("تحميل المسار الحالي", "تشغيل المسار", "تعديل نقرة داخله", "نسخ/نقل خطوات إلى مسار آخر", "انتظار قبل كل خطوة ونقرة", "ترقيم الملفات من البداية إلى النهاية", "تحديد عدد مرات التكرار يدويًا", "تصدير إلى ملف", "حذف المسار")
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle(name).setItems(options) { _, which ->
            when (which) {
                0 -> loadPath(name)
                1 -> { loadPath(name, false); runCurrentPath() }
                2 -> showStepEditor(name)
                3 -> showCopyStepsToNewPathDialog(name)
                4 -> editPathPreDelayForAllSteps(name)
                5 -> editPathNumbering(name)
                6 -> editPathRepeatCount(name)
                7 -> exportPath(name)
                8 -> ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setMessage("حذف المسار " + name + "؟")
                    .setNegativeButton("إلغاء", null).setPositiveButton("حذف") { _, _ ->
                        val all = readLibrary(); all.remove(name)
                        val repeatCounts = readPathRepeatCounts(); repeatCounts.remove(name)
                        library.edit().putString("paths", all.toString())
                            .putString("pathRepeatCounts", repeatCounts.toString()).apply()
                        Toast.makeText(this, "تم حذف المسار", Toast.LENGTH_SHORT).show()
                    }.show()
            }
        }.show()
    }

    /**
     * Copies ordinary route steps as independent JSON objects.
     * This operation deliberately does not inspect, reorder, or modify VPN-manager data.
     */
    private fun showCopyStepsToNewPathDialog(sourceName: String) {
        val source = readLibrary().optJSONArray(sourceName) ?: JSONArray()
        if (source.length() == 0) {
            Toast.makeText(this, "المسار القديم لا يحتوي على خطوات", Toast.LENGTH_SHORT).show()
            return
        }

        val selected = BooleanArray(source.length()) { true }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(8))
        }
        val hint = TextView(this).apply {
            text = "ضع علامة ✓ على الخطوات التي تريد نقلها. يمكنك إلغاء العلامة عن أي خطوة لا تريدها."
            setTextColor(white)
            textSize = 14f
            setPadding(0, 0, 0, dp(10))
        }
        root.addView(hint)

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val rows = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        fun refreshChecks(value: Boolean) {
            for (index in selected.indices) {
                selected[index] = value
                (rows.getChildAt(index * 2) as? CheckBox)?.isChecked = value
            }
        }
        val selectAll = Button(this).apply {
            text = "تحديد الكل"
            setTextColor(white)
            setOnClickListener { refreshChecks(true) }
        }
        val clearAll = Button(this).apply {
            text = "إلغاء تحديد الكل"
            setTextColor(white)
            setOnClickListener { refreshChecks(false) }
        }
        controls.addView(selectAll, LinearLayout.LayoutParams(0, dp(46), 1f))
        controls.addView(clearAll, LinearLayout.LayoutParams(0, dp(46), 1f))
        root.addView(controls)

        for (index in 0 until source.length()) {
            val step = source.optJSONObject(index) ?: JSONObject()
            val label = listOf("targetLabel", "text", "contentDescription", "recognizedImageName")
                .map { step.optString(it).trim() }.firstOrNull { it.isNotBlank() }
                ?: step.optString("type", "خطوة")
            val check = CheckBox(this).apply {
                text = "${index + 1}. $label"
                setTextColor(white)
                textSize = 15f
                isChecked = true
                minHeight = dp(54)
                setPadding(dp(8), dp(6), dp(8), dp(6))
                buttonTintList = android.content.res.ColorStateList.valueOf(cyan)
                setOnCheckedChangeListener { _, checked -> selected[index] = checked }
            }
            rows.addView(check, LinearLayout.LayoutParams(-1, -2))
            rows.addView(View(this).apply { setBackgroundColor(panel2) },
                LinearLayout.LayoutParams(-1, dp(1)))
        }

        val scroll = ScrollView(this).apply {
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(rows, android.view.ViewGroup.LayoutParams(-1, -2))
        }
        val availableHeight = (resources.displayMetrics.heightPixels * 0.48f).toInt().coerceAtLeast(dp(180))
        root.addView(scroll, LinearLayout.LayoutParams(-1, availableHeight))

        val picker = ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("اختيار الخطوات من: $sourceName")
            .setView(root)
            .setNegativeButton("إلغاء", null)
            .setPositiveButton("التالي", null)
            .create()
        picker.setOnShowListener {
            picker.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val indexes = selected.indices.filter { selected[it] }
                if (indexes.isEmpty()) {
                    Toast.makeText(this, "حدد خطوة واحدة على الأقل", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                showDestinationRouteForCopiedSteps(sourceName, source, indexes)
                picker.dismiss()
            }
        }
        picker.show()
    }

    private fun showDestinationRouteForCopiedSteps(sourceName: String, source: JSONArray, selectedIndexes: List<Int>) {
        val all = readLibrary()
        val destinations = all.keys().asSequence().filter { it != sourceName }.sorted().toList()
        if (destinations.isEmpty()) {
            showNewRouteNameForCopiedSteps(sourceName, source, selectedIndexes)
            return
        }
        val choices = destinations + "إنشاء مسار جديد بدلًا من ذلك"
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("اختر المسار الهدف")
            .setItems(choices.toTypedArray()) { _, which ->
                if (which == destinations.size) {
                    showNewRouteNameForCopiedSteps(sourceName, source, selectedIndexes)
                } else {
                    showCopiedStepsInsertionChoice(sourceName, source, selectedIndexes, destinations[which])
                }
            }.show()
    }

    private fun showCopiedStepsInsertionChoice(
        sourceName: String,
        source: JSONArray,
        selectedIndexes: List<Int>,
        destinationName: String
    ) {
        val options = arrayOf("إضافة الخطوات في نهاية المسار", "إضافة الخطوات في بداية المسار", "تحديد موضع الإضافة برقم الخطوة")
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("موضع الخطوات داخل: $destinationName")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> appendCopiedStepsToExistingRoute(sourceName, source, selectedIndexes, destinationName, null)
                    1 -> appendCopiedStepsToExistingRoute(sourceName, source, selectedIndexes, destinationName, 0)
                    2 -> {
                        val destinationSteps = readLibrary().optJSONArray(destinationName) ?: JSONArray()
                        val position = editField(destinationSteps.length().toString(), InputType.TYPE_CLASS_NUMBER).apply {
                            hint = "أدخل 0 للبداية أو رقم خطوة موجودة للإضافة بعدها"
                            gravity = Gravity.CENTER
                            selectAll()
                        }
                        val dialog = ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
                            .setTitle("تحديد موضع الإضافة")
                            .setMessage("أدخل 0 للإضافة في البداية، أو رقم خطوة من 1 إلى ${destinationSteps.length()} للإضافة بعدها.")
                            .setView(position)
                            .setNegativeButton("إلغاء", null)
                            .setPositiveButton("إضافة", null)
                            .create()
                        dialog.setOnShowListener {
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                                val after = position.text.toString().toIntOrNull()
                                if (after == null || after < 0 || after > destinationSteps.length()) {
                                    Toast.makeText(this, "رقم الموضع غير صحيح", Toast.LENGTH_SHORT).show()
                                    return@setOnClickListener
                                }
                                appendCopiedStepsToExistingRoute(sourceName, source, selectedIndexes, destinationName, after)
                                dialog.dismiss()
                            }
                        }
                        dialog.show()
                    }
                }
            }.show()
    }

    /**
     * Copies selected ordinary-route steps into an existing ordinary route.
     * The source route remains unchanged; VPN-manager data is never accessed here.
     * insertionIndex is the number of destination steps that should remain before the copied block.
     */
    private fun appendCopiedStepsToExistingRoute(
        sourceName: String,
        source: JSONArray,
        selectedIndexes: List<Int>,
        destinationName: String,
        insertionIndex: Int?
    ) {
        val all = readLibrary()
        val destination = all.optJSONArray(destinationName)
        if (destination == null) {
            Toast.makeText(this, "المسار الهدف لم يعد موجودًا", Toast.LENGTH_LONG).show()
            return
        }
        val insertAt = (insertionIndex ?: destination.length()).coerceIn(0, destination.length())
        val indexMap = selectedIndexes.withIndex().associate { it.value to it.index }
        val copiedBlock = JSONArray()
        var identity = System.currentTimeMillis()
        selectedIndexes.forEachIndexed { newIndex, oldIndex ->
            val original = source.optJSONObject(oldIndex)
            if (original == null) {
                Toast.makeText(this, "تعذر نسخ الخطوة ${oldIndex + 1}؛ لم يتم تعديل المسار الهدف", Toast.LENGTH_LONG).show()
                return
            }
            copiedBlock.put(cloneRouteStepForNewPath(original, insertAt + newIndex, indexMap, identity++, insertAt))
            identity += 1000L
        }
        // Build the destination in its final order, shifting all existing route-local references.
        val ordered = JSONArray()
        val prefixCount = insertAt.coerceAtMost(destination.length())
        for (i in 0 until prefixCount) ordered.put(shiftRouteStepIndexes(destination.opt(i), insertAt, selectedIndexes.size))
        for (i in 0 until copiedBlock.length()) ordered.put(copiedBlock.opt(i))
        for (i in insertAt until destination.length()) ordered.put(shiftRouteStepIndexes(destination.opt(i), insertAt, selectedIndexes.size))
        if (!validateCopiedRoute(ordered, ordered.length())) {
            Toast.makeText(this, "فشل فحص سلامة الخطوات؛ لم يتم تعديل المسار الهدف", Toast.LENGTH_LONG).show()
            return
        }
        all.put(destinationName, ordered)
        library.edit().putString("paths", all.toString()).apply()
        val active = learning.getString("activeSavedPath", "").orEmpty() == destinationName
        if (active) {
            learning.edit().putString("steps", ordered.toString())
                .putInt("stepCount", ordered.length())
                .putString("lastAutoSavedRouteSnapshot", ordered.toString()).apply()
            editingSavedPath = destinationName
        }
        Toast.makeText(this, "تمت إضافة ${selectedIndexes.size} خطوة إلى المسار: $destinationName. المسار القديم لم يتغير.", Toast.LENGTH_LONG).show()
        if (active) render()
    }

    private fun showNewRouteNameForCopiedSteps(sourceName: String, source: JSONArray, selectedIndexes: List<Int>) {
        val nameInput = editField("$sourceName - نسخة جديدة", InputType.TYPE_CLASS_TEXT).apply {
            hint = "اسم المسار الجديد"
            selectAll()
        }
        val dialog = ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("إنشاء مسار جديد مستقل")
            .setMessage("سيتم نسخ بيانات الخطوات وإعداداتها كما هي، مع إنشاء هويات جديدة وإعادة ربط مراجع الخطوات الداخلية. المسار القديم لن يتغير.")
            .setView(nameInput)
            .setNegativeButton("إلغاء", null)
            .setPositiveButton("إنشاء", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val newName = nameInput.text.toString().trim()
                if (newName.isBlank()) {
                    Toast.makeText(this, "اكتب اسمًا للمسار الجديد", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val all = readLibrary()
                if (all.has(newName)) {
                    Toast.makeText(this, "يوجد مسار بهذا الاسم بالفعل؛ اختر اسمًا مختلفًا", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                val indexMap = selectedIndexes.withIndex().associate { it.value to it.index }
                val copied = JSONArray()
                var identity = System.currentTimeMillis()
                selectedIndexes.forEachIndexed { newIndex, oldIndex ->
                    val original = source.optJSONObject(oldIndex)
                    if (original == null) {
                        Toast.makeText(this, "تعذر نسخ الخطوة ${oldIndex + 1} لأنها غير صالحة؛ لم يتم إنشاء المسار", Toast.LENGTH_LONG).show()
                        return@setOnClickListener
                    }
                    copied.put(cloneRouteStepForNewPath(original, newIndex, indexMap, identity++))
                    identity += 1000L
                }
                if (!validateCopiedRoute(copied, selectedIndexes.size)) {
                    Toast.makeText(this, "فشل فحص سلامة النسخة؛ لم يتم إنشاء المسار", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                all.put(newName, copied)
                val repeats = readPathRepeatCounts().put(newName, 1)
                library.edit().putString("paths", all.toString())
                    .putString("pathRepeatCounts", repeats.toString()).apply()
                learning.edit().putString("steps", copied.toString())
                    .putInt("stepCount", copied.length()).putString("activeSavedPath", newName)
                    .putInt("repeatCount", 1).putString("lastAutoSavedRouteSnapshot", copied.toString()).apply()
                editingSavedPath = newName
                dialog.dismiss()
                Toast.makeText(this, "تم إنشاء المسار الجديد: ${copied.length()} خطوة مستقلة. المسار القديم لم يتغير.", Toast.LENGTH_LONG).show()
                render()
            }
        }
        dialog.show()
    }

    /**
     * Shifts route-local references when a block is inserted into an existing route.
     * The destination steps themselves are cloned so the source JSON is never mutated.
     */
    private fun shiftRouteStepIndexes(step: Any?, insertionIndex: Int, amount: Int): Any? {
        val referenceKeys = setOf("_sourceStepIndex", "_additionalStepOwnerIndex", "_conditionalOwnerIndex", "_referenceSourceIndex")
        fun shift(value: Any?): Any? = when (value) {
            is JSONObject -> {
                val result = JSONObject()
                val keys = value.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val raw = value.opt(key)
                    if (referenceKeys.contains(key)) {
                        val number = (raw as? Number)?.toInt() ?: raw?.toString()?.toIntOrNull()
                        if (number != null && number >= insertionIndex) {
                            result.put(key, number + amount)
                            continue
                        }
                    }
                    result.put(key, shift(raw))
                }
                result
            }
            is JSONArray -> {
                val result = JSONArray()
                for (i in 0 until value.length()) result.put(shift(value.opt(i)))
                result
            }
            else -> value
        }
        return shift(step)
    }

    /**
     * Deep-clones a recorded route step. Only known playback-temporary fields are
     * discarded; user-authored settings and all VPN-manager configuration/data are untouched.
     */
    private fun cloneRouteStepForNewPath(
        original: JSONObject,
        newIndex: Int,
        indexMap: Map<Int, Int>,
        identity: Long,
        targetIndexOffset: Int = 0
    ): JSONObject {
        val copy = JSONObject(original.toString())
        val runtimeOnlyKeys = listOf("_isRuntimeCopy", "_runtimeStepIndex", "_playbackOnly")
        var nextIdentity = identity + newIndex * 100000L
        fun rebase(value: Any?): Any? {
            return when (value) {
                is JSONObject -> {
                    val result = JSONObject()
                    val keys = value.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        if (runtimeOnlyKeys.contains(key)) continue
                        if (key == "recordedAt") {
                            result.put(key, nextIdentity++)
                            continue
                        }
                        val raw = value.opt(key)
                        if (key == "_sourceStepIndex" || key == "_additionalStepOwnerIndex" || key == "_conditionalOwnerIndex" || key == "_referenceSourceIndex") {
                            val oldIndex = (raw as? Number)?.toInt() ?: raw?.toString()?.toIntOrNull()
                            if (oldIndex != null) {
                                val mapped = indexMap[oldIndex]
                                if (mapped != null) result.put(key, mapped + targetIndexOffset)
                                // A reference to an unselected source step is dropped, not left pointing into the old route.
                                continue
                            }
                        }
                        result.put(key, rebase(raw))
                    }
                    result
                }
                is JSONArray -> {
                    val result = JSONArray()
                    for (i in 0 until value.length()) result.put(rebase(value.opt(i)))
                    result
                }
                JSONObject.NULL -> JSONObject.NULL
                else -> value
            }
        }
        val cloned = rebase(copy) as? JSONObject ?: JSONObject()
        if (!cloned.has("recordedAt")) cloned.put("recordedAt", nextIdentity++)
        return cloned
    }

    /** Basic structural preflight before the new route is committed. */
    private fun validateCopiedRoute(steps: JSONArray, expectedCount: Int): Boolean {
        if (steps.length() != expectedCount || steps.length() == 0) return false
        val identities = HashSet<Long>()
        fun inspect(value: Any?): Boolean {
            return when (value) {
                is JSONObject -> {
                    val keys = value.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val child = value.opt(key)
                        if (key == "recordedAt") {
                            val stamp = (child as? Number)?.toLong() ?: child?.toString()?.toLongOrNull() ?: return false
                            if (!identities.add(stamp)) return false
                        }
                        if (!inspect(child)) return false
                    }
                    true
                }
                is JSONArray -> {
                    for (i in 0 until value.length()) if (!inspect(value.opt(i))) return false
                    true
                }
                else -> true
            }
        }
        for (i in 0 until steps.length()) {
            if (steps.optJSONObject(i) == null || !inspect(steps.opt(i))) return false
        }
        return true
    }

    private fun editPathPreDelayForAllSteps(name: String) {
        val all = readLibrary()
        val steps = all.optJSONArray(name) ?: JSONArray()
        if (steps.length() == 0) {
            Toast.makeText(this, "المسار لا يحتوي على خطوات", Toast.LENGTH_SHORT).show()
            return
        }
        val initial = steps.optJSONObject(0)?.optLong("preDelayMs", 0L)?.div(1000.0)?.toString()?.trimEnd('0')?.trimEnd('.') ?: "0"
        val seconds = editField(initial, InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL).apply {
            hint = "الثواني (0 إلى 120)"
            gravity = Gravity.CENTER
            selectAll()
        }
        val increment = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_item, listOf("×0.1", "×1", "×2", "×5")).also {
                it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            // Bulk wait starts with the finest adjustment, ×0.1 second.
            setSelection(0)
        }
        fun adjust(direction: Int) {
            val current = seconds.text.toString().toDoubleOrNull() ?: 0.0
            val amount = when (increment.selectedItemPosition) { 1 -> 1.0; 2 -> 2.0; 3 -> 5.0; else -> 0.1 }
            val next = (current + direction * amount).coerceIn(0.0, 120.0)
            seconds.setText(if (next % 1.0 == 0.0) next.toInt().toString() else String.format(java.util.Locale.US, "%.1f", next))
            seconds.setSelection(seconds.text.length)
        }
        val adjustRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(android.widget.Button(this@MainActivity).apply {
                text = "−"; isAllCaps = false
                setOnClickListener { adjust(-1) }
            }, LinearLayout.LayoutParams(dp(48), dp(46)))
            addView(seconds, LinearLayout.LayoutParams(0, dp(46), 1f))
            addView(android.widget.Button(this@MainActivity).apply {
                text = "+"; isAllCaps = false
                setOnClickListener { adjust(1) }
            }, LinearLayout.LayoutParams(dp(48), dp(46)))
        }
        val incrementRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(TextView(this@MainActivity).apply {
                text = "مقدار الزيادة:"; setTextColor(white); textSize = 12f
            }, LinearLayout.LayoutParams(-2, dp(42)))
            addView(increment, LinearLayout.LayoutParams(dp(92), dp(42)))
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), 0)
            addView(fieldLabel("مدة الانتظار قبل كل خطوة ونقرة بالثواني"))
            addView(adjustRow, full())
            addView(incrementRow, full())
            addView(note("اختر ×0.1 أو ×1 أو ×2 أو ×5 لتحديد مقدار كل ضغطة. يبدأ الإعداد على ×0.1. سيتم استبدال الانتظار السابق وتطبيق المدة على كل خطوات المسار وفروعه الشرطية والبديلة. اكتب 0 لإلغاء الانتظار المخصص."))
        }
        val dialog = ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("انتظار قبل كل خطوة ونقرة").setView(box).setNegativeButton("إلغاء", null)
            .setPositiveButton("تطبيق على كل الخطوات", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = seconds.text.toString().toDoubleOrNull()
                if (value == null || !value.isFinite() || value !in 0.0..120.0) {
                    Toast.makeText(this, "أدخل مدة صحيحة من 0 إلى 120 ثانية", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                val delayMs = (value * 1000.0).toLong()
                val incrementMs = listOf(100, 1000, 2000, 5000)[increment.selectedItemPosition.coerceIn(0, 3)]
                val incrementStep = listOf(1, 1, 2, 5)[increment.selectedItemPosition.coerceIn(0, 3)]
                var updatedCount = 0
                fun applyToSteps(items: JSONArray) {
                    for (i in 0 until items.length()) {
                        val item = items.optJSONObject(i) ?: continue
                        item.put("preDelayMs", delayMs)
                            .put("preDelayIncrementMs", incrementMs)
                            .put("preDelayStep", incrementStep)
                        updatedCount++
                        listOf("fallbackSteps", "searchBranchFound", "searchBranchMissing").forEach { key ->
                            item.optJSONArray(key)?.let { nested -> applyToSteps(nested) }
                        }
                    }
                }
                applyToSteps(steps)
                all.put(name, steps)
                library.edit().putString("paths", all.toString()).apply()
                if (learning.getString("activeSavedPath", "").orEmpty() == name) {
                    learning.edit().putString("steps", steps.toString()).putInt("stepCount", steps.length()).apply()
                }
                Toast.makeText(this, "تم تطبيق انتظار " + value + " ثانية قبل " + updatedCount + " خطوة/نقرة (بما فيها الفروع) في المسار " + name, Toast.LENGTH_LONG).show()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun loadPath(name: String, notify: Boolean = true) {
        val steps = readLibrary().optJSONArray(name) ?: JSONArray()
        val pathCycles = getPathRepeatCount(name)
        learning.edit().putString("steps", steps.toString()).putInt("stepCount", steps.length())
            .putString("activeSavedPath", name).putInt("repeatCount", pathCycles).apply()
        editingSavedPath = name
        if (notify) Toast.makeText(this, "تم تحميل " + name + " (" + steps.length() + " خطوة)", Toast.LENGTH_LONG).show()
        render()
    }

    private fun showStepEditor(savedName: String?) {
        val source = if (savedName == null) currentSteps() else readLibrary().optJSONArray(savedName) ?: JSONArray()
        if (source.length() == 0) {
            Toast.makeText(this, "لا توجد خطوات لتعديلها", Toast.LENGTH_SHORT).show()
            return
        }

        // تصنيف الخطوات مع الاحتفاظ بفهرسها الأصلي حتى لا يتغير ترتيب المسار عند التعديل.
        val allItems = (0 until source.length()).mapNotNull { index ->
            val step = source.optJSONObject(index) ?: return@mapNotNull null
            val type = step.optString("type", "خطوة")
            val systemAction = step.optBoolean("systemAction", false) ||
                type in setOf("home", "back", "recents", "notifications", "airplane_settings")
            val category = when {
                systemAction -> "أزرار النظام"
                type == "paste" -> "اللصق"
                type in setOf("touch", "scroll") -> "السحب"
                type == "tap" -> "النقرات"
                else -> "أخرى"
            }
            val accessibleName = listOf("targetLabel", "text", "contentDescription", "recognizedImageName", "imageLabel", "visualLabel")
                .map { step.optString(it).trim() }.firstOrNull { it.isNotBlank() }
            val detail = when {
                accessibleName != null && accessibleName != "سحب مسجل" -> accessibleName
                step.optBoolean("imageRecognized", false) || step.optBoolean("visualMatch", false) -> "نقرة مسجلة"
                type == "tap" -> "نقرة بدون كلمة"
                type == "touch" -> "سحب مسجل"
                type == "paste" -> step.optString("text", "خطوة لصق")
                systemAction -> step.optString("text", type)
                else -> step.optString("text", type)
            }
            val hasTextReference = listOf("targetLabel", "contentDescription", "recognizedImageName", "imageLabel", "visualLabel")
                .map { step.optString(it).trim() }.any { it.isNotBlank() }
            val referenceStatus = when {
                step.optBoolean("coordinateOnly", false) -> "إحداثيات مباشرة"
                hasTextReference -> "تعرف نصي"
                else -> "إحداثيات احتياطية"
            }
            val countryMarker = when (step.optString("vpnCountryBoundary")) {
                "start" -> "بداية دولة: " + step.optString("vpnCountryName")
                "end" -> "نهاية دولة: " + step.optString("vpnCountryName")
                else -> ""
            }
            val explicitCountryMarker = when {
                step.optBoolean("androidPermissionStep", false) -> "خطوة إذن Android"
                step.optBoolean("vpnServerMenuStep", false) -> "فتح قائمة دول وسيرفرات VPN"
                step.optBoolean("vpnServerSelectStep", false) -> "اختيار سيرفر VPN"
                step.optBoolean("vpnCountrySelectStep", false) -> "اختيار دولة VPN"
                else -> ""
            }
            Triple(index, category, (index + 1).toString() + " ـ " + detail + "  •  " + referenceStatus +
                (if (explicitCountryMarker.isNotBlank()) "  •  " + explicitCountryMarker else "") +
                (if (countryMarker.isNotBlank()) "  •  " + countryMarker else ""))
        }

        val categories = listOf("الجميع", "النقرات", "السحب", "أزرار النظام", "اللصق")
        val dialogContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(4))
            setBackgroundColor(bg)
        }
        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val list = android.widget.ListView(this).apply {
            divider = android.graphics.drawable.ColorDrawable(Color.argb(55, 255, 255, 255))
            dividerHeight = dp(1)
            setBackgroundColor(bg)
        }
        dialogContent.addView(android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(tabs, android.view.ViewGroup.LayoutParams(-2, dp(48)))
        })
        // The dialog reference is initialized before the button can be tapped.
        lateinit var editorDialog: AlertDialog
        val addSearchStep = action("＋ إضافة خطوة البحث عن كلمة أو عنصر", cyan) {
            val updated = JSONArray()
            for (i in 0 until source.length()) updated.put(source.get(i))
            updated.put(JSONObject()
                .put("type", "word_search")
                .put("text", "البحث عن كلمة أو عنصر")
                .put("searchWord", "")
                .put("autoScrollSearch", true)
                .put("stopWhenFound", true)
                .put("enabled", true)
                .put("fallbackEnabled", false)
                .put("fallbackSteps", JSONArray()))
            saveEditedSteps(updated, savedName)
            editorDialog.dismiss()
            Toast.makeText(this, "أُضيفت خطوة البحث في نهاية المسار؛ اكتب الكلمة من تعديلها", Toast.LENGTH_LONG).show()
            showStepEditor(savedName)
        }
        dialogContent.addView(addSearchStep, LinearLayout.LayoutParams(-1, dp(48)))

        var multiSelectMode = false
        val selectedStepIndices = linkedSetOf<Int>()
        val selectionControls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val toggleSelectionButton = android.widget.Button(this).apply {
            text = "تحديد عدة خطوات"
            isAllCaps = false
        }
        val deleteSelectedButton = android.widget.Button(this).apply {
            text = "حذف المحدد (0)"
            isAllCaps = false
            isEnabled = false
            setOnClickListener {
                val targets = selectedStepIndices.toSet()
                if (targets.isEmpty()) return@setOnClickListener
                ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this@MainActivity, android.R.style.Theme_Material_Dialog_Alert))
                    .setTitle("تأكيد حذف الخطوات")
                    .setMessage("سيتم حذف ${targets.size} خطوة من المسار. هل تريد المتابعة؟")
                    .setNegativeButton("إلغاء", null)
                    .setPositiveButton("حذف") { _, _ ->
                        val updatedSteps = JSONArray()
                        for (i in 0 until source.length()) {
                            if (i !in targets) updatedSteps.put(source.get(i))
                        }
                        saveEditedSteps(updatedSteps, savedName)
                        selectedStepIndices.clear()
                        multiSelectMode = false
                        editorDialog.dismiss()
                        Toast.makeText(this@MainActivity, "تم حذف ${targets.size} خطوة وإعادة ترقيم المسار", Toast.LENGTH_LONG).show()
                        showStepEditor(savedName)
                    }.show()
            }
        }
        selectionControls.addView(toggleSelectionButton, LinearLayout.LayoutParams(0, dp(46), 1f))
        selectionControls.addView(deleteSelectedButton, LinearLayout.LayoutParams(0, dp(46), 1f))
        dialogContent.addView(selectionControls, LinearLayout.LayoutParams(-1, dp(50)))
        dialogContent.addView(list, LinearLayout.LayoutParams(-1, dp(300)))

        var selectedCategory = "الجميع"
        fun refreshCategory() {
            val filtered = allItems.filter { item ->
                selectedCategory == "الجميع" ||
                    (selectedCategory == "النقرات" && item.second == "النقرات") ||
                    (selectedCategory == "السحب" && item.second == "السحب") ||
                    (selectedCategory == "أزرار النظام" && item.second == "أزرار النظام") ||
                    (selectedCategory == "اللصق" && item.second == "اللصق")
            }
            list.choiceMode = if (multiSelectMode) android.widget.ListView.CHOICE_MODE_MULTIPLE else android.widget.ListView.CHOICE_MODE_NONE
            list.adapter = object : android.widget.ArrayAdapter<String>(
                this,
                if (multiSelectMode) android.R.layout.simple_list_item_multiple_choice else android.R.layout.simple_list_item_1,
                filtered.map { it.third }
            ) {
                override fun getView(position: Int, convertView: android.view.View?, parent: android.view.ViewGroup): android.view.View {
                    return super.getView(position, convertView, parent).also { row ->
                        (row as? android.widget.TextView)?.setTextColor(white)
                    }
                }
            }
            if (multiSelectMode) {
                filtered.forEachIndexed { position, item ->
                    list.setItemChecked(position, item.first in selectedStepIndices)
                }
            }
            deleteSelectedButton.text = "حذف المحدد (${selectedStepIndices.size})"
            deleteSelectedButton.isEnabled = selectedStepIndices.isNotEmpty()
            list.setOnItemClickListener { _, _, position, _ ->
                val originalIndex = filtered[position].first
                if (multiSelectMode) {
                    if (list.isItemChecked(position)) selectedStepIndices.add(originalIndex)
                    else selectedStepIndices.remove(originalIndex)
                    deleteSelectedButton.text = "حذف المحدد (${selectedStepIndices.size})"
                    deleteSelectedButton.isEnabled = selectedStepIndices.isNotEmpty()
                    return@setOnItemClickListener
                }
                val step = source.optJSONObject(originalIndex) ?: return@setOnItemClickListener
                editorDialog.dismiss()
                if (step.optString("type") != "tap") {
                    editStepCondition(source, originalIndex, step, savedName)
                } else editTapStep(source, originalIndex, step, savedName)
            }
            list.setOnItemLongClickListener { _, row, position, _ ->
                val originalIndex = filtered[position].first
                if (multiSelectMode) {
                    if (selectedStepIndices.isEmpty() || originalIndex !in selectedStepIndices) {
                        return@setOnItemLongClickListener true
                    }
                    val movingIndices = selectedStepIndices.sorted()
                    val dragData = android.content.ClipData.newPlainText("route_step_indices", movingIndices.joinToString(","))
                    val shadow = android.view.View.DragShadowBuilder(row)
                    val started = if (android.os.Build.VERSION.SDK_INT >= 24)
                        row.startDragAndDrop(dragData, shadow, ArrayList(movingIndices), 0)
                    else {
                        @Suppress("DEPRECATION")
                        row.startDrag(dragData, shadow, ArrayList(movingIndices), 0)
                    }
                    if (started) Toast.makeText(this@MainActivity, "اسحب الخطوات المحددة معًا إلى الموضع الجديد", Toast.LENGTH_SHORT).show()
                    return@setOnItemLongClickListener true
                }
                val dragData = android.content.ClipData.newPlainText("route_step_index", originalIndex.toString())
                val shadow = android.view.View.DragShadowBuilder(row)
                if (android.os.Build.VERSION.SDK_INT >= 24) row.startDragAndDrop(dragData, shadow, originalIndex, 0)
                else {
                    @Suppress("DEPRECATION")
                    row.startDrag(dragData, shadow, originalIndex, 0)
                }
                Toast.makeText(this@MainActivity, "اسحب الخطوة إلى مكانها الجديد ثم أفلتها", Toast.LENGTH_SHORT).show()
                true
            }
            // Auto-scroll the step list while a dragged row is held near its edges.
            var dragAutoScrollDirection = 0
            val dragAutoScroll = object : Runnable {
                override fun run() {
                    if (dragAutoScrollDirection == 0) return
                    list.smoothScrollBy(dragAutoScrollDirection * dp(22), 70)
                    list.postDelayed(this, 45L)
                }
            }
            fun updateDragAutoScroll(y: Float) {
                val edge = dp(76).toFloat()
                val direction = when {
                    y < edge -> -1
                    y > list.height - edge -> 1
                    else -> 0
                }
                if (direction == dragAutoScrollDirection) return
                dragAutoScrollDirection = direction
                list.removeCallbacks(dragAutoScroll)
                if (direction != 0) list.post(dragAutoScroll)
            }
            list.setOnDragListener { _, event ->
                when (event.action) {
                    android.view.DragEvent.ACTION_DRAG_STARTED -> true
                    android.view.DragEvent.ACTION_DRAG_ENTERED -> {
                        updateDragAutoScroll(event.y)
                        true
                    }
                    android.view.DragEvent.ACTION_DRAG_LOCATION -> {
                        updateDragAutoScroll(event.y)
                        true
                    }
                    android.view.DragEvent.ACTION_DRAG_EXITED -> {
                        dragAutoScrollDirection = 0
                        list.removeCallbacks(dragAutoScroll)
                        true
                    }
                    android.view.DragEvent.ACTION_DROP -> {
                        dragAutoScrollDirection = 0
                        list.removeCallbacks(dragAutoScroll)
                        val toPosition = list.pointToPosition(event.x.toInt(), event.y.toInt())
                        if (toPosition == android.widget.ListView.INVALID_POSITION) return@setOnDragListener false
                        val toIndex = filtered[toPosition].first
                        val reordered = ArrayList<JSONObject>()
                        for (i in 0 until source.length()) reordered.add(JSONObject(source.getJSONObject(i).toString()))
                        if (multiSelectMode) {
                            val movingIndices = (event.localState as? List<*>)?.mapNotNull { it as? Int }?.distinct()?.sorted()
                                ?: return@setOnDragListener false
                            if (movingIndices.isEmpty() || movingIndices.any { it !in reordered.indices }) return@setOnDragListener false
                            if (toIndex in movingIndices) return@setOnDragListener true
                            val movingSet = movingIndices.toSet()
                            val movingSteps = movingIndices.map { reordered[it] }
                            val remaining = reordered.filterIndexed { index, _ -> index !in movingSet }
                            val insertionIndex = (0 until toIndex).count { it !in movingSet }.coerceIn(0, remaining.size)
                            val grouped = ArrayList<JSONObject>(remaining.size + movingSteps.size)
                            grouped.addAll(remaining.take(insertionIndex))
                            grouped.addAll(movingSteps)
                            grouped.addAll(remaining.drop(insertionIndex))
                            val updated = JSONArray()
                            grouped.forEach { updated.put(it) }
                            saveEditedSteps(updated, savedName)
                            selectedStepIndices.clear()
                            multiSelectMode = false
                            editorDialog.dismiss()
                            Toast.makeText(this@MainActivity, "تم نقل ${movingSteps.size} خطوات محددة معًا", Toast.LENGTH_SHORT).show()
                            showStepEditor(savedName)
                            return@setOnDragListener true
                        }
                        val fromIndex = event.localState as? Int ?: return@setOnDragListener false
                        if (fromIndex == toIndex || fromIndex !in reordered.indices || toIndex !in reordered.indices) return@setOnDragListener true
                        val moved = reordered.removeAt(fromIndex)
                        reordered.add(toIndex.coerceIn(0, reordered.size), moved)
                        val updated = JSONArray()
                        reordered.forEach { updated.put(it) }
                        saveEditedSteps(updated, savedName)
                        editorDialog.dismiss()
                        Toast.makeText(this@MainActivity, "تم نقل الخطوة إلى موضعها الجديد", Toast.LENGTH_SHORT).show()
                        showStepEditor(savedName)
                        true
                    }
                    android.view.DragEvent.ACTION_DRAG_ENDED -> {
                        dragAutoScrollDirection = 0
                        list.removeCallbacks(dragAutoScroll)
                        true
                    }
                    else -> true
                }
            }
            for (i in 0 until tabs.childCount) {
                val button = tabs.getChildAt(i) as? android.widget.TextView ?: continue
                val active = button.text.toString().substringBefore("  (") == selectedCategory
                button.setTextColor(if (active) Color.WHITE else muted)
                button.background = shape(if (active) accent else Color.rgb(45, 48, 64), 12)
            }
        }
        toggleSelectionButton.setOnClickListener {
            multiSelectMode = !multiSelectMode
            selectedStepIndices.clear()
            toggleSelectionButton.text = if (multiSelectMode) "إلغاء التحديد" else "تحديد عدة خطوات"
            refreshCategory()
        }
        categories.forEach { category ->
            val count = when (category) {
                "الجميع" -> allItems.size
                else -> allItems.count { it.second == category }
            }
            val tab = android.widget.TextView(this).apply {
                text = "$category  ($count)"
                textSize = 13f
                gravity = android.view.Gravity.CENTER
                setTextColor(white)
                setPadding(dp(12), 0, dp(12), 0)
                layoutParams = LinearLayout.LayoutParams(-2, dp(40)).apply {
                    marginStart = dp(3)
                    marginEnd = dp(3)
                }
                setOnClickListener {
                    selectedCategory = category
                    refreshCategory()
                }
            }
            tabs.addView(tab)
        }
        editorDialog = ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("تعديل خطوات المسار")
            .setView(dialogContent)
            .setNegativeButton("إغلاق", null)
            .create()
        refreshCategory()
        editorDialog.show()
        editorDialog.window?.setBackgroundDrawable(backgroundDrawable("app_dialogs"))
        editorDialog.window?.setLayout(
            (resources.displayMetrics.widthPixels - dp(28)).coerceAtLeast(dp(280)),
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    private fun buildPreDelayEditor(step: JSONObject): Pair<LinearLayout, EditText> {
        val value = editField((step.optLong("preDelayMs", 0L) / 1000.0).toString().trimEnd('0').trimEnd('.'),
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL).apply { hint = "0 = بدون انتظار إضافي" }
        val increment = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_item, listOf("×0.1", "×1", "×2", "×5")).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            val savedIncrement = step.optInt("preDelayIncrementMs", -1)
            setSelection(when {
                savedIncrement == 100 -> 0
                savedIncrement == 1000 -> 1
                savedIncrement == 2000 -> 2
                savedIncrement == 5000 -> 3
                step.optInt("preDelayStep", 1) == 2 -> 2
                step.optInt("preDelayStep", 1) == 5 -> 3
                else -> 1
            })
        }
        fun adjust(direction: Int) {
            val current = value.text.toString().toDoubleOrNull() ?: 0.0
            val amount = when (increment.selectedItemPosition) { 0 -> 0.1; 2 -> 2.0; 3 -> 5.0; else -> 1.0 }
            val next = (current + direction * amount).coerceIn(0.0, 120.0)
            value.setText(if (next % 1.0 == 0.0) next.toInt().toString() else next.toString())
            value.setSelection(value.text.length)
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(android.widget.Button(this@MainActivity).apply { text = "−"; isAllCaps = false; setOnClickListener { adjust(-1) } }, LinearLayout.LayoutParams(dp(44), dp(44)))
            addView(value, LinearLayout.LayoutParams(0, dp(46), 1f))
            addView(android.widget.Button(this@MainActivity).apply { text = "+"; isAllCaps = false; setOnClickListener { adjust(1) } }, LinearLayout.LayoutParams(dp(44), dp(44)))
        }
        val incrementRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(TextView(this@MainActivity).apply { text = "مقدار الزيادة:"; setTextColor(white); textSize = 12f }, LinearLayout.LayoutParams(-2, dp(42)))
            addView(increment, LinearLayout.LayoutParams(dp(88), dp(42)))
        }
        val container = LinearLayout(this).apply {
            tag = increment
            orientation = LinearLayout.VERTICAL
            addView(fieldLabel("انتظار قبل تنفيذ هذه الخطوة بالثواني (0 إلى 120)"))
            addView(row)
            addView(incrementRow)
            addView(note("اختر ×0.1 أو ×1 أو ×2 أو ×5 لتحديد مقدار كل ضغطة. الانتظار خاص بهذه الخطوة ولا يتأثر بسرعة التشغيل."))
        }
        return container to value
    }
    private fun repeatIncrementButton(label: String, field: EditText, max: Int): android.widget.Button {
        return action(label, cyan) {
            val current = field.text.toString().toIntOrNull()?.coerceIn(1, max) ?: 1
            val next = (current + 1).coerceAtMost(max)
            field.setText(next.toString())
            field.setSelection(field.text.length)
            Toast.makeText(this, "عدد التكرار الآن: $next", Toast.LENGTH_SHORT).show()
        }
    }

    private fun editTapStep(steps: JSONArray, index: Int, step: JSONObject, savedName: String?) {
        val x = editField(step.optDouble("x", 0.0).toString(), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val y = editField(step.optDouble("y", 0.0).toString(), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val count = editField(step.optInt("tapCount", 1).toString(), InputType.TYPE_CLASS_NUMBER)
        val repeatStepCount = editField(step.optInt("repeatStepCount", 1).coerceIn(1,100).toString(), InputType.TYPE_CLASS_NUMBER).apply { hint = "1 = مرة واحدة، حتى 100 مرة" }
        val hold = editField(step.optLong("longPressMs", 0L).toString(), InputType.TYPE_CLASS_NUMBER)
        val preDelayEditor = buildPreDelayEditor(step)
        val preDelaySeconds = preDelayEditor.second
        val stepEnabled = CheckBox(this).apply {
            text = "✓ تفعيل هذه الخطوة عند تشغيل المسار"
            setTextColor(white)
            isChecked = step.optBoolean("enabled", true)
        }
        val vpnServerMenuStep = CheckBox(this).apply {
            text = "☰ هذه الخطوة تفتح قائمة دول وسيرفرات VPN"
            setTextColor(white)
            isChecked = step.optBoolean("vpnServerMenuStep", false)
        }
        val androidPermissionStep = CheckBox(this).apply {
            text = "🔐 هذه خطوة مستقلة للتعامل مع إذن Android"
            setTextColor(white)
            isChecked = step.optBoolean("androidPermissionStep", false)
        }
        val vpnCountrySelectStep = CheckBox(this).apply {
            text = "🌐 هذه الخطوة تختار دولة VPN"
            setTextColor(white)
            isChecked = step.optBoolean("vpnCountrySelectStep", false)
        }
        val vpnCountryName = editField(step.optString("vpnCountryName"), InputType.TYPE_CLASS_TEXT).apply {
            hint = "اسم الدولة اختياري — مثال: Germany"
        }
        val vpnCountryConnectedKeyword = editField(step.optString("vpnConnectedKeyword"), InputType.TYPE_CLASS_TEXT).apply {
            hint = "كلمة تظهر داخل VPN بعد اختيار الدولة — اتركها فارغة للفحص التلقائي"
        }
        val vpnCountryOnceForServers = CheckBox(this).apply {
            text = "✓ اختر الدولة مرة واحدة فقط عند وجود عدة سيرفرات"
            setTextColor(white)
            isChecked = step.optBoolean("vpnCountryOnceForServers", false)
        }
        val vpnOpenStep = CheckBox(this).apply {
            text = "▶ هذه خطوة Open/تشغيل اتصال VPN"
            setTextColor(white)
            isChecked = step.optBoolean("vpnOpenStep", false)
        }
        val vpnOpenOncePerEntry = CheckBox(this).apply {
            text = "↪ نفّذ Open مرة عند دخول تطبيق VPN فقط"
            setTextColor(white)
            isChecked = step.optBoolean("vpnOpenOncePerEntry", false)
        }
        val vpnServerSelectStep = CheckBox(this).apply {
            text = "🖧 هذه الخطوة تختار سيرفر VPN"
            setTextColor(white)
            isChecked = step.optBoolean("vpnServerSelectStep", false)
        }
        val temporaryAdProtectionStep = CheckBox(this).apply {
            text = "🛡️ فعّل الحجب المدمج مؤقتًا أثناء هذه الخطوة"
            setTextColor(white)
            isChecked = step.optBoolean("temporaryAdProtectionStep", false)
        }
        val vpnServerName = editField(step.optString("vpnServerName"), InputType.TYPE_CLASS_TEXT).apply {
            hint = "اسم السيرفر اختياري — مثال: USA 2"
        }
        val vpnServerCountryName = editField(step.optString("vpnServerCountryName"), InputType.TYPE_CLASS_TEXT).apply {
            hint = "الدولة التابعة لهذا السيرفر — عربي أو English"
        }
        val vpnServerConnectedKeyword = editField(step.optString("vpnConnectedKeyword"), InputType.TYPE_CLASS_TEXT).apply {
            hint = "كلمة تظهر داخل VPN بعد اختيار السيرفر — اتركها فارغة للفحص التلقائي"
        }
        val waitForTarget = CheckBox(this).apply {
            text = "انتظر ظهور الهدف لهذه الخطوة إذا لم يظهر"
            setTextColor(white)
            isChecked = step.optBoolean("waitForTarget", false)
        }
        var fallbackSteps = step.optJSONArray("fallbackSteps") ?: JSONArray()
        val restartCycleAfterFallback = CheckBox(this).apply {
            text = "إذا نجحت الخطوات الإضافية، أعد نفس التكرار من أوله"
            setTextColor(white)
            isChecked = step.optBoolean("fallbackRestartCycleOnSuccess", false)
        }
        val fallbackPicker = android.widget.Button(this).apply {
            animateButtonColors(this, cyan)
            isAllCaps = false
            text = "اختيار خطوات إضافية عند عدم العثور (" + fallbackSteps.length() + ")"
            setOnClickListener {
                val candidateIndexes = (0 until steps.length()).filter { candidateIndex ->
                    candidateIndex != index && steps.optJSONObject(candidateIndex)?.optString("type") != "word_search" &&
                        (steps.optJSONObject(candidateIndex)?.optBoolean("conditionalOnly", false) != true ||
                            (0 until fallbackSteps.length()).any { fallbackSteps.optJSONObject(it)?.optInt("_sourceStepIndex", -1) == candidateIndex })
                }
                val labels = candidateIndexes.map { candidateIndex ->
                    val candidate = steps.optJSONObject(candidateIndex) ?: JSONObject()
                    val label = listOf("targetLabel", "text", "contentDescription", "recognizedImageName")
                        .map { candidate.optString(it).trim() }.firstOrNull { it.isNotBlank() }
                        ?: candidate.optString("type", "خطوة")
                    "الخطوة " + (candidateIndex + 1) + ": " + label
                }
                val selected = BooleanArray(candidateIndexes.size) { pos ->
                    (0 until fallbackSteps.length()).any { fallbackSteps.optJSONObject(it)?.optInt("_sourceStepIndex", -1) == candidateIndexes[pos] }
                }
                ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this@MainActivity, android.R.style.Theme_Material_Dialog_Alert))
                    .setTitle("خطوات بديلة عند غياب الهدف")
                    .setMultiChoiceItems(labels.toTypedArray(), selected) { _, which, checked -> selected[which] = checked }
                    .setNegativeButton("إلغاء", null)
                    .setPositiveButton("حفظ الخطوات") { _, _ ->
                        for (oldPos in 0 until fallbackSteps.length()) {
                            val oldIndex = fallbackSteps.optJSONObject(oldPos)?.optInt("_sourceStepIndex", -1) ?: -1
                            if (oldIndex in 0 until steps.length() && oldIndex != index) steps.optJSONObject(oldIndex)?.put("fallbackOnly", false)
                        }
                        val chosen = JSONArray()
                        candidateIndexes.forEachIndexed { pos, sourceIndex ->
                            if (selected[pos]) {
                                val original = steps.optJSONObject(sourceIndex) ?: JSONObject()
                                val copy = JSONObject(original.toString())
                                copy.put("_sourceStepIndex", sourceIndex).put("_isAdditionalStep", true)
                                    .put("_stepRole", "additional")
                                    .put("_additionalStepKind", "missing_target_fallback")
                                    .put("_additionalStepOwnerIndex", index)
                                    .put("_additionalStepOrder", chosen.length())
                                chosen.put(copy)
                                original.put("fallbackOnly", true).put("conditionalOnly", true)
                                    .put("_conditionalOwnerIndex", index).put("_additionalStepKind", "missing_target_fallback")
                            }
                        }
                        fallbackSteps = chosen
                        step.put("fallbackSteps", chosen).put("fallbackEnabled", chosen.length() > 0)
                        steps.put(index, step)
                        saveEditedSteps(steps, savedName)
                        Toast.makeText(this@MainActivity,
                            if (chosen.length() > 0) "تم حفظ " + chosen.length() + " خطوة بديلة بالترتيب" else "تم إلغاء الخطوات البديلة",
                            Toast.LENGTH_LONG).show()
                    }.show()
            }
        }
        val verifyAppExit = CheckBox(this).apply {
            text = "فحص هل خرج التطبيق بعد هذه الخطوة"
            setTextColor(white)
            isChecked = step.optBoolean("verifyAppExit", false)
        }
        val targetLabel = editField(step.optString("targetLabel").ifBlank { step.optString("text") }, InputType.TYPE_CLASS_TEXT)
        targetLabel.hint = "مثال: متابعة أو تسجيل الدخول"
        val waitForCover = CheckBox(this).apply {
            text = "انتظار مرور الشريط أو الطبقة التي تغطي الهدف قبل النقر"
            setTextColor(white)
            isChecked = step.optBoolean("waitForCoverToPass", false)
            isEnabled = true
        }
        val coordinateOnly = CheckBox(this).apply {
            text = "منع الرصد عن هذه الخطوة — نفّذها بالإحداثيات المحفوظة فقط"
            setTextColor(white)
            isChecked = !step.optBoolean("monitor", true) || step.optBoolean("coordinateOnly", false)
        }
        val captureNumericId = CheckBox(this).apply {
            text = "التقاط المعرّف المتغير بعد هذه النقرة (رقم أو اسم أو نص)"
            setTextColor(white)
            isChecked = step.optBoolean("captureNumericId", false) || step.optBoolean("dynamicTargetMatch", false)
        }
        val numberedFileByCycle = CheckBox(this).apply {
            text = "تغيير رقم الملف تلقائيًا حسب رقم التكرار"
            setTextColor(white)
            isChecked = step.optBoolean("numberedFileByCycle", false)
        }
        val numberedFirstName = editField(step.optString("numberedFirstName"), InputType.TYPE_CLASS_TEXT).apply {
            hint = "مثال: Report_001.txt"
        }
        val numberedLastName = editField(step.optString("numberedLastName"), InputType.TYPE_CLASS_TEXT).apply {
            hint = "مثال: Report_1000.txt"
        }
        val skipWord = editField(step.optString("skipIfWordMissing"), InputType.TYPE_CLASS_TEXT)
        skipWord.hint = "مثال: تسجيل الدخول"
        val skipPresentWord = editField(step.optString("skipIfWordPresent"), InputType.TYPE_CLASS_TEXT)
        skipPresentWord.hint = "مثال: متصل"
        val skipFollowing = editField(step.optInt("skipFollowingCount", 0).toString(), InputType.TYPE_CLASS_NUMBER)
        skipFollowing.hint = "0 = تخطي هذه الخطوة فقط"
        val skipPresentFollowing = editField(step.optInt("skipIfWordPresentFollowingCount", 0).toString(), InputType.TYPE_CLASS_NUMBER)
        skipPresentFollowing.hint = "0 = تخطي هذه الخطوة فقط"
        var editDialogRef: AlertDialog? = null
        val saveTapEdits: () -> Boolean = {
            val nx = x.text.toString().toDoubleOrNull()
            val ny = y.text.toString().toDoubleOrNull()
            if (nx == null || ny == null || nx < 0 || ny < 0) {
                Toast.makeText(this, "أدخل إحداثيات صحيحة", Toast.LENGTH_SHORT).show()
                false
            } else {
                val learnedLabel = targetLabel.text.toString().trim()
                val firstFile = numberedFirstName.text.toString().trim()
                val lastFile = numberedLastName.text.toString().trim()
                val firstParts = if (numberedFileByCycle.isChecked) fileNumberParts(firstFile) else null
                val lastParts = if (numberedFileByCycle.isChecked) fileNumberParts(lastFile) else null
                val numberingInvalid = numberedFileByCycle.isChecked &&
                    (firstParts == null || lastParts == null || firstParts.first != lastParts.first ||
                     firstParts.second != lastParts.second || lastParts.third < firstParts.third ||
                     (lastParts.third - firstParts.third + 1) > 100000)
                if ((waitForCover.isChecked && learnedLabel.isBlank()) || numberingInvalid ||
                    (numberedFileByCycle.isChecked && (firstFile.isBlank() || lastFile.isBlank()))) {
                    Toast.makeText(this, "أدخل اسم ملف البداية والنهاية كاملين، مع تطابق النص قبل الرقم وبعده وأن تكون النهاية أكبر أو مساوية للبداية", Toast.LENGTH_LONG).show()
                    false
                } else {
                    val coordinatesOnly = coordinateOnly.isChecked || learnedLabel.isBlank()
                    step.put("x", nx).put("y", ny)
                    .put("tapCount", (count.text.toString().toIntOrNull() ?: 1).coerceIn(1, 20))
                    .put("repeatStepCount", (repeatStepCount.text.toString().toIntOrNull() ?: 1).coerceIn(1, 100))
                    .put("longPressMs", (hold.text.toString().toLongOrNull() ?: 0L).coerceIn(0L, 60000L))
                    .put("preDelayMs", ((preDelaySeconds.text.toString().toDoubleOrNull() ?: 0.0) * 1000.0).toLong().coerceIn(0L, 120000L))
                    .put("preDelayStep", when ((preDelayEditor.first.tag as Spinner).selectedItemPosition) { 2 -> 2; 3 -> 5; else -> 1 })
                    .put("preDelayIncrementMs", listOf(100, 1000, 2000, 5000)[(preDelayEditor.first.tag as Spinner).selectedItemPosition.coerceIn(0, 3)])
                    .put("enabled", stepEnabled.isChecked)
                    .put("vpnServerMenuStep", vpnServerMenuStep.isChecked)
                    .put("androidPermissionStep", androidPermissionStep.isChecked)
                    .put("vpnCountrySelectStep", vpnCountrySelectStep.isChecked)
                    .put("vpnCountryOnceForServers", vpnCountryOnceForServers.isChecked)
                    .put("vpnOpenStep", vpnOpenStep.isChecked)
                    .put("vpnOpenOncePerEntry", vpnOpenOncePerEntry.isChecked)
                    .put("vpnServerSelectStep", vpnServerSelectStep.isChecked)
                    .put("temporaryAdProtectionStep", temporaryAdProtectionStep.isChecked)
                    .put("vpnServerName", if (vpnServerSelectStep.isChecked) vpnServerName.text.toString().trim() else "")
                    .put("vpnServerCountryName", if (vpnServerSelectStep.isChecked) vpnServerCountryName.text.toString().trim() else "")
                    .put("vpnCountryName", if (vpnCountrySelectStep.isChecked) vpnCountryName.text.toString().trim() else if (vpnServerSelectStep.isChecked) vpnServerCountryName.text.toString().trim() else "")
                    .put("vpnConnectedKeyword", when { vpnServerSelectStep.isChecked -> vpnServerConnectedKeyword.text.toString().trim(); vpnCountrySelectStep.isChecked -> vpnCountryConnectedKeyword.text.toString().trim(); else -> "" })
                    .put("waitForTarget", waitForTarget.isChecked && !coordinatesOnly)
                    .put("verifyAppExit", verifyAppExit.isChecked)
                    .put("fallbackEnabled", fallbackSteps.length() > 0)
                    .put("fallbackSteps", fallbackSteps)
                    .put("fallbackRestartCycleOnSuccess", restartCycleAfterFallback.isChecked)
                    .put("targetLabel", learnedLabel)
                    .put("monitor", !coordinatesOnly)
                    .put("coordinateOnly", coordinatesOnly)
                    .put("captureNumericId", captureNumericId.isChecked)
                    .put("dynamicTargetMatch", captureNumericId.isChecked)
                    .put("numberedFileByCycle", numberedFileByCycle.isChecked)
                    .put("numberedFirstName", if (numberedFileByCycle.isChecked) firstFile else "")
                    .put("numberedLastName", if (numberedFileByCycle.isChecked) lastFile else "")
                    .put("numberedPrefix", firstParts?.first ?: "")
                    .put("numberedSuffix", firstParts?.second ?: "")
                    .put("numberedStart", firstParts?.third ?: 0)
                    .put("numberedEnd", lastParts?.third ?: 0)
                    .put("numberedWidth", if (numberedFileByCycle.isChecked) Regex("[0-9]+(?!.*[0-9])").find(firstFile)?.value?.length ?: 1 else 1)
                    .put("waitForCoverToPass", waitForCover.isChecked && !coordinatesOnly)
                    .put("skipIfWordMissing", skipWord.text.toString().trim())
                    .put("skipIfWordPresent", skipPresentWord.text.toString().trim())
                    .put("skipFollowingCount", parseNumber(skipFollowing.text.toString(), 0).coerceIn(0, 100))
                    .put("skipIfWordPresentFollowingCount", parseNumber(skipPresentFollowing.text.toString(), 0).coerceIn(0, 100))
            if (step.optString("type") != "word_search") step.put("repeatStepCount", (repeatStepCount.text.toString().toIntOrNull() ?: 1).coerceIn(1,100))
                    steps.put(index, step)
                    saveEditedSteps(steps, savedName)
                    if (numberedFileByCycle.isChecked && firstParts != null && lastParts != null) {
                        val rangeCycles = (lastParts.third - firstParts.third + 1).coerceIn(1, 100000)
                        learning.edit().putInt("repeatCount", rangeCycles).apply()
                        if (savedName != null) {
                            val repeatCounts = try { JSONObject(library.getString("pathRepeatCounts", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
                            repeatCounts.put(savedName, rangeCycles)
                            library.edit().putString("pathRepeatCounts", repeatCounts.toString()).apply()
                        }
                        Toast.makeText(this, "تم ضبط تكرار المسار تلقائيًا إلى $rangeCycles مرة حسب نطاق الملفات", Toast.LENGTH_LONG).show()
                    }
                    true
                }
            }
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                weightSum = 2f
                addView(android.widget.Button(this@MainActivity).apply {
                    animateButtonColors(this)
                    text = "← الخطوة السابقة"; isAllCaps = false
                    layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f)
                    isEnabled = index > 0
                    setOnClickListener {
                        if (saveTapEdits()) {
                            editDialogRef?.dismiss()
                            openStepEditorAt(steps, index - 1, savedName)
                        }
                    }
                })
                addView(android.widget.Button(this@MainActivity).apply {
                    animateButtonColors(this)
                    text = "الخطوة التالية →"; isAllCaps = false
                    layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f)
                    isEnabled = index < steps.length() - 1
                    setOnClickListener {
                        if (saveTapEdits()) {
                            editDialogRef?.dismiss()
                            openStepEditorAt(steps, index + 1, savedName)
                        }
                    }
                })
            })
            addView(android.widget.Button(this@MainActivity).apply {
                animateButtonColors(this, cyan)
                text = "نقل هذه الخطوة إلى رقم آخر"; isAllCaps = false
                setOnClickListener {
                    if (saveTapEdits()) {
                        editDialogRef?.dismiss()
                        showMoveStepDialog(steps, index, savedName)
                    }
                }
            })
            addView(android.widget.Button(this@MainActivity).apply {
                animateButtonColors(this, Color.rgb(38, 150, 112))
                text = "⧉ تكرار الخطوة كاملة مرة إضافية"; isAllCaps = false
                setOnClickListener {
                    if (saveTapEdits()) {
                        val duplicated = duplicateStepAfter(steps, index, savedName)
                        if (duplicated != null) {
                            editDialogRef?.dismiss()
                            openStepEditorAt(duplicated, index + 1, savedName)
                        }
                    }
                }
            })
            addView(fieldLabel("موضع X")); addView(x)
            addView(fieldLabel("موضع Y")); addView(y)
            addView(fieldLabel("عدد الضغطات داخل النقرة الواحدة")); addView(count)
            addView(fieldLabel("عدد مرات تكرار هذه الخطوة كاملة")); addView(repeatStepCount)
            addView(repeatIncrementButton("＋ كرر الخطوة كاملة مرة إضافية", repeatStepCount, 100))
            addView(fieldLabel("مدة النقرة المطولة (0 = نقرة عادية)")); addView(hold)
            addView(preDelayEditor.first)
            addView(stepEnabled)
            addView(vpnServerMenuStep)
            addView(androidPermissionStep)
            addView(note("سجّل نقرة الموافقة الفعلية على نافذة Android ثم علّم هذه الخطوة؛ سيعيد ClickNoor تنفيذ اللمسة المسجلة في موضعها داخل المسار. لا تُنفّذ اللمسة إلا بعد ظهور نافذة الموافقة."))
            addView(note("سجّل فتح القائمة مرة واحدة فقط؛ أي تكرار تحتاجه الدول والسيرفرات يتم داخل نسخة تشغيل مؤقتة، ولا يُضاف أو يُحفظ كخطوات داخل المسار."))
            addView(vpnCountrySelectStep)
            addView(note("إلغاء تفعيل هذه الخطوة يتخطى الدولة وكل السيرفرات التابعة لها أثناء التشغيل فقط؛ تظل محفوظة هنا بنفس الأسماء والترتيب ويمكن إعادة تفعيلها لاحقًا."))
            addView(vpnCountryName)
            addView(vpnCountryConnectedKeyword)
            addView(vpnCountryOnceForServers)
            addView(note("عند التفعيل تُختار الدولة مرة واحدة ثم تتغير السيرفرات فقط. عند إلغاء التحديد يعاد اختيار الدولة قبل كل سيرفر."))
            addView(vpnOpenStep)
            addView(vpnOpenOncePerEntry)
            addView(note("علّم نقرة Open الأصلية فقط. في التشغيل العادي يستخدمها المحرك داخليًا للفصل ثم إعادة الاتصال والتحقق من حالة VPN في أندرويد بعد كل سيرفر/دولة؛ لا يضيف نقرات أو خطوات إلى المسار. الاختبار السريع ينفذ Open بعد كل دولة وسيرفر ويتأكد من الاتصال الحقيقي دون قياس السرعة."))
            addView(note("فعّل العلامة على النقرة التي تختار الدولة داخل تطبيق VPN، حتى لو كانت نقرة بإحداثيات فقط. الاسم اختياري للتعريف بنتيجة الدولة."))
            addView(vpnServerSelectStep)
            addView(temporaryAdProtectionStep)
            addView(note("حدد هذه العلامة للخطوة التي تحتوي على إعلانات. يلزم ربطها بمحرك التبديل والاستعادة قبل ضمان التنفيذ التلقائي."))

            addView(vpnServerName)
            addView(fieldLabel("الدولة التابعة لهذا السيرفر (اكتبها بالعربي أو الإنجليزي)"))
            addView(vpnServerCountryName)
            addView(vpnServerConnectedKeyword)
            addView(note("فعّل علامة السيرفر على النقرة التي تختار خادمًا مثل USA 1 أو USA 2. سيعتبره التطبيق اختيار خروج مستقلًا ويفحصه مثل اختيار الدولة."))
            addView(note("أزل علامة الصح لتعطيل هذه الخطوة مؤقتًا؛ ستظل محفوظة ويمكن تفعيلها لاحقًا."))
            addView(waitForTarget)
            addView(fieldLabel("الخطوات الإضافية عند عدم ظهور الهدف"))
            addView(fallbackPicker)
            buildAlwaysSolutionButton(steps, index, step, savedName, fallbackSteps)?.let { addView(it) }
            addView(restartCycleAfterFallback)
            addView(note("هذه خطوات فرعية مرتبطة بهذه النقرة فقط؛ لا تدخل في مطابقة ترتيب المسار الأساسي، وتُنفذ فقط عند غياب الهدف."))
            addView(verifyAppExit)
            addView(note("هذا الفحص يخص هذه الخطوة فقط، وهو متوقف افتراضيًا. فعّله فقط عند خطوة فتح أيقونة التطبيق التي تريد التأكد بعدها أن التطبيق لم يعد إلى شاشة الأيقونة."))
            addView(note("عند فشل هذه الخطوة سيتوقف المسار لتحدد أنت بديلًا يدويًا. بعد تجربته وتأكيد نجاحه يُحفظ لهذه الخطوة فقط، دون تشغيل خطوات بديلة تلقائيًا."))
            addView(numberedFileByCycle)
            addView(fieldLabel("اسم ملف البداية بالرقم الكامل")); addView(numberedFirstName)
            addView(fieldLabel("اسم ملف النهاية بالرقم الكامل")); addView(numberedLastName)
            addView(note("اكتب الاسمين كما يظهران داخل مدير الملفات، مثل Report_001.txt و Report_1000.txt. سيحسب ClickNoor عدد التكرارات تلقائيًا، ويبحث عن ملف البداية حتى لو كان بعيدًا عن أول القائمة، ثم ينتقل بين الملفات حسب أرقامها."))
            addView(note("عند تفعيلها ينتظر ClickNoor ظهور الهدف تلقائيًا لهذه النقرة فقط دون تسجيل خطأ بسبب عدم ظهوره مؤقتًا. عند إلغاء العلامة يبقى السلوك المعتاد."))
            addView(note("يتعرّف ClickNoor تلقائيًا على الهدف إذا كان له اسم أو وصف واضح. إذا لم توجد هوية قابلة للتعرّف، يحفظ النقرة بالإحداثيات كما هي دون اختراع اسم."))
            val stepTapCount = step.optInt("tapCount", 1).coerceIn(1, 20)
            val stepHoldMs = step.optLong("longPressMs", 0L).coerceIn(0L, 60000L)
            val targetNameCaption = when {
                stepHoldMs > 0L && stepTapCount > 1 -> "اسم هدف الضغطات المتعددة المطوّلة"
                stepHoldMs > 0L -> "اسم هدف الضغط المطوّل"
                stepTapCount > 1 -> "اسم هدف النقرات المتعددة"
                else -> "اسم الزر أو العنصر"
            }
            addView(fieldLabel("$targetNameCaption (يمكنك تغييره بالكتابة)")); targetLabel.isEnabled = true; addView(targetLabel)
            addView(note("يمكنك مسح الاسم الملتقط وكتابة الاسم الصحيح بنفسك. ينطبق هذا الاسم على النقرة العادية والمتعددة والمطوّلة، ولا يغيّر عدد الضغطات أو مدتها أو إحداثياتها. الاسم المكتوب هو الذي سيستخدمه التعرف على الهدف عند تشغيل المسار؛ وللتنفيذ بالإحداثيات فقط فعّل منع الرصد."))
            addView(android.widget.Button(this@MainActivity).apply {
                animateButtonColors(this, cyan)
                text = "البدائل إذا فشلت هذه الخطوة"
                isAllCaps = false
                setOnClickListener {
                    if (saveTapEdits()) showExecutionModePicker(steps, index, savedName)
                }
            })
            addView(waitForCover)
            addView(captureNumericId)
            addView(coordinateOnly)
            addView(note("عند تفعيل منع الرصد، لن يبحث التطبيق عن الكلمة أو يحاول نقل النقرة إلى مكان العنصر؛ سينفّذ X وY المحفوظين مباشرة. يتوقف انتظار ظهور الكلمة/مرور الغطاء لهذه الخطوة."))
            addView(fieldLabel("نفّذ هذه النقرة فقط إذا ظهرت الكلمة أو العبارة التالية على الشاشة")); addView(skipWord)
            addView(note("إذا لم تظهر الكلمة، يتم تخطي النقرة وعدد الخطوات التالية المحدد."))
            addView(fieldLabel("لا تنفّذ هذه النقرة إذا ظهرت الكلمة أو العبارة التالية على الشاشة")); addView(skipPresentWord)
            addView(note("إذا ظهرت الكلمة، يتم تخطي النقرة وعدد الخطوات التالية المحدد."))
            addView(fieldLabel("عدد الخطوات التالية التي يتم تخطيها عند ظهور الكلمة الممنوعة")); addView(skipPresentFollowing)
            addView(android.widget.Button(this@MainActivity).apply {
                    animateButtonColors(this)
                text = "استبدال هذه الخطوة بحركة جديدة"
                textSize = 15f
                isAllCaps = false
                setOnClickListener {
                    showReplacementGesturePicker(steps, index, savedName)
                }
            })
            addView(android.widget.Button(this@MainActivity).apply {
                    animateButtonColors(this)
                text = "＋ إضافة خطوة بين الخطوات"
                textSize = 15f
                isAllCaps = false
                setOnClickListener { showInsertionGesturePicker(steps, index, savedName) }
            })
            addView(android.widget.Button(this@MainActivity).apply {
                    animateButtonColors(this, Color.rgb(178, 55, 77))
                text = "حذف هذه النقرة"
                textSize = 15f
                isAllCaps = false
                setTextColor(Color.WHITE)
                setOnClickListener {
                    ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this@MainActivity, android.R.style.Theme_Material_Dialog_Alert))
                        .setTitle("تأكيد حذف النقرة")
                        .setMessage("هل تريد حذف النقرة رقم ${index + 1}؟")
                        .setNegativeButton("إلغاء", null)
                        .setPositiveButton("حذف") { _, _ ->
                            val updated = JSONArray()
                            for (i in 0 until steps.length()) if (i != index) updated.put(steps.get(i))
                            saveEditedSteps(updated, savedName)
                            editDialogRef?.dismiss()
                            Toast.makeText(this@MainActivity, "تم حذف النقرة وإعادة ترقيم الخطوات", Toast.LENGTH_LONG).show()
                            render()
                        }.show()
                }
            })
        }
        val compactScroll = ScrollView(this).apply {
            isFillViewport = false
            clipToPadding = false
            setPadding(0, 0, 0, dp(4))
            setBackgroundColor(bg)
            form.setBackgroundColor(bg)
            addView(form, android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            layoutParams = android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                minOf(dp(620), (resources.displayMetrics.heightPixels * 0.78f).toInt())
            )
        }
        var allowUnmatchedLabelSave = false
        fun labelDoesNotMatchRecordedButton(): Boolean {
            if (coordinateOnly.isChecked) return false
            val entered = targetLabel.text.toString().trim()
            if (entered.isBlank()) return false
            val normalize: (String) -> String = { value ->
                value.lowercase(java.util.Locale.ROOT).replace(Regex("[\\s_\\-]+"), "")
            }
            val typed = normalize(entered)
            val recorded = listOf("text", "contentDescription", "viewIdResourceName", "viewId", "resourceId", "elementId")
                .map { normalize(step.optString(it).trim()) }
                .filter { it.isNotBlank() }
            if (recorded.isEmpty()) return false
            return recorded.none { it == typed || it.contains(typed) || typed.contains(it) }
        }
        val dialog = ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle("تعديل النقرة رقم " + (index + 1))
            .setView(compactScroll).setNegativeButton("إلغاء", null)
            .setPositiveButton("حفظ التعديل", null).create()
        editDialogRef = dialog
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!allowUnmatchedLabelSave && labelDoesNotMatchRecordedButton()) {
                    ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this@MainActivity, android.R.style.Theme_Material_Dialog_Alert))
                        .setTitle("تحقق من اسم الزر")
                        .setMessage("الاسم الذي كتبته لا يطابق اسم الزر أو النص المسجل لهذه النقرة. قد يكون هذا اسم تطبيق أو عنوانًا آخر وليس اسم الزر المطلوب. راجع الاسم، أو احفظ رغم التحذير إذا كنت متأكدًا.")
                        .setNegativeButton("الرجوع للتصحيح", null)
                        .setPositiveButton("حفظ رغم ذلك") { _, _ ->
                            allowUnmatchedLabelSave = true
                            if (!saveTapEdits()) return@setPositiveButton
                            Toast.makeText(this@MainActivity, "تم تعديل الخطوة رقم " + (index + 1), Toast.LENGTH_LONG).show()
                            render()
                            dialog.dismiss()
                        }.show()
                    return@setOnClickListener
                }
                if (!saveTapEdits()) return@setOnClickListener
                Toast.makeText(this@MainActivity, "تم تعديل الخطوة رقم " + (index + 1), Toast.LENGTH_LONG).show()
                render()
                dialog.dismiss()
            }
            val width = (resources.displayMetrics.widthPixels - dp(40)).coerceAtLeast(dp(260))
            dialog.window?.setBackgroundDrawable(backgroundDrawable("app_dialogs"))
            dialog.window?.setLayout(width, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()
        dialog.window?.setBackgroundDrawable(backgroundDrawable("app_dialogs"))
        attachImmediateStepAutoSave(compactScroll) { saveTapEdits() }
    }

    /**
     * Inserts a full deep copy immediately after the selected route step.
     * JSONObject serialization clones nested arrays/objects too, so edits to
     * either step remain independent (fallbacks, branches and all metadata).
     */
    private fun duplicateStepAfter(steps: JSONArray, index: Int, savedName: String?): JSONArray? {
        if (index !in 0 until steps.length()) return null
        return try {
            val original = steps.getJSONObject(index)
            val copy = JSONObject(original.toString())
            val updated = JSONArray()
            for (i in 0 until steps.length()) {
                updated.put(steps.get(i))
                if (i == index) updated.put(copy)
            }
            saveEditedSteps(updated, savedName)
            Toast.makeText(this, "تم تكرار الخطوة بكل إعداداتها كنسخة مستقلة بعد الخطوة الأصلية", Toast.LENGTH_LONG).show()
            updated
        } catch (e: Exception) {
            Toast.makeText(this, "تعذر تكرار الخطوة: " + (e.message ?: ""), Toast.LENGTH_LONG).show()
            null
        }
    }

    private fun openStepEditorAt(steps: JSONArray, index: Int, savedName: String?) {
        if (index !in 0 until steps.length()) return
        val step = steps.optJSONObject(index) ?: return
        if (step.optString("type") == "tap") editTapStep(steps, index, step, savedName)
        else editStepCondition(steps, index, step, savedName)
    }


    private fun buildAlwaysSolutionButton(
        steps: JSONArray, index: Int, step: JSONObject, savedName: String?, fallbackSteps: JSONArray
    ): android.widget.Button? {
        if (step.optString("type") == "word_search" || fallbackSteps.length() == 0) return null
        return android.widget.Button(this).apply {
            animateButtonColors(this, Color.rgb(35, 145, 125))
            isAllCaps = false
            text = if ((step.optJSONArray("alwaysApprovedFallbackSteps")?.length() ?: 0) > 0)
                "✓ تنفيذ هذا الحل دائمًا — تعديل النطاق"
            else "✓ تنفيذ هذا الحل دائمًا"
            setOnClickListener {
                val choices = arrayOf("هذه النقرة فقط", "هذه الخطوة بكل إجراءاتها وإعداداتها", "المسار كله — المواضع المطابقة فقط")
                val scopeGroup = RadioGroup(this@MainActivity).apply {
                    orientation = RadioGroup.VERTICAL
                    choices.forEachIndexed { pos, label ->
                        addView(RadioButton(this@MainActivity).apply {
                            id = View.generateViewId()
                            text = label
                            setTextColor(white)
                            tag = pos
                        })
                    }
                    check(getChildAt(1).id)
                }
                val content = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(18), dp(8), dp(18), dp(8))
                    addView(note("سيُحفظ الحل المحدد تلقائيًا بعد التأكيد، ولن يُستخدم إلا عند عدم ظهور الهدف الأصلي."))
                    addView(scopeGroup)
                    addView(note("نطاق المسار يطبّق الحل على الخطوات ذات هوية الهدف ونوع الإجراء المتطابقين فقط، ولا يغيّر خطوة البحث."))
                }
                ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this@MainActivity, android.R.style.Theme_Material_Dialog_Alert))
                    .setTitle("اعتماد الحل البديل دائمًا")
                    .setView(content)
                    .setNegativeButton("إلغاء", null)
                    .setPositiveButton("تأكيد وحفظ دائم") { _, _ ->
                        val checked = scopeGroup.findViewById<RadioButton>(scopeGroup.checkedRadioButtonId)
                        val scope = (checked?.tag as? Int ?: 1)
                        val identityLabel = listOf("targetLabel", "text", "contentDescription", "recognizedImageName", "imageLabel")
                            .map { step.optString(it).trim().lowercase(java.util.Locale.ROOT) }
                            .firstOrNull { it.isNotBlank() }.orEmpty()
                        val identityView = step.optString("viewIdResourceName").ifBlank { step.optString("viewId") }
                        if (scope == 2 && identityLabel.isBlank() && identityView.isBlank()) {
                            Toast.makeText(this@MainActivity, "لا يمكن اعتماد الحل للمسار دون اسم هدف أو معرّف عنصر ثابت لهذه الخطوة", Toast.LENGTH_LONG).show()
                            return@setPositiveButton
                        }
                        fun matches(candidate: JSONObject): Boolean {
                            if (candidate.optString("type") == "word_search") return false
                            if (candidate.optString("type") != step.optString("type")) return false
                            val candidateLabel = listOf("targetLabel", "text", "contentDescription", "recognizedImageName", "imageLabel")
                                .map { candidate.optString(it).trim().lowercase(java.util.Locale.ROOT) }
                                .firstOrNull { it.isNotBlank() }.orEmpty()
                            val candidateView = candidate.optString("viewIdResourceName").ifBlank { candidate.optString("viewId") }
                            return if (identityLabel.isNotBlank()) candidateLabel == identityLabel
                                else identityView.isNotBlank() && candidateView == identityView
                        }
                        val targets = if (scope == 2 && (identityLabel.isNotBlank() || identityView.isNotBlank()))
                            (0 until steps.length()).filter { it == index || matches(steps.optJSONObject(it) ?: JSONObject()) }
                        else listOf(index)
                        targets.forEach { targetIndex ->
                            val owner = steps.optJSONObject(targetIndex) ?: return@forEach
                            val approved = JSONArray()
                            for (branchIndex in 0 until fallbackSteps.length()) {
                                val extra = fallbackSteps.optJSONObject(branchIndex) ?: continue
                                val copy = JSONObject(extra.toString())
                                copy.put("_isAdditionalStep", true)
                                    .put("_stepRole", "additional")
                                    .put("_additionalStepKind", "approved_missing_target_solution")
                                    .put("_additionalStepOwnerIndex", targetIndex)
                                    .put("_additionalStepOrder", approved.length())
                                approved.put(copy)
                            }
                            owner.put("alwaysApprovedFallbackSteps", approved)
                                .put("fallbackEnabled", approved.length() > 0)
                                .put("alwaysApprovedFallbackScope", when (scope) { 0 -> "click"; 2 -> "route_matching"; else -> "step" })
                                .put("alwaysApprovedFallbackType", owner.optString("type"))
                                .put("alwaysApprovedFallbackSourceIndex", index)
                            steps.put(targetIndex, owner)
                        }
                        saveEditedSteps(steps, savedName)
                        Toast.makeText(this@MainActivity,
                            if (scope == 2) "تم اعتماد الحل دائمًا للمواضع المطابقة في المسار"
                            else if (scope == 0) "تم اعتماد الحل دائمًا لهذه النقرة"
                            else "تم اعتماد الحل دائمًا لهذه الخطوة بكل إجراءاتها",
                            Toast.LENGTH_LONG).show()
                    }.show()
            }
        }
    }

    private fun attachImmediateStepAutoSave(root: View, save: () -> Unit) {
        // Every editable control writes through the same route-save function as the Save button.
        // Listeners are attached only after the dialog is shown, so initial values are not treated as edits.
        fun attach(view: View) {
            when (view) {
                is EditText -> view.addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) = Unit
                    override fun afterTextChanged(editable: android.text.Editable?) { save() }
                })
                is CheckBox -> view.setOnCheckedChangeListener { _, _ -> save() }
                is RadioGroup -> view.setOnCheckedChangeListener { _, _ -> save() }
                is android.widget.Spinner -> view.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                    override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
                    override fun onItemSelected(parent: android.widget.AdapterView<*>?, selected: View?, position: Int, id: Long) { save() }
                }
            }
            if (view is android.view.ViewGroup) {
                for (i in 0 until view.childCount) attach(view.getChildAt(i))
            }
        }
        root.post { attach(root) }
    }

    private fun saveEditedSteps(steps: JSONArray, savedName: String?) {
        // Every confirmed edit writes the full route snapshot, including marker flags and names.
        for (ownerIndex in 0 until steps.length()) {
            val owner = steps.optJSONObject(ownerIndex) ?: continue
            for ((key, kind) in listOf(
                "fallbackSteps" to "missing_target_fallback",
                "searchBranchFound" to "search_found",
                "searchBranchMissing" to "search_missing"
            )) {
                val branch = owner.optJSONArray(key) ?: continue
                for (branchIndex in 0 until branch.length()) {
                    val extra = branch.optJSONObject(branchIndex) ?: continue
                    extra.put("_isAdditionalStep", true).put("_stepRole", "additional")
                        .put("_additionalStepKind", kind).put("_additionalStepOwnerIndex", ownerIndex)
                        .put("_additionalStepOrder", branchIndex)
                    branch.put(branchIndex, extra)
                }
                owner.put(key, branch)
            }
            steps.put(ownerIndex, owner)
        }
        refreshConditionalOnlyFlags(steps)
        val snapshot = steps.toString()
        val now = System.currentTimeMillis()
        val all = readLibrary()
        val activeName = savedName?.takeIf { it.isNotBlank() }
            ?: learning.getString("activeSavedPath", "").orEmpty().trim()
        val persistedName = activeName.takeIf { it.isNotBlank() && all.has(it) }
        if (persistedName != null) {
            all.put(persistedName, steps)
            library.edit().putString("paths", all.toString()).apply()
            editingSavedPath = persistedName
        }
        val editor = learning.edit().putString("steps", snapshot).putInt("stepCount", steps.length())
            .putString("lastAutoSavedRouteSnapshot", snapshot)
            .putLong("lastAutoSavedRouteAt", now)
        if (persistedName != null) editor.putString("activeSavedPath", persistedName)
        editor.apply()
    }

    private fun showMoveStepDialog(steps: JSONArray, index: Int, savedName: String?) {
        if (index !in 0 until steps.length()) return
        val destination = editField((index + 1).toString(), InputType.TYPE_CLASS_NUMBER).apply {
            hint = "رقم المكان الجديد من 1 إلى ${steps.length()}"
            selectAll()
        }
        val dialog = ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("نقل الخطوة رقم ${index + 1}")
            .setMessage("اكتب رقم الموضع الجديد الذي تريد نقل هذه الخطوة إليه.")
            .setView(destination)
            .setNegativeButton("إلغاء", null)
            .setPositiveButton("نقل", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val target = destination.text.toString().toIntOrNull()
                if (target == null || target !in 1..steps.length()) {
                    Toast.makeText(this, "اكتب رقمًا بين 1 و${steps.length()}", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val items = (0 until steps.length()).map { steps.get(it) }.toMutableList()
                val moved = items.removeAt(index)
                items.add((target - 1).coerceIn(0, items.size), moved)
                val reordered = JSONArray()
                items.forEach { reordered.put(it) }
                saveEditedSteps(reordered, savedName)
                dialog.dismiss()
                Toast.makeText(this, "تم نقل الخطوة إلى الرقم $target", Toast.LENGTH_SHORT).show()
                openStepEditorAt(reordered, target - 1, savedName)
            }
        }
        dialog.show()
    }

    private fun showInsertionGesturePicker(steps: JSONArray, index: Int, savedName: String?) {
        val options = arrayOf("نقرة عادية", "ضغطة مطولة", "سحب أو تمرير", "بحث عن كلمة")
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle("إضافة خطوة بعد الخطوة رقم " + (index + 1))
            .setItems(options) { _, choice ->
                learning.edit()
                    .putString("steps", steps.toString())
                    .putInt("stepCount", steps.length())
                    .putInt("replaceStepIndex", -1)
                    .putInt("insertStepIndex", index + 1)
                    .putString("replaceSavedPath", savedName ?: "")
                    .putBoolean("pendingReplacement", true)
                    .putString("pendingReplacementGesture", when (choice) {
                        1 -> "long"
                        2 -> "swipe"
                        else -> "tap"
                    }).apply()
                val intent = Intent(ClickAccessibilityService.AI_SELECT_TAP).setPackage(packageName)
                    .putExtra("prompt", when (choice) {
                        1 -> "المس الشاشة مطولًا لتسجيل الخطوة الجديدة"
                        2 -> "اسحب إصبعك لتسجيل خطوة السحب الجديدة"
                        else -> "المس الشاشة لتحديد موضع الخطوة الجديدة"
                    })
                    .putExtra("longPress", choice == 1)
                    .putExtra("replacement", true)
                sendBroadcast(intent)
                Toast.makeText(this, "حدد الخطوة الجديدة؛ ستُدرج بعد الخطوة الحالية دون استبدالها", Toast.LENGTH_LONG).show()
            }.setNegativeButton("إلغاء", null).show()
    }

    private fun showReplacementGesturePicker(steps: JSONArray, index: Int, savedName: String?) {
        val options = arrayOf("نقرة عادية", "ضغطة مطولة", "سحب أو تمرير")
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle("اختر نوع الخطوة الجديدة")
            .setItems(options) { _, choice ->
                learning.edit()
                    .putString("steps", steps.toString())
                    .putInt("stepCount", steps.length())
                    .putInt("replaceStepIndex", index)
                    .putInt("insertStepIndex", -1)
                    .putString("replaceSavedPath", savedName ?: "")
                    .putString("pendingReplacementGesture", when (choice) {
                        1 -> "long"
                        2 -> "swipe"
                        else -> "tap"
                    }).apply()
                val intent = Intent(ClickAccessibilityService.AI_SELECT_TAP).setPackage(packageName)
                    .putExtra("prompt", when (choice) {
                        1 -> "المس الشاشة مطولًا لتسجيل الخطوة البديلة"
                        2 -> "اسحب إصبعك على الشاشة لتسجيل مسار السحب البديل"
                        else -> "المس الشاشة لتحديد النقرة البديلة"
                    })
                    .putExtra("longPress", choice == 1)
                    .putExtra("replacement", true)
                sendBroadcast(intent)
                Toast.makeText(this, "حدد الحركة الجديدة على الشاشة؛ سيتم استبدال الخطوة القديمة في نفس مكانها", Toast.LENGTH_LONG).show()
            }.setNegativeButton("إلغاء", null).show()
    }

    // Manual alternatives are captured only from the selected step's editor, never from a failure popup.
    private fun showExecutionModePicker(steps: JSONArray, index: Int, savedName: String?) {
        if (index !in 0 until steps.length()) return
        val step = steps.optJSONObject(index) ?: return
        val labels = mutableListOf(
            "التعرف الذكي على العنصر + تجربة طرق النقر الاحتياطية تلقائيًا",
            "التنفيذ بالإحداثيات المسجلة دون إعادة تسجيل"
        )
        val modes = mutableListOf("smart", "coordinates")
        if (step.optJSONObject("manualAlternative") != null) {
            labels.add("استخدام البديل اليدوي المحفوظ مسبقًا")
            modes.add("manual")
        }
        val current = step.optString("executionMode", "smart")
        val selected = modes.indexOf(current).coerceAtLeast(0)
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("تغيير طريقة تنفيذ الخطوة " + (index + 1))
            .setMessage("يمكنك التبديل بين التعرف على العنصر وتجربة طرق النقر الاحتياطية تلقائيًا، أو استخدام الإحداثيات المسجلة، أو البديل اليدوي المحفوظ إن وجد. لن تحتاج لإعادة تسجيل النقرة، ولن يتغير عدد الضغطات أو مدتها أو موضعها الأصلي.")
            .setSingleChoiceItems(labels.toTypedArray(), selected) { dialog, which ->
                step.put("executionMode", modes[which])
                if (modes[which] == "coordinates") {
                    step.put("coordinateOnly", true).put("monitor", false)
                } else if (modes[which] == "smart") {
                    step.put("coordinateOnly", false).put("monitor", true)
                }
                saveEditedSteps(steps, savedName)
                if (learning.getBoolean("manualAlternativePending", false)) {
                    sendBroadcast(Intent(ClickAccessibilityService.AI_RESUME).setPackage(packageName))
                }
                Toast.makeText(this, "تم تغيير طريقة تنفيذ الخطوة. سيُعاد المسار من نفس الخطوة.", Toast.LENGTH_LONG).show()
                dialog.dismiss()
            }
            .setNegativeButton("إلغاء", null).show()
    }


    private fun pickExistingSearchBranchSteps(steps: JSONArray, index: Int, savedName: String?, branch: String) {
        if (index !in 0 until steps.length() || branch !in setOf("found", "missing")) return
        val owner = steps.optJSONObject(index) ?: return
        val key = if (branch == "found") "searchBranchFound" else "searchBranchMissing"
        val existing = owner.optJSONArray(key) ?: JSONArray()
        val candidates = (0 until steps.length()).filter { it != index && !steps.optJSONObject(it).let { item -> item?.optBoolean("conditionalOnly", false) == true && item.optInt("_conditionalOwnerIndex", -1) == index } }
        val labels = candidates.map { sourceIndex ->
            val candidate = steps.optJSONObject(sourceIndex) ?: JSONObject()
            val label = listOf("targetLabel", "text", "contentDescription", "recognizedImageName", "imageLabel")
                .map { candidate.optString(it).trim() }.firstOrNull { it.isNotBlank() }
                ?: candidate.optString("type", "خطوة")
            "الخطوة " + (sourceIndex + 1) + ": " + label
        }
        val selected = BooleanArray(candidates.size) { pos ->
            (0 until existing.length()).any { existing.optJSONObject(it)?.optInt("_sourceStepIndex", -1) == candidates[pos] }
        }
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle(if (branch == "found") "اختيار خطوات موجودة عند ظهور الهدف" else "اختيار خطوات موجودة عند عدم ظهور الهدف")
            .setMultiChoiceItems(labels.toTypedArray(), selected) { _, which, checked -> selected[which] = checked }
            .setNegativeButton("إلغاء", null)
            .setPositiveButton("حفظ الاختيار") { _, _ ->
                val otherKey = if (branch == "found") "searchBranchMissing" else "searchBranchFound"
                val other = owner.optJSONArray(otherKey) ?: JSONArray()
                val chosen = JSONArray()
                candidates.forEachIndexed { pos, sourceIndex ->
                    if (selected[pos]) {
                        val original = steps.optJSONObject(sourceIndex) ?: JSONObject()
                        val copy = JSONObject(original.toString())
                        copy.put("_sourceStepIndex", sourceIndex)
                        copy.put("conditionalOnly", true)
                        copy.put("_conditionalOwnerIndex", index)
                        copy.put("_conditionalBranch", branch)
                        chosen.put(copy)
                        original.put("conditionalOnly", true).put("_conditionalOwnerIndex", index)
                        steps.put(sourceIndex, original)
                    }
                }
                // Keep a step conditional if another search branch still references it.
                for (oldPos in 0 until existing.length()) {
                    val oldIndex = existing.optJSONObject(oldPos)?.optInt("_sourceStepIndex", -1) ?: -1
                    val stillUsed = (0 until other.length()).any { other.optJSONObject(it)?.optInt("_sourceStepIndex", -1) == oldIndex } ||
                        (0 until chosen.length()).any { chosen.optJSONObject(it)?.optInt("_sourceStepIndex", -1) == oldIndex }
                    if (!stillUsed && oldIndex in 0 until steps.length()) {
                        val old = steps.optJSONObject(oldIndex)
                        if (old?.optInt("_conditionalOwnerIndex", -1) == index) {
                            old.remove("conditionalOnly"); old.remove("_conditionalOwnerIndex")
                            steps.put(oldIndex, old)
                        }
                    }
                }
                owner.put(key, chosen)
                steps.put(index, owner)
                refreshConditionalOnlyFlags(steps)
                saveEditedSteps(steps, savedName)
                Toast.makeText(this, "تم ربط " + chosen.length() + " خطوة بالفرع الشرطي فقط", Toast.LENGTH_LONG).show()
            }.show()
    }



    private fun refreshConditionalOnlyFlags(steps: JSONArray) {
        val referenced = mutableSetOf<Int>()
        for (ownerIndex in 0 until steps.length()) {
            val owner = steps.optJSONObject(ownerIndex) ?: continue
            for (key in listOf("fallbackSteps", "searchBranchFound", "searchBranchMissing")) {
                val branch = owner.optJSONArray(key) ?: continue
                for (i in 0 until branch.length()) {
                    val source = branch.optJSONObject(i)?.optInt("_sourceStepIndex", -1) ?: -1
                    if (source in 0 until steps.length() && source != ownerIndex) referenced.add(source)
                }
            }
        }
        for (i in 0 until steps.length()) {
            val item = steps.optJSONObject(i) ?: continue
            if (i in referenced) {
                item.put("conditionalOnly", true).put("_isAdditionalStep", true).put("_stepRole", "additional")
                for (ownerIndex in 0 until steps.length()) {
                    val owner = steps.optJSONObject(ownerIndex) ?: continue
                    for ((key, kind) in listOf("fallbackSteps" to "missing_target_fallback", "searchBranchFound" to "search_found", "searchBranchMissing" to "search_missing")) {
                        val branch = owner.optJSONArray(key) ?: continue
                        for (branchIndex in 0 until branch.length()) {
                            val extra = branch.optJSONObject(branchIndex) ?: continue
                            if (extra.optInt("_sourceStepIndex", -1) == i) {
                                item.put("_conditionalOwnerIndex", ownerIndex)
                                    .put("_conditionalBranch", kind)
                                    .put("_additionalStepKind", kind)
                                    .put("_additionalStepOwnerIndex", ownerIndex)
                                extra.put("_isAdditionalStep", true).put("_stepRole", "additional")
                                    .put("_additionalStepKind", kind).put("_additionalStepOwnerIndex", ownerIndex)
                                    .put("_additionalStepOrder", branchIndex)
                                branch.put(branchIndex, extra)
                            }
                        }
                    }
                }
            } else if (!item.optBoolean("_isAdditionalStep", false)) {
                item.remove("conditionalOnly")
                item.remove("_conditionalOwnerIndex")
                item.remove("_conditionalBranch")
                item.put("_isAdditionalStep", false).put("_stepRole", "primary")
            }
            steps.put(i, item)
        }
    }

    private fun pickExistingFallbackSteps(steps: JSONArray, index: Int, savedName: String?, onSaved: (JSONArray) -> Unit) {
        if (index !in 0 until steps.length()) return
        val owner = steps.optJSONObject(index) ?: return
        val existing = owner.optJSONArray("fallbackSteps") ?: JSONArray()
        val currentlySelected = (0 until existing.length()).mapNotNull { existing.optJSONObject(it)?.optInt("_sourceStepIndex", -1) }.toSet()
        val candidates = (0 until steps.length()).filter { candidateIndex ->
            candidateIndex != index &&
                steps.optJSONObject(candidateIndex)?.optString("type") != "word_search" &&
                (steps.optJSONObject(candidateIndex)?.optBoolean("conditionalOnly", false) != true || candidateIndex in currentlySelected)
        }
        val labels = candidates.map { sourceIndex ->
            val candidate = steps.optJSONObject(sourceIndex) ?: JSONObject()
            val label = listOf("targetLabel", "text", "contentDescription", "recognizedImageName", "imageLabel")
                .map { candidate.optString(it).trim() }.firstOrNull { it.isNotBlank() }
                ?: candidate.optString("type", "خطوة")
            "الخطوة " + (sourceIndex + 1) + ": " + label
        }
        val selected = BooleanArray(candidates.size) { pos ->
            (0 until existing.length()).any { existing.optJSONObject(it)?.optInt("_sourceStepIndex", -1) == candidates[pos] }
        }
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("خطوات إضافية عند عدم ظهور الهدف")
            .setMultiChoiceItems(labels.toTypedArray(), selected) { _, which, checked -> selected[which] = checked }
            .setNegativeButton("إلغاء", null)
            .setPositiveButton("حفظ الخطوات") { _, _ ->
                val chosen = JSONArray()
                candidates.forEachIndexed { pos, sourceIndex ->
                    if (selected[pos]) {
                        val original = steps.optJSONObject(sourceIndex) ?: JSONObject()
                        val copy = JSONObject(original.toString()).put("_sourceStepIndex", sourceIndex)
                            .put("_isAdditionalStep", true).put("_stepRole", "additional")
                            .put("_additionalStepKind", "missing_target_fallback")
                            .put("_additionalStepOwnerIndex", index).put("_additionalStepOrder", chosen.length())
                        chosen.put(copy)
                        original.put("conditionalOnly", true).put("_isAdditionalStep", true)
                            .put("_stepRole", "additional").put("_conditionalOwnerIndex", index)
                            .put("_conditionalBranch", "missing_target_fallback")
                            .put("_additionalStepKind", "missing_target_fallback")
                            .put("_additionalStepOwnerIndex", index)
                        steps.put(sourceIndex, original)
                    }
                }
                for (oldPos in 0 until existing.length()) {
                    val oldIndex = existing.optJSONObject(oldPos)?.optInt("_sourceStepIndex", -1) ?: -1
                    if (oldIndex in 0 until steps.length() &&
                        (0 until chosen.length()).none { chosen.optJSONObject(it)?.optInt("_sourceStepIndex", -1) == oldIndex }) {
                        val old = steps.optJSONObject(oldIndex)
                        if (old?.optInt("_conditionalOwnerIndex", -1) == index) {
                            old.remove("conditionalOnly"); old.remove("_conditionalOwnerIndex")
                            steps.put(oldIndex, old)
                        }
                    }
                }
                onSaved(chosen)
                refreshConditionalOnlyFlags(steps)
                saveEditedSteps(steps, savedName)
                Toast.makeText(this, "تم ربط " + chosen.length() + " خطوة بالبدائل لهذه الخطوة فقط", Toast.LENGTH_LONG).show()
            }.show()
    }

    private fun startSearchBranchCapture(steps: JSONArray, index: Int, savedName: String?, branch: String) {
        if (index !in 0 until steps.length()) return
        val prefs = learning.edit()
            .putString("steps", steps.toString())
            .putInt("stepCount", steps.length())
            .putInt("searchBranchCaptureIndex", index)
            .putString("searchBranchCaptureMode", branch)
            .putInt("replaceStepIndex", -1)
            .putInt("insertStepIndex", -1)
            .putString("replaceSavedPath", savedName ?: "")
            .putBoolean("pendingReplacement", false)
            .putBoolean("pendingManualSwipe", false)
        prefs.apply()
        val choices = arrayOf("نقرة عادية", "ضغطة مطولة", "سحب أو تمرير")
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle(if (branch == "found") "إضافة خطوة عند ظهور الهدف" else "إضافة خطوة عند عدم ظهور الهدف")
            .setItems(choices) { _, choice ->
                learning.edit().putBoolean("pendingLongPress", choice == 1)
                    .putBoolean("pendingManualSwipe", choice == 2)
                    .putString("pendingReplacementGesture", when (choice) { 1 -> "long"; 2 -> "swipe"; else -> "tap" })
                    .putInt("pendingMultiTapCount", 1).putLong("pendingMultiTapIntervalMs", 1000L).apply()
                sendBroadcast(Intent(ClickAccessibilityService.AI_SELECT_TAP).setPackage(packageName)
                    .putExtra("prompt", when (choice) {
                        1 -> "المس مطولًا لتسجيل خطوة الفرع الشرطي"
                        2 -> "اسحب لتسجيل خطوة الفرع الشرطي"
                        else -> "المس لتسجيل خطوة الفرع الشرطي"
                    }).putExtra("longPress", choice == 1))
                Toast.makeText(this, "سجّل الآن خطوة الفرع الشرطي. لن تُضاف إلى المسار الأساسي.", Toast.LENGTH_LONG).show()
            }.setNegativeButton("إلغاء", null).show()
    }

    private fun editStepCondition(steps: JSONArray, index: Int, step: JSONObject, savedName: String?) {
        val preDelayEditor = buildPreDelayEditor(step)
        val preDelaySeconds = preDelayEditor.second
        val repeatStepCount = editField(step.optInt("repeatStepCount", 1).coerceIn(1,100).toString(), InputType.TYPE_CLASS_NUMBER).apply { hint = "1 = مرة واحدة، حتى 100 مرة" }
        val word = editField(step.optString("skipIfWordMissing"), InputType.TYPE_CLASS_TEXT)
        word.hint = "مثال: متابعة"
        val skipPresentWord = editField(step.optString("skipIfWordPresent"), InputType.TYPE_CLASS_TEXT)
        skipPresentWord.hint = "مثال: متصل"
        val skipPresentFollowing = editField(step.optInt("skipIfWordPresentFollowingCount", 0).toString(), InputType.TYPE_CLASS_NUMBER)
        skipPresentFollowing.hint = "0 = تخطي هذه الخطوة فقط"
        val searchWord = editField(step.optString("searchWord"), InputType.TYPE_CLASS_TEXT).apply {
            hint = "اكتب الكلمة أو اسم العنصر أو معرّف الزر"
        }
        val searchMode = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
            val wordId = View.generateViewId()
            val elementId = View.generateViewId()
            tag = Pair(wordId, elementId)
            addView(RadioButton(this@MainActivity).apply { id = wordId; text = "البحث عن كلمة أو عبارة ظاهرة"; setTextColor(white) })
            addView(RadioButton(this@MainActivity).apply { id = elementId; text = "البحث عن عنصر أو زر بالاسم/الوصف/المعرّف"; setTextColor(white) })
            check(if (step.optString("searchMode", "word") == "element") elementId else wordId)
        }
        val searchStopMode = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
            val foundId = View.generateViewId()
            val missingId = View.generateViewId()
            val neverId = View.generateViewId()
            tag = listOf(foundId, missingId, neverId)
            addView(RadioButton(this@MainActivity).apply {
                id = foundId
                text = "أوقف المسار إذا ظهرت الكلمة"
                setTextColor(white)
            })
            addView(RadioButton(this@MainActivity).apply {
                id = missingId
                text = "أوقف المسار إذا لم تظهر الكلمة"
                setTextColor(white)
            })
            addView(RadioButton(this@MainActivity).apply {
                id = neverId
                text = "إلغاء الشرطين — أكمل المسار سواء ظهرت أم لا"
                setTextColor(white)
            })
            val mode = step.optString("searchStopMode").ifBlank {
                if (step.optBoolean("stopWhenFound", true)) "found" else "missing"
            }
            check(when (mode) {
                "missing" -> missingId
                "never" -> neverId
                else -> foundId
            })
        }
        val skipFollowing = editField(step.optInt("skipFollowingCount", 0).toString(), InputType.TYPE_CLASS_NUMBER)
        skipFollowing.hint = "0 = تخطي هذه الخطوة فقط"
        val stepEnabled = CheckBox(this).apply {
            text = "✓ تفعيل هذه الخطوة عند تشغيل المسار"
            setTextColor(white)
            isChecked = step.optBoolean("enabled", true)
        }
        val vpnServerMenuStep = CheckBox(this).apply {
            text = "☰ هذه الخطوة تفتح قائمة دول وسيرفرات VPN"
            setTextColor(white)
            isChecked = step.optBoolean("vpnServerMenuStep", false)
        }
        val androidPermissionStep = CheckBox(this).apply {
            text = "🔐 هذه خطوة مستقلة للتعامل مع إذن Android"
            setTextColor(white)
            isChecked = step.optBoolean("androidPermissionStep", false)
        }
        val vpnCountrySelectStep = CheckBox(this).apply {
            text = "🌐 هذه الخطوة تختار دولة VPN"
            setTextColor(white)
            isChecked = step.optBoolean("vpnCountrySelectStep", false)
        }
        val vpnCountryName = editField(step.optString("vpnCountryName"), InputType.TYPE_CLASS_TEXT).apply {
            hint = "اسم الدولة اختياري — مثال: Germany"
        }
        val vpnCountryOnceForServers = CheckBox(this).apply {
            text = "✓ اختر الدولة مرة واحدة فقط عند وجود عدة سيرفرات"
            setTextColor(white)
            isChecked = step.optBoolean("vpnCountryOnceForServers", true)
        }
        val vpnOpenStep = CheckBox(this).apply {
            text = "▶ هذه خطوة Open/تشغيل اتصال VPN"
            setTextColor(white)
            isChecked = step.optBoolean("vpnOpenStep", false)
        }
        val vpnOpenOncePerEntry = CheckBox(this).apply {
            text = "↪ نفّذ Open مرة عند دخول تطبيق VPN فقط"
            setTextColor(white)
            isChecked = step.optBoolean("vpnOpenOncePerEntry", true)
        }
        val vpnServerSelectStep = CheckBox(this).apply {
            text = "🖧 هذه الخطوة تختار سيرفر VPN"
            setTextColor(white)
            isChecked = step.optBoolean("vpnServerSelectStep", false)
        }
        val temporaryAdProtectionStep = CheckBox(this).apply {
            text = "🛡️ فعّل الحجب المدمج مؤقتًا أثناء هذه الخطوة الإعلانية"
            setTextColor(white)
            isChecked = step.optBoolean("temporaryAdProtectionStep", false)
        }
        val vpnServerName = editField(step.optString("vpnServerName"), InputType.TYPE_CLASS_TEXT).apply {
            hint = "اسم السيرفر اختياري — مثال: USA 2"
        }
        val vpnServerCountryName = editField(step.optString("vpnServerCountryName"), InputType.TYPE_CLASS_TEXT).apply {
            hint = "الدولة التابعة لهذا السيرفر — عربي أو English"
        }
        val waitForTarget = CheckBox(this).apply {
            text = "انتظر ظهور الهدف لهذه الخطوة إذا لم يظهر"
            setTextColor(white)
            isChecked = step.optBoolean("waitForTarget", false)
        }
        var fallbackSteps = step.optJSONArray("fallbackSteps") ?: JSONArray()
        val restartCycleAfterFallback = CheckBox(this).apply {
            text = "إذا نجحت الخطوات الإضافية، أعد نفس التكرار من أوله"
            setTextColor(white)
            isChecked = step.optBoolean("fallbackRestartCycleOnSuccess", false)
        }
        val pasteSource = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
            val savedId = View.generateViewId()
            val clipboardId = View.generateViewId()
            tag = Pair(savedId, clipboardId)
            addView(RadioButton(this@MainActivity).apply {
                id = savedId
                text = "النص المحفوظ داخل المسار"
                setTextColor(white)
            })
            addView(RadioButton(this@MainActivity).apply {
                id = clipboardId
                text = "حافظة الهاتف وقت التنفيذ"
                setTextColor(white)
            })
            check(if (step.optString("pasteMode", "saved") == "phone_clipboard") clipboardId else savedId)
        }
        var conditionDialogRef: AlertDialog? = null
        val saveCondition: () -> Unit = {
            step.put("preDelayMs", ((preDelaySeconds.text.toString().toDoubleOrNull() ?: 0.0) * 1000.0).toLong().coerceIn(0L, 120000L))
                .put("preDelayStep", when ((preDelayEditor.first.tag as Spinner).selectedItemPosition) { 2 -> 2; 3 -> 5; else -> 1 })
                    .put("preDelayIncrementMs", listOf(100, 1000, 2000, 5000)[(preDelayEditor.first.tag as Spinner).selectedItemPosition.coerceIn(0, 3)])
                .put("enabled", stepEnabled.isChecked)
                .put("vpnServerMenuStep", vpnServerMenuStep.isChecked)
                .put("androidPermissionStep", androidPermissionStep.isChecked)
                .put("vpnCountrySelectStep", vpnCountrySelectStep.isChecked)
                .put("vpnCountryOnceForServers", vpnCountryOnceForServers.isChecked)
                .put("vpnOpenStep", vpnOpenStep.isChecked)
                .put("vpnOpenOncePerEntry", vpnOpenOncePerEntry.isChecked)
                .put("vpnServerSelectStep", vpnServerSelectStep.isChecked)
                .put("vpnServerName", if (vpnServerSelectStep.isChecked) vpnServerName.text.toString().trim() else "")
                    .put("vpnServerCountryName", if (vpnServerSelectStep.isChecked) vpnServerCountryName.text.toString().trim() else "")
                .apply { if (optString("type") != "word_search") put("temporaryAdProtectionStep", temporaryAdProtectionStep.isChecked) }
                .put("vpnCountryName", if (vpnCountrySelectStep.isChecked) vpnCountryName.text.toString().trim() else if (vpnServerSelectStep.isChecked) vpnServerCountryName.text.toString().trim() else "")
                .apply { if(optString("type")=="paste") put("pasteMode", if(pasteSource.checkedRadioButtonId==(pasteSource.tag as Pair<*,*>).second) "phone_clipboard" else "saved") }
                .put("waitForTarget", waitForTarget.isChecked)
                .put("fallbackEnabled", fallbackSteps.length() > 0)
                .put("fallbackSteps", fallbackSteps)
                .put("fallbackRestartCycleOnSuccess", restartCycleAfterFallback.isChecked)
                .put("skipIfWordMissing", word.text.toString().trim())
                .put("skipIfWordPresent", skipPresentWord.text.toString().trim())
                .put("skipIfWordPresentFollowingCount", parseNumber(skipPresentFollowing.text.toString(), 0).coerceIn(0, 100))
                .put("searchWord", searchWord.text.toString().trim())
                .put("searchMode", if (searchMode.checkedRadioButtonId == (searchMode.tag as Pair<*, *>).second) "element" else "word")
                .put("searchStopMode", when (searchStopMode.checkedRadioButtonId) {
                    (searchStopMode.tag as List<*>)[1] as Int -> "missing"
                    (searchStopMode.tag as List<*>)[2] as Int -> "never"
                    else -> "found"
                })
                .put("stopWhenFound", searchStopMode.checkedRadioButtonId == (searchStopMode.tag as List<*>)[0])
                .put("autoScrollSearch", true)
                .put("skipFollowingCount", parseNumber(skipFollowing.text.toString(), 0).coerceIn(0, 100))
            step.remove("skipIfWordPresent2")
            if (step.optString("type") != "word_search") {
                step.put("repeatStepCount", (repeatStepCount.text.toString().toIntOrNull() ?: 1).coerceIn(1, 100))
            }
            steps.put(index, step)
            saveEditedSteps(steps, savedName)
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(android.widget.Button(this@MainActivity).apply {
                    animateButtonColors(this)
                    text = "← الخطوة السابقة"; isAllCaps = false
                    layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f)
                    isEnabled = index > 0
                    setOnClickListener {
                        saveCondition()
                        conditionDialogRef?.dismiss()
                        openStepEditorAt(steps, index - 1, savedName)
                    }
                })
                addView(android.widget.Button(this@MainActivity).apply {
                    animateButtonColors(this)
                    text = "الخطوة التالية →"; isAllCaps = false
                    layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f)
                    isEnabled = index < steps.length() - 1
                    setOnClickListener {
                        saveCondition()
                        conditionDialogRef?.dismiss()
                        openStepEditorAt(steps, index + 1, savedName)
                    }
                })
            })
            addView(android.widget.Button(this@MainActivity).apply {
                animateButtonColors(this, cyan)
                text = "نقل هذه الخطوة إلى رقم آخر"; isAllCaps = false
                setOnClickListener {
                    saveCondition()
                    conditionDialogRef?.dismiss()
                    showMoveStepDialog(steps, index, savedName)
                }
            })
            addView(android.widget.Button(this@MainActivity).apply {
                animateButtonColors(this, Color.rgb(38, 150, 112))
                text = "⧉ تكرار الخطوة كاملة مرة إضافية"; isAllCaps = false
                setOnClickListener {
                    saveCondition()
                    val duplicated = duplicateStepAfter(steps, index, savedName)
                    if (duplicated != null) {
                        conditionDialogRef?.dismiss()
                        openStepEditorAt(duplicated, index + 1, savedName)
                    }
                }
            })
            addView(android.widget.Button(this@MainActivity).apply {
                    animateButtonColors(this, Color.rgb(190, 48, 76))
                text = "حذف هذه الخطوة"
                textSize = 15f
                isAllCaps = false
                setTextColor(Color.WHITE)
                setOnClickListener {
                    ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this@MainActivity, android.R.style.Theme_Material_Dialog_Alert))
                        .setTitle("تأكيد حذف الخطوة")
                        .setMessage("هل تريد حذف الخطوة رقم ${index + 1}؟")
                        .setNegativeButton("إلغاء", null)
                        .setPositiveButton("حذف") { _, _ ->
                            val updated = JSONArray()
                            for (i in 0 until steps.length()) if (i != index) updated.put(steps.get(i))
                            saveEditedSteps(updated, savedName)
                            conditionDialogRef?.dismiss()
                            Toast.makeText(this@MainActivity, "تم حذف الخطوة وإعادة ترقيم المسار", Toast.LENGTH_LONG).show()
                            render()
                        }.show()
                }
            })
            addView(preDelayEditor.first)
            if (step.optString("type") != "word_search") {
                addView(fieldLabel("عدد مرات تكرار هذه الخطوة كاملة"))
                addView(repeatStepCount)
                addView(repeatIncrementButton("＋ كرر الخطوة كاملة مرة إضافية", repeatStepCount, 100))
            }
            addView(stepEnabled)
            addView(vpnServerMenuStep)
            addView(androidPermissionStep)
            addView(note("سجّل نقرة الموافقة الفعلية على نافذة Android ثم علّم هذه الخطوة؛ سيعيد ClickNoor تنفيذ اللمسة المسجلة في موضعها داخل المسار. لا تُنفّذ اللمسة إلا بعد ظهور نافذة الموافقة."))
            addView(note("سجّل فتح القائمة مرة واحدة فقط؛ أي تكرار تحتاجه الدول والسيرفرات يتم داخل نسخة تشغيل مؤقتة، ولا يُضاف أو يُحفظ كخطوات داخل المسار."))
            addView(vpnCountrySelectStep)
            addView(note("إلغاء تفعيل هذه الخطوة يتخطى الدولة وكل السيرفرات التابعة لها أثناء التشغيل فقط؛ تظل محفوظة هنا بنفس الأسماء والترتيب ويمكن إعادة تفعيلها لاحقًا."))
            addView(vpnCountryName)
            addView(vpnCountryOnceForServers)
            addView(note("عند التفعيل تُختار الدولة مرة واحدة ثم تتغير السيرفرات فقط. عند إلغاء التحديد يعاد اختيار الدولة قبل كل سيرفر."))
            addView(vpnOpenStep)
            addView(vpnOpenOncePerEntry)
            addView(note("علّم نقرة Open الأصلية فقط. في التشغيل العادي يستخدمها المحرك داخليًا للفصل ثم إعادة الاتصال والتحقق من حالة VPN في أندرويد بعد كل سيرفر/دولة؛ لا يضيف نقرات أو خطوات إلى المسار. الاختبار السريع ينفذ Open بعد كل دولة وسيرفر ويتأكد من الاتصال الحقيقي دون قياس السرعة."))
            addView(note("فعّل العلامة على الخطوة التي تختار الدولة داخل تطبيق VPN، حتى لو كانت بإحداثيات فقط. الاسم اختياري."))
            addView(vpnServerSelectStep)
            addView(vpnServerName)
            addView(fieldLabel("الدولة التابعة لهذا السيرفر (اكتبها بالعربي أو الإنجليزي)"))
            addView(vpnServerCountryName)
            if (step.optString("type") != "word_search") {
                addView(temporaryAdProtectionStep)
                addView(note("حدد هذه العلامة للخطوة التي تحتوي على إعلان؛ سيعمل الحجب لهذه الخطوة فقط ثم يستعيد اتصال VPN الخارجي."))
            }
            addView(note("فعّل علامة السيرفر على النقرة التي تختار خادمًا مثل USA 1 أو USA 2. سيعتبره التطبيق اختيار خروج مستقلًا ويفحصه مثل اختيار الدولة."))
            addView(fieldLabel("الخطوات البديلة عند عدم ظهور هدف هذه الخطوة"))
            addView(android.widget.Button(this@MainActivity).apply {
                animateButtonColors(this, Color.rgb(65, 125, 190)); isAllCaps = false
                text = "اختيار خطوات إضافية من المسار (" + fallbackSteps.length() + ")"
                setOnClickListener {
                    saveCondition()
                    pickExistingFallbackSteps(steps, index, savedName) { chosen ->
                        fallbackSteps = chosen
                        step.put("fallbackSteps", chosen).put("fallbackEnabled", chosen.length() > 0)
                        saveEditedSteps(steps, savedName)
                        conditionDialogRef?.dismiss()
                        editStepCondition(steps, index, step, savedName)
                    }
                }
            })
            buildAlwaysSolutionButton(steps, index, step, savedName, fallbackSteps)?.let { addView(it) }
            addView(restartCycleAfterFallback)
            addView(note("الخطوات المختارة هنا تُستبعد تلقائيًا من المسار الأساسي، ولا تُنفذ إلا إذا لم يظهر هدف هذه الخطوة."))
            if (step.optString("type") == "paste") {
                addView(fieldLabel("مصدر النص الذي سيتم لصقه"))
                addView(pasteSource)
                addView(note("حافظة الهاتف تُقرأ وقت تنفيذ الخطوة داخل المسار، وليس وقت تسجيلها. انسخ النص قبل بدء المسار."))
            }
            addView(note("أزل علامة الصح لتعطيل هذه الخطوة مؤقتًا دون حذفها من المسار."))
            if (step.optString("type") == "word_search") {
                val foundBranch = step.optJSONArray("searchBranchFound") ?: JSONArray()
                val missingBranch = step.optJSONArray("searchBranchMissing") ?: JSONArray()
                addView(fieldLabel("الخطوات الإضافية الخاصة بنتيجة البحث"))
                addView(note("يمكنك تسجيل خطوات منفصلة لكل نتيجة. ينفذ ClickNoor فرع ظهور الهدف فقط عند العثور عليه، أو فرع عدم الظهور فقط عند اكتمال البحث دون العثور عليه، ثم يعود إلى المسار الأساسي."))
                addView(android.widget.Button(this@MainActivity).apply {
                    animateButtonColors(this, cyan); isAllCaps = false
                    text = "＋ إضافة خطوة عند ظهور الهدف (" + foundBranch.length() + ")"
                    setOnClickListener { saveCondition(); conditionDialogRef?.dismiss(); startSearchBranchCapture(steps, index, savedName, "found") }
                })
                addView(android.widget.Button(this@MainActivity).apply {
                    animateButtonColors(this, cyan); isAllCaps = false
                    text = "＋ إضافة خطوة عند عدم ظهور الهدف (" + missingBranch.length() + ")"
                    setOnClickListener { saveCondition(); conditionDialogRef?.dismiss(); startSearchBranchCapture(steps, index, savedName, "missing") }
                })
                addView(android.widget.Button(this@MainActivity).apply {
                    animateButtonColors(this, Color.rgb(65, 125, 190)); isAllCaps = false
                    text = "اختيار خطوات من المسار عند ظهور الهدف"
                    setOnClickListener { saveCondition(); pickExistingSearchBranchSteps(steps, index, savedName, "found") }
                })
                addView(android.widget.Button(this@MainActivity).apply {
                    animateButtonColors(this, Color.rgb(65, 125, 190)); isAllCaps = false
                    text = "اختيار خطوات من المسار عند عدم ظهور الهدف"
                    setOnClickListener { saveCondition(); pickExistingSearchBranchSteps(steps, index, savedName, "missing") }
                })
                addView(android.widget.Button(this@MainActivity).apply {
                    animateButtonColors(this, Color.rgb(190, 48, 76)); isAllCaps = false
                    text = "مسح خطوات الفرعين"
                    setOnClickListener {
                        step.put("searchBranchFound", JSONArray()).put("searchBranchMissing", JSONArray())
                        refreshConditionalOnlyFlags(steps)
                        saveCondition()
                        Toast.makeText(this@MainActivity, "تم مسح الخطوات الإضافية للفرعين", Toast.LENGTH_SHORT).show()
                        conditionDialogRef?.dismiss()
                        openStepEditorAt(steps, index, savedName)
                    }
                })
                addView(fieldLabel("الكلمة أو اسم العنصر الذي سيبحث عنه التطبيق"))
                addView(searchWord)
                addView(searchMode)
                addView(fieldLabel("متى يتوقف المسار بعد اكتمال البحث؟"))
                addView(searchStopMode)
                addView(note("اختر الإيقاف عند ظهور الكلمة، أو عند عدم ظهورها، أو ألغِ الشرطين ليكمل المسار في الحالتين."))
                addView(note("يبدأ البحث من أعلى القائمة بالتمرير للخلف، ثم يفحصها حتى نهايتها بالتمرير التلقائي. لا يعتمد على ظهور الكلمة في الجزء الحالي فقط."))
            }
            addView(android.widget.Button(this@MainActivity).apply {
                animateButtonColors(this, cyan)
                text = "البدائل إذا فشلت هذه الخطوة"
                isAllCaps = false
                setOnClickListener { saveCondition(); showExecutionModePicker(steps, index, savedName) }
            })
            addView(waitForTarget)
            addView(note("عند تفعيلها ينتظر ClickNoor ظهور الهدف تلقائيًا لهذه الخطوة فقط دون تسجيل خطأ بسبب عدم ظهوره مؤقتًا. عند إلغاء العلامة يبقى السلوك المعتاد."))
            addView(note("إذا فشلت الخطوة يفتح تعديلها مباشرة لتغيير طريقة التنفيذ دون تسجيل الحركة من جديد."))
            if (step.optString("type") != "word_search") {
                addView(fieldLabel("نفّذ هذه الخطوة فقط إذا ظهرت الكلمة أو العبارة التالية على الشاشة"))
                addView(word)
                addView(note("إذا لم تظهر الكلمة، يتخطى ClickNoor هذه الخطوة والعدد المحدد من الخطوات التالية. إذا ظهرت، ينفّذ الخطوة بشكل طبيعي."))
                addView(fieldLabel("عدد الخطوات التالية التي يتم تخطيها إذا لم تظهر الكلمة"))
                addView(skipFollowing)
                addView(fieldLabel("لا تنفّذ هذه الخطوة إذا ظهرت الكلمة أو العبارة التالية على الشاشة"))
                addView(skipPresentWord)
                addView(note("إذا ظهرت الكلمة، يتخطى ClickNoor هذه الخطوة وعدد الخطوات التالية المحدد."))
                addView(fieldLabel("عدد الخطوات التالية التي يتم تخطيها عند ظهور الكلمة"))
                addView(skipPresentFollowing)
            }
        }
        // Keep the complete step editor reachable on short screens: fallback choices,
        // search branches and the remaining controls must be inside a scroll container.
        val conditionScroll = ScrollView(this).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = true
            clipToPadding = false
            setPadding(0, 0, 0, dp(6))
            setBackgroundColor(bg)
            addView(form, android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        conditionDialogRef = ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle("تعديل الخطوة " + (index + 1))
            .setView(conditionScroll).setNegativeButton("إلغاء", null)
            .setPositiveButton("حفظ التعديل") { _, _ ->
                saveCondition()
                Toast.makeText(this, "تم حفظ تعديل الخطوة", Toast.LENGTH_SHORT).show()
                render()
            }.create()
        conditionDialogRef?.show()
        conditionDialogRef?.window?.setBackgroundDrawable(backgroundDrawable("app_dialogs"))
        conditionDialogRef?.window?.setLayout(
            (resources.displayMetrics.widthPixels - dp(32)).coerceAtLeast(dp(280)),
            minOf(dp(620), (resources.displayMetrics.heightPixels * 0.78f).toInt())
        )
        attachImmediateStepAutoSave(conditionScroll) { saveCondition() }
    }
    private fun parseNumber(value: String, fallback: Int): Int {
        val normalized = value.trim()
            .replace('٠','0').replace('١','1').replace('٢','2').replace('٣','3')            .replace('٤','4').replace('٥','5').replace('٦','6').replace('٧','7')
            .replace('٨','8').replace('٩','9')
            .replace('۰','0').replace('۱','1').replace('۲','2').replace('۳','3')
            .replace('۴','4').replace('۵','5').replace('۶','6').replace('۷','7')
            .replace('۸','8').replace('۹','9')
        return normalized.toIntOrNull() ?: fallback
    }

    private fun editField(value: String, type: Int) = EditText(this).apply {
        setText(value); inputType = type; textSize = 16f
        setTextColor(white); setHintTextColor(muted)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = shape(panel2, 10)
        isFocusable = true
        isFocusableInTouchMode = true
        isCursorVisible = true
        if ((type and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_NUMBER) {
            setSelectAllOnFocus(true)
            setSingleLine(true)
            keyListener = android.text.method.DigitsKeyListener.getInstance("0123456789٠١٢٣٤٥٦٧٨٩۰۱۲۳۴۵۶۷۸۹")
        }
    }

    private fun fieldLabel(value: String) = TextView(this).apply {
        text = value; textSize = 12f; setTextColor(muted); setPadding(0, dp(8), 0, dp(4))
    }

    private fun choosePathToExport() {
        val names = pathNames()
        if (names.isEmpty()) {
            Toast.makeText(this, "لا توجد مسارات محفوظة للتصدير", Toast.LENGTH_SHORT).show()
            return
        }
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("اختر مسارًا للتصدير")
            .setItems(names) { _, which -> exportPath(names[which]) }
            .setNegativeButton("إلغاء", null).show()
    }

    private fun sharedPreferencesSnapshot(prefs: android.content.SharedPreferences): JSONObject {
        val result = JSONObject()
        prefs.all.forEach { (key, value) ->
            when (value) {
                is Set<*> -> result.put(key, JSONArray(value.mapNotNull { it?.toString() }))
                else -> result.put(key, value)
            }
        }
        return result
    }

    private fun exportPath(name: String) {
        val paths = readLibrary()
        val steps = paths.optJSONArray(name) ?: JSONArray()
        if (steps.length() == 0) {
            Toast.makeText(this, "المسار لا يحتوي على خطوات", Toast.LENGTH_SHORT).show()
            return
        }
        val librarySnapshot = sharedPreferencesSnapshot(library)
        val routeProfiles = JSONObject()
        try {
            val profiles = JSONObject(library.getString("screenProfiles", "{}").orEmpty())
            profiles.optJSONObject(name)?.let { routeProfiles.put(name, JSONObject(it.toString())) }
        } catch (_: Exception) {}
        val backups = JSONArray()
        try {
            val savedBackups = JSONArray(library.getString("learningBackups", "[]").orEmpty())
            for (i in 0 until savedBackups.length()) {
                val item = savedBackups.optJSONObject(i) ?: continue
                if (item.optString("routeName") == name) backups.put(JSONObject(item.toString()))
            }
        } catch (_: Exception) {}
        librarySnapshot.remove("paths")
        librarySnapshot.remove("screenProfiles")
        librarySnapshot.remove("learningBackups")
        librarySnapshot.put("screenProfiles", routeProfiles)
        librarySnapshot.put("learningBackups", backups)

        val learningSnapshot = sharedPreferencesSnapshot(learning)
        val pending = JSONArray()
        try {
            val runs = JSONArray(learning.getString("pendingLearningRuns", "[]").orEmpty())
            for (i in 0 until runs.length()) {
                val item = runs.optJSONObject(i) ?: continue
                if (item.optString("routeName") == name) pending.put(JSONObject(item.toString()))
            }
        } catch (_: Exception) {}
        learningSnapshot.put("pendingLearningRuns", pending)
        try {
            val approved = JSONObject(learning.getString("approvedLearningProfiles", "{}").orEmpty())
            val routeApproved = JSONObject()
            approved.optJSONArray(name)?.let { routeApproved.put(name, JSONArray(it.toString())) }
            learningSnapshot.put("approvedLearningProfiles", routeApproved)
        } catch (_: Exception) {}

        val repeatCounts = readPathRepeatCounts()
        // Export only records belonging to this route; never leak another route's
        // run history or issue details into a single-route backup.
        fun routeOnlySnapshot(preferencesName: String, arrayKey: String): JSONObject {
            val snapshot = sharedPreferencesSnapshot(getSharedPreferences(preferencesName, MODE_PRIVATE))
            val source = try { JSONArray(snapshot.optString(arrayKey, "[]")) } catch (_: Exception) { JSONArray() }
            val filtered = JSONArray()
            for (i in 0 until source.length()) {
                val item = source.optJSONObject(i) ?: continue
                val route = item.optString("routeName").ifBlank { item.optString("pathName") }
                if (route == name) filtered.put(JSONObject(item.toString()))
            }
            snapshot.put(arrayKey, filtered.toString())
            return snapshot
        }
        val runHistorySnapshot = routeOnlySnapshot("clicknoor_run_history", "history")
        val issueSnapshot = routeOnlySnapshot("clicknoor_ai_issues", "issues")
        val payload = JSONObject()
            .put("format", "clicknoor-path-v2-full")
            .put("schemaVersion", 2)
            .put("name", name)
            .put("exportedAt", System.currentTimeMillis())
            .put("steps", JSONArray(steps.toString()))
            .put("routeRepeatCount", repeatCounts.optInt(name, 1))
            .put("libraryMetadata", librarySnapshot)
            .put("learningMetadata", learningSnapshot)
            .put("runHistoryMetadata", runHistorySnapshot)
            .put("issueMetadata", issueSnapshot)
        exportJson = payload.toString(2)
        exportName = safeRouteExportFileName(name)
        continueExportToFolder()
    }

    private fun safeRouteExportFileName(routeName: String): String {
        val cleaned = routeName.trim()
            .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "-")
            .trim().trim('.')
            .ifBlank { "ClickNoor-path" }
        return if (cleaned.endsWith(".json", true)) cleaned else "$cleaned.json"
    }

    private fun continueExportToFolder() {
        if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
            showPhoneFileBrowser()
            return
        }
        if (Build.VERSION.SDK_INT in 23..29 &&
            checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 7103)
            return
        }
        browseExportDirectory(Environment.getExternalStorageDirectory())
    }

    private fun showExportFileNameDialog() {
        // Kept as a compatibility entry point: exported files always use the saved route name.
        continueExportToFolder()
    }

    private fun browseExportDirectory(directory: File) {
        if (!directory.isDirectory || !directory.canWrite()) {
            Toast.makeText(this, "لا يمكن الحفظ داخل هذا المجلد", Toast.LENGTH_SHORT).show()
            return
        }
        val dirs = directory.listFiles()?.filter { it.isDirectory && it.canWrite() }
            ?.sortedBy { it.name.lowercase() } ?: emptyList()
        val labels = mutableListOf<String>()
        if (directory.parentFile != null) labels.add("⬆ .. (المجلد السابق)")
        dirs.forEach { labels.add("📁 " + it.name) }
        labels.add("✓ حفظ الملف هنا")
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("اختر مجلد الحفظ\n" + directory.absolutePath)
            .setItems(labels.toTypedArray()) { _, which ->
                val offset = if (directory.parentFile != null) 1 else 0
                when {
                    directory.parentFile != null && which == 0 -> browseExportDirectory(directory.parentFile!!)
                    which == labels.lastIndex -> {
                        val target = File(directory, exportName)
                        if (target.exists()) {
                            ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
                                .setTitle("الملف موجود بالفعل")
                                .setMessage("هل تريد استبدال " + target.name + "؟")
                                .setNegativeButton("إلغاء", null)
                                .setPositiveButton("استبدال") { _, _ -> writeExportFile(target) }.show()
                        } else writeExportFile(target)
                    }
                    else -> dirs.getOrNull(which - offset)?.let { browseExportDirectory(it) }
                }
            }
            .setNegativeButton("إلغاء", null).show()
    }

    private fun writeExportFile(target: File) {
        try {
            target.writeText(exportJson ?: return, Charsets.UTF_8)
            exportJson = null
            Toast.makeText(this, "تم تصدير المسار إلى: " + target.absolutePath, Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "فشل التصدير: " + (e.message ?: ""), Toast.LENGTH_LONG).show()
        }
    }

    private fun hasAllFilesAccess(): Boolean =
        Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()

    private fun showPhoneFileBrowser() {
        if (Build.VERSION.SDK_INT in 23..29 &&
            checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE), 7104)
            return
        }
        if (!hasAllFilesAccess()) {
            ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
                .setTitle("السماح بالوصول إلى ملفات الهاتف")
                .setMessage("يحتاج ClickNoor إلى إذن إدارة كل الملفات ليعرض المجلدات والملفات داخل التطبيق بدل فتح تطبيق مدير الملفات. يمكنك منح الإذن أو إلغاء العملية.")
                .setNegativeButton("لاحقًا", null)
                .setPositiveButton("منح الإذن") { _, _ ->
                    if (Build.VERSION.SDK_INT >= 30) {
                        try { startActivity(Intent(SystemSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:" + packageName))) }
                        catch (_: Exception) { startActivity(Intent(SystemSettings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                    }
                }.show()
            return
        }
        browsePhoneDirectory(Environment.getExternalStorageDirectory())
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.isNotEmpty() && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            when (requestCode) {
                7103 -> browseExportDirectory(Environment.getExternalStorageDirectory())
                7104 -> browsePhoneDirectory(Environment.getExternalStorageDirectory())
                7105 -> if (grantResults.size >= 2 && grantResults.all { it == android.content.pm.PackageManager.PERMISSION_GRANTED }) browseGalleryExtractionDirectory(Environment.getExternalStorageDirectory()) else Toast.makeText(this, "لم يتم منح أذونات الملفات", Toast.LENGTH_LONG).show()
                7111 -> if (grantResults.size >= 2 && grantResults.all { it == android.content.pm.PackageManager.PERMISSION_GRANTED }) browseGalleryDisplayDirectory(Environment.getExternalStorageDirectory()) else Toast.makeText(this, "لم يتم منح أذونات الملفات", Toast.LENGTH_LONG).show()
            }
        } else Toast.makeText(this, "لم يتم منح إذن التخزين", Toast.LENGTH_LONG).show()
    }

    private fun startGalleryDisplayFolderBrowser() {
        if (Build.VERSION.SDK_INT >= 30 && !hasAllFilesAccess()) {
            ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
                .setTitle("السماح لمدير ملفات ClickNoor")
                .setMessage("سيستخدم ClickNoor مدير الملفات الداخلي لاختيار مجلد عرض الصور وحفظه مباشرة، دون فتح مدير ملفات خارجي.")
                .setNegativeButton("إلغاء", null)
                .setPositiveButton("منح الإذن") { _, _ ->
                    try {
                        startActivity(Intent(SystemSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:" + packageName)))
                    } catch (_: Exception) {
                        startActivity(Intent(SystemSettings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    }
                }.show()
            return
        }
        if (Build.VERSION.SDK_INT in 23..29 &&
            (checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED ||
             checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED)) {
            requestPermissions(arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE, android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 7111)
            return
        }
        browseGalleryDisplayDirectory(Environment.getExternalStorageDirectory())
    }

    private fun browseGalleryDisplayDirectory(directory: File) {
        if (!directory.exists() || !directory.isDirectory || !directory.canRead()) {
            Toast.makeText(this, "لا يمكن فتح هذا المجلد", Toast.LENGTH_SHORT).show()
            return
        }
        val dirs = directory.listFiles()?.filter { it.isDirectory && it.canWrite() }
            ?.sortedBy { it.name.lowercase() } ?: emptyList()
        val labels = mutableListOf<String>()
        if (directory.parentFile != null) labels.add("⬆ .. (المجلد السابق)")
        dirs.forEach { labels.add("📁 " + it.name) }
        labels.add("✓ اختيار هذا المجلد")
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("مدير ملفات ClickNoor\n" + directory.absolutePath)
            .setItems(labels.toTypedArray()) { _, which ->
                val offset = if (directory.parentFile != null) 1 else 0
                when {
                    directory.parentFile != null && which == 0 ->
                        browseGalleryDisplayDirectory(directory.parentFile!!)
                    which == labels.lastIndex -> {
                        GalleryImageRotation.setRotationDisplayFolder(this, Uri.fromFile(directory))
                        Toast.makeText(this, "تم حفظ مجلد العرض من مدير ملفات ClickNoor الداخلي.", Toast.LENGTH_LONG).show()
                        showGalleryImageManager()
                    }
                    else -> dirs.getOrNull(which - offset)?.let { browseGalleryDisplayDirectory(it) }
                }
            }
            .setNegativeButton("إلغاء", null).show()
    }

    private fun startGalleryExtractionFolderBrowser() {
        if (Build.VERSION.SDK_INT >= 30 && !hasAllFilesAccess()) {
            pendingGalleryExtractionFolderPicker = true
            ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
                .setTitle("السماح باختيار مجلد الاستخراج")
                .setMessage("سيُفتح مدير ملفات ClickNoor الداخلي بعد منح إذن إدارة الملفات، لتختار المجلد الذي تريد استخراج الصور إليه.")
                .setNegativeButton("إلغاء") { _, _ -> pendingGalleryExtractionFolderPicker = false }
                .setPositiveButton("منح الإذن") { _, _ ->
                    try { startActivity(Intent(SystemSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + packageName))) }
                    catch (_: Exception) { startActivity(Intent(SystemSettings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                }.show()
            return
        }
        if (Build.VERSION.SDK_INT in 23..29 &&
            (checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED ||
             checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED)) {
            requestPermissions(arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE, android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 7105)
            return
        }
        browseGalleryExtractionDirectory(Environment.getExternalStorageDirectory())
    }

    private fun browseGalleryExtractionDirectory(directory: File) {
        if (!directory.exists() || !directory.isDirectory || !directory.canRead()) {
            Toast.makeText(this, "لا يمكن فتح هذا المجلد", Toast.LENGTH_SHORT).show()
            return
        }
        val dirs = directory.listFiles()?.filter { it.isDirectory && it.canWrite() }
            ?.sortedBy { it.name.lowercase() } ?: emptyList()
        val labels = mutableListOf<String>()
        if (directory.parentFile != null) labels.add("⬆ .. (المجلد السابق)")
        dirs.forEach { labels.add("📁 " + it.name) }
        labels.add("✓ استخراج الصور هنا")
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("اختر مجلد استخراج الصور\n" + directory.absolutePath)
            .setItems(labels.toTypedArray()) { _, which ->
                val offset = if (directory.parentFile != null) 1 else 0
                when {
                    directory.parentFile != null && which == 0 -> browseGalleryExtractionDirectory(directory.parentFile!!)
                    which == labels.lastIndex -> {
                        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
                            .setTitle("تأكيد استخراج الصور")
                            .setMessage("سيتم نسخ الصور إلى:\n" + directory.absolutePath + "\nثم إزالة النسخ المخفية من ClickNoor. إذا وُجد اسم مكرر سيُضاف رقم تلقائي للاسم.")
                            .setNegativeButton("إلغاء", null)
                            .setPositiveButton("استخراج") { _, _ ->
                                Thread {
                                    val result = GalleryImageRotation.extractAllTo(this, directory)
                                    runOnUiThread {
                                        Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                                        showGalleryImageManager()
                                    }
                                }.start()
                            }.show()
                    }
                    else -> dirs.getOrNull(which - offset)?.let { browseGalleryExtractionDirectory(it) }
                }
            }
            .setNegativeButton("إلغاء", null).show()
    }

    private fun browsePhoneDirectory(directory: File) {
        if (!directory.exists() || !directory.isDirectory || !directory.canRead()) {
            Toast.makeText(this, "لا يمكن فتح هذا المجلد", Toast.LENGTH_SHORT).show()
            return
        }
        val entries = directory.listFiles()?.sortedWith(
            compareBy<File>({ !it.isDirectory }, { it.name.lowercase() })
        ) ?: emptyList()
        val visible = entries
        val labels = mutableListOf<String>()
        if (directory.parentFile != null) labels.add("⬆ .. (المجلد السابق)")
        visible.forEach { labels.add((if (it.isDirectory) "📁 " else "📄 ") + it.name) }
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
        val dialog = ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("ملفات الهاتف\n" + directory.absolutePath)
            .setAdapter(adapter) { _, which ->
                if (directory.parentFile != null && which == 0) {
                    browsePhoneDirectory(directory.parentFile!!)
                    return@setAdapter
                }
                val offset = if (directory.parentFile != null) 1 else 0
                val selected = visible.getOrNull(which - offset) ?: return@setAdapter
                if (selected.isDirectory) browsePhoneDirectory(selected)
                else if (selected.extension.equals("json", true)) confirmImportPhoneFile(selected)
                else Toast.makeText(this, "هذا الملف ليس ملف مسار JSON", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إغلاق", null)
            .create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(cyan)
    }

    private fun confirmImportPhoneFile(file: File) {
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("استيراد المسار")
            .setMessage("هل تريد استيراد الملف؟\n" + file.name)
            .setNegativeButton("إلغاء", null)
            .setPositiveButton("استيراد") { _, _ ->
                try {
                    val raw = file.readText(Charsets.UTF_8)
                    importPathContent(raw)
                } catch (e: Exception) {
                    Toast.makeText(this, e.message ?: "تعذر قراءة الملف أو أنه غير صالح", Toast.LENGTH_LONG).show()
                }
            }.show()
    }

    private fun mergeImportedRouteArray(
        prefsName: String,
        arrayKey: String,
        importedSnapshot: JSONObject,
        routeName: String,
        maxEntries: Int,
        destinationName: String = routeName
    ) {
        val imported = try { JSONArray(importedSnapshot.optString(arrayKey, "[]")) } catch (_: Exception) { JSONArray() }
        val prefs = getSharedPreferences(prefsName, MODE_PRIVATE)
        val existing = try { JSONArray(prefs.getString(arrayKey, "[]").orEmpty()) } catch (_: Exception) { JSONArray() }
        val merged = JSONArray()
        val seen = HashSet<String>()
        // Keep every other route's data; replace only records belonging to the
        // route being imported, then append that route's imported records.
        for (i in 0 until existing.length()) {
            val item = existing.optJSONObject(i) ?: continue
            val owner = item.optString("routeName").ifBlank { item.optString("pathName") }
            if (owner == destinationName) continue
            val copy = JSONObject(item.toString())
            if (seen.add(copy.toString())) merged.put(copy)
        }
        for (i in 0 until imported.length()) {
            val item = imported.optJSONObject(i) ?: continue
            val owner = item.optString("routeName").ifBlank { item.optString("pathName") }
            if (owner != routeName) continue
            val copy = JSONObject(item.toString())
            if (copy.has("routeName")) copy.put("routeName", destinationName)
            if (copy.has("pathName")) copy.put("pathName", destinationName)
            if (seen.add(copy.toString())) merged.put(copy)
        }
        val trimmed = JSONArray()
        for (i in (merged.length() - maxEntries).coerceAtLeast(0) until merged.length()) {
            trimmed.put(merged.getJSONObject(i))
        }
        prefs.edit().putString(arrayKey, trimmed.toString()).apply()
    }

    private fun importPathContent(raw: String, resolvedName: String? = null, replaceExisting: Boolean = false) {
        val rootValue = org.json.JSONTokener(raw).nextValue()
        val parsed = rootValue as? JSONObject
        val steps = if (rootValue is JSONArray) rootValue else parsed?.optJSONArray("steps") ?: JSONArray()
        val sourceName = parsed?.optString("name").orEmpty().ifBlank { "مسار مستورد " + System.currentTimeMillis().toString().takeLast(5) }
        if (steps.length() == 0) throw IllegalArgumentException("الملف لا يحتوي على خطوات")
        val upgradedImport = upgradeLegacyTapSteps(steps).first
        val all = readLibrary()
        if (resolvedName == null && all.has(sourceName)) {
            val collisionDialog = ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
                .setTitle("يوجد مسار بنفس الاسم")
                .setMessage("المسار «$sourceName» موجود بالفعل. هل تريد استبداله أم الاحتفاظ بالمسارين؟")
                .setNegativeButton("إلغاء", null)
                .setNeutralButton("الاحتفاظ بالاثنين") { _, _ ->
                    var suffix = 1
                    var uniqueName = "$sourceName $suffix"
                    while (all.has(uniqueName)) { suffix++; uniqueName = "$sourceName $suffix" }
                    importPathContent(raw, uniqueName, false)
                }
                .setPositiveButton("استبدال") { _, _ -> importPathContent(raw, sourceName, true) }
                .create()
            collisionDialog.show()
            collisionDialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(Color.rgb(190, 65, 75))
            collisionDialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setTextColor(cyan)
            return
        }
        val name = resolvedName ?: sourceName
        if (all.has(name) && !replaceExisting) throw IllegalArgumentException("تعذر اختيار اسم فريد للمسار المستورد.")
        all.put(name, upgradedImport)
        val libraryEditor = library.edit().putString("paths", all.toString())
        val repeatCounts = readPathRepeatCounts()
        if (parsed?.has("routeRepeatCount") == true) {
            repeatCounts.put(name, parsed.optInt("routeRepeatCount", 1).coerceIn(1, 100000))
            libraryEditor.putString("pathRepeatCounts", repeatCounts.toString())
        }
        libraryEditor.apply()

        val libraryMetadata = parsed?.optJSONObject("libraryMetadata")
        if (libraryMetadata != null) {
            // Do not restore the whole SharedPreferences snapshot from an imported file.
            // It can contain device-wide UI/AI settings unrelated to this route.
            // Route-scoped profiles, backups, repeats and learning records are merged below.
            val importedRepeatCounts = try { JSONObject(libraryMetadata.optString("pathRepeatCounts", "{}")) } catch (_: Exception) { JSONObject() }
            if (parsed?.has("routeRepeatCount") == true) importedRepeatCounts.put(sourceName, parsed.optInt("routeRepeatCount", 1).coerceIn(1, 100000))
            if (importedRepeatCounts.length() > 0) {
                val mergedRepeatCounts = readPathRepeatCounts()
                importedRepeatCounts.opt(sourceName)?.let { mergedRepeatCounts.put(name, it) }
                library.edit().putString("pathRepeatCounts", mergedRepeatCounts.toString()).apply()
            }
            val profileSnapshot = libraryMetadata.optJSONObject("screenProfiles")
            if (profileSnapshot != null) {
                val mergedProfiles = try { JSONObject(library.getString("screenProfiles", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
                val routeProfile = profileSnapshot.optJSONObject(sourceName)
                if (routeProfile != null) {
                    val restoredProfile = JSONObject(routeProfile.toString())
                        .put("stepsHash", upgradedImport.toString().hashCode())
                        .put("stepCount", upgradedImport.length())
                    mergedProfiles.put(name, restoredProfile)
                    learning.edit().putString("lastSuccessfulRouteScreenProfile", restoredProfile.toString()).apply()
                }
                library.edit().putString("screenProfiles", mergedProfiles.toString()).apply()
            }
            val importedBackups = libraryMetadata.optJSONArray("learningBackups")
            if (importedBackups != null) {
                val mergedBackups = try { JSONArray(library.getString("learningBackups", "[]").orEmpty()) } catch (_: Exception) { JSONArray() }
                val known = HashSet<String>()
                for (i in 0 until mergedBackups.length()) known.add(mergedBackups.optJSONObject(i)?.toString().orEmpty())
                for (i in 0 until importedBackups.length()) {
                    val item = importedBackups.optJSONObject(i) ?: continue
                    if (item.optString("routeName") == sourceName) { val copy = JSONObject(item.toString()).put("routeName", name); if (known.add(copy.toString())) mergedBackups.put(copy) }
                }
                while (mergedBackups.length() > 100) mergedBackups.remove(0)
                library.edit().putString("learningBackups", mergedBackups.toString()).apply()
            }
        }

        val runHistoryMetadata = parsed?.optJSONObject("runHistoryMetadata")
        if (runHistoryMetadata != null) {
            mergeImportedRouteArray("clicknoor_run_history", "history", runHistoryMetadata, sourceName, 100, name)
        }
        val issueMetadata = parsed?.optJSONObject("issueMetadata")
        if (issueMetadata != null) {
            mergeImportedRouteArray("clicknoor_ai_issues", "issues", issueMetadata, sourceName, 1000, name)
        }
        val learningMetadata = parsed?.optJSONObject("learningMetadata")
        if (learningMetadata != null) {
            // Restore only the route-scoped learning collections below; never overwrite
            // current device execution state or unrelated learning preferences.
            val importedPending = learningMetadata.optJSONArray("pendingLearningRuns")
            if (importedPending != null) {
                val mergedPending = try { JSONArray(learning.getString("pendingLearningRuns", "[]").orEmpty()) } catch (_: Exception) { JSONArray() }
                val known = HashSet<String>()
                for (i in 0 until mergedPending.length()) known.add(mergedPending.optJSONObject(i)?.toString().orEmpty())
                for (i in 0 until importedPending.length()) {
                    val item = importedPending.optJSONObject(i) ?: continue
                    if (item.optString("routeName") == sourceName) { val copy = JSONObject(item.toString()).put("routeName", name); if (known.add(copy.toString())) mergedPending.put(copy) }
                }
                learning.edit().putString("pendingLearningRuns", mergedPending.toString()).apply()
            }
            val importedApproved = learningMetadata.optJSONObject("approvedLearningProfiles")
            if (importedApproved != null) {
                val mergedApproved = try { JSONObject(learning.getString("approvedLearningProfiles", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
                importedApproved.optJSONArray(sourceName)?.let { mergedApproved.put(name, JSONArray(it.toString())) }
                learning.edit().putString("approvedLearningProfiles", mergedApproved.toString()).apply()
            }
        }
        learning.edit().putString("steps", upgradedImport.toString())
            .putInt("stepCount", upgradedImport.length()).putString("activeSavedPath", name)
            .putInt("repeatCount", repeatCounts.optInt(name, 1)).apply()
        Toast.makeText(this, "تم استيراد المسار بكل معلوماته وبيانات التعلّم المرتبطة به: " + name + " (" + steps.length() + " خطوة)", Toast.LENGTH_LONG).show()
        render()
    }

    private fun importPathFile() {
        // Use ClickNoor's in-app phone browser so importing follows the same
        // file-navigation experience as exporting, rather than opening a
        // separate document-picker application.
        showPhoneFileBrowser()
    }

    @Deprecated("Deprecated in Android API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 6202) {
            if (resultCode == RESULT_OK) {
                val intent = Intent(this, ClickNoorDnsVpnService::class.java).setAction(ClickNoorDnsVpnService.ACTION_START)
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
                learning.edit().putBoolean("clickNoorDnsVpnEnabled", true)
                    .putBoolean("clickNoorDnsVpnConsentGranted", true)
                    .putString("protectionMode", "ad_block_only").apply()
                Toast.makeText(this, "بدأ حجب DNS المدمج. لن يعمل بالتزامن مع VPN خارجي.", Toast.LENGTH_LONG).show()
                render()
            } else Toast.makeText(this, "لم يتم منح إذن VPN؛ لم يبدأ الحجب.", Toast.LENGTH_SHORT).show()
            return
        }
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            REQUEST_GALLERY_TREE -> {
                try {
                    contentResolver.takePersistableUriPermission(uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    val categories = arrayOf("الكل — بنات وأولاد وأخرى", "بنات", "أولاد", "أخرى")
                    ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
                        .setTitle("اختر القسم الذي تُضاف إليه الصور")
                        .setSingleChoiceItems(categories, 0) { categoryDialog, selected ->
                            categoryDialog.dismiss()
                            val category = when (selected) {
                                1 -> "girls"
                                2 -> "boys"
                                3 -> "other"
                                else -> "all"
                            }
                            Thread {
                                val result = GalleryImageRotation.hideImages(this, uri, category)
                                runOnUiThread {
                                    Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                                    render()
                                }
                            }.start()
                        }
                        .setNegativeButton("إلغاء", null)
                        .show()
                } catch (e: Exception) {
                    Toast.makeText(this, "تعذر منح صلاحية المجلد: " + (e.message ?: ""), Toast.LENGTH_LONG).show()
                }
            }
            REQUEST_GALLERY_DISPLAY_TREE -> {
                try {
                    contentResolver.takePersistableUriPermission(uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    GalleryImageRotation.setRotationDisplayFolder(this, uri)
                    Toast.makeText(this, "تم حفظ مجلد عرض الصور. سيُستخدم تلقائيًا مع كل تكرار.", Toast.LENGTH_LONG).show()
                    showGalleryImageManager()
                } catch (e: Exception) {
                    Toast.makeText(this, "تعذر حفظ مجلد العرض: " + (e.message ?: ""), Toast.LENGTH_LONG).show()
                }
            }
            REQUEST_BACKGROUND_IMAGE -> {
                try {
                    contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    learning.edit().putString("bg_${pendingBackgroundCategory}_uri",uri.toString()).apply()
                    cachedThemeBitmap=null
                    Toast.makeText(this,"تم حفظ صورة الخلفية للقسم المحدد فقط",Toast.LENGTH_LONG).show()
                    render()
                } catch(e:Exception) {
                    Toast.makeText(this,"تعذر حفظ صورة الخلفية: "+(e.message?: ""),Toast.LENGTH_LONG).show()
                }
            }
            REQUEST_EXPORT_PATH -> {
                val json = exportJson ?: return
                try {
                    contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                    Toast.makeText(this, "تم تصدير المسار إلى تخزين الهاتف", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    Toast.makeText(this, "تعذر تصدير المسار: " + (e.message ?: ""), Toast.LENGTH_LONG).show()
                }
            }
            REQUEST_IMPORT_PATH -> {
                try {
                    val raw = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                    importPathContent(raw)
                } catch (e: Exception) {
                    Toast.makeText(this, "ملف المسار غير صالح أو لا يمكن قراءته", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
        background = backgroundDrawable("cards")
        elevation = dp(3).toFloat()
    }

    private fun title(value: String) = TextView(this).apply {
        text = value; textSize = 18f; typeface = Typeface.DEFAULT_BOLD
        setTextColor(white); setPadding(0, 0, 0, dp(8))
    }

    private fun note(value: String) = TextView(this).apply {
        text = value; textSize = 13f; setTextColor(muted)
        setPadding(0, 0, 0, dp(12))
    }

    private var nextAnimatedButtonPalette = 0

    private fun animateButtonColors(button: android.widget.Button, base: Int? = null) {
        val hue = (nextAnimatedButtonPalette++ * 47f) % 360f
        val startColor = base ?: Color.HSVToColor(floatArrayOf(hue, 0.74f, 0.88f))
        val endColor = if (base == null) Color.HSVToColor(floatArrayOf((hue + 24f) % 360f, 0.68f, 0.96f))
            else Color.rgb((Color.red(base) * 0.62f).toInt(), (Color.green(base) * 0.62f).toInt(), (Color.blue(base) * 0.62f).toInt())
        button.setTextColor(Color.WHITE)
        val gradient = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(startColor, endColor)).apply {
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), Color.argb(65, 255, 255, 255))
        }
        button.background = gradient
        val animator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2800L; repeatCount = android.animation.ValueAnimator.INFINITE; repeatMode = android.animation.ValueAnimator.REVERSE
            addUpdateListener { value ->
                val next = android.animation.ArgbEvaluator().evaluate(value.animatedValue as Float, startColor, endColor) as Int
                gradient.setColors(intArrayOf(next, Color.rgb((Color.red(next) * .68f).toInt(), (Color.green(next) * .68f).toInt(), (Color.blue(next) * .68f).toInt())))
            }
        }
        button.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { animator.start() }
            override fun onViewDetachedFromWindow(v: View) { animator.cancel() }
        })
    }

    private var nextActionButtonColor = 0
    private fun action(value: String, color: Int, run: () -> Unit) = Button(this).apply {
        text = value; isAllCaps = false; textSize = 13f
        typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.WHITE)
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        hsv[0] = (hsv[0] + nextActionButtonColor++ * 41f) % 360f
        val uniqueColor = Color.HSVToColor(hsv)
        val gradient = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(uniqueColor, Color.rgb((Color.red(uniqueColor) * .72f).toInt(), (Color.green(uniqueColor) * .72f).toInt(), (Color.blue(uniqueColor) * .72f).toInt()))).apply {
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), Color.argb(65, 255, 255, 255))
        }
        background = gradient
        val animator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 3000L; repeatCount = android.animation.ValueAnimator.INFINITE; repeatMode = android.animation.ValueAnimator.REVERSE
            addUpdateListener { value ->
                val c = android.animation.ArgbEvaluator().evaluate(value.animatedValue as Float, uniqueColor, Color.rgb((Color.red(uniqueColor) * .55f + 110).toInt().coerceAtMost(255), (Color.green(uniqueColor) * .55f + 90).toInt().coerceAtMost(255), (Color.blue(uniqueColor) * .55f + 90).toInt().coerceAtMost(255))) as Int
                gradient.setColors(intArrayOf(c, Color.rgb((Color.red(c) * .70f).toInt(), (Color.green(c) * .70f).toInt(), (Color.blue(c) * .70f).toInt())))
            }
        }
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { animator.start() }
            override fun onViewDetachedFromWindow(v: View) { animator.cancel() }
        })
        minHeight = dp(48); stateListAnimator = null
        setOnClickListener {
            val started = android.os.SystemClock.elapsedRealtime()
            ClickNoorDiagnostics.log(this@MainActivity, "ui", "button_clicked", value)
            try {
                run()
                ClickNoorDiagnostics.log(this@MainActivity, "ui", "button_action_succeeded",
                    "$value; durationMs=${android.os.SystemClock.elapsedRealtime() - started}")
            } catch (e: Exception) {
                ClickNoorDiagnostics.log(this@MainActivity, "ui", "button_action_failed",
                    "$value; ${e.javaClass.simpleName}; durationMs=${android.os.SystemClock.elapsedRealtime() - started}")
                throw e
            }
        }
    }

    private fun space(height: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(height)) }
    private fun spaceWidth(width: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(width), 1) }
    private fun full() = LinearLayout.LayoutParams(-1, -2)
    private fun weighted() = LinearLayout.LayoutParams(0, -2, 1f)
}
// Gallery category selection and VPN-related route UI fixes are included in this build.
