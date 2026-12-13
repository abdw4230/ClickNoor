package com.clicknoor.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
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
    private var collectingHomeActions = false
    private val homeControlActions = linkedMapOf<String, () -> Unit>()

    companion object {
        private const val REQUEST_IMPORT_PATH = 7101
        private const val REQUEST_EXPORT_PATH = 7102
        private const val REQUEST_BACKGROUND_IMAGE = 7103
    }

    private inner class ThemedAppAlertBuilder(context:android.content.Context):AlertDialog.Builder(context){
        override fun create():AlertDialog {
            return super.create().also { it.window?.setBackgroundDrawable(backgroundDrawable("app_dialogs")) }
        }
    }

    private fun uiFontScale() = learning.getFloat("uiFontScale", 1.0f).coerceIn(0.75f, 1.6f)
    private fun uiButtonScale() = learning.getFloat("uiButtonScale", 1.0f).coerceIn(0.7f, 1.5f)
    private fun sp(value: Float) = value * uiFontScale()
    private fun buttonSp(value: Float) = value * uiFontScale() * uiButtonScale()
    private fun textColor(key: String, fallback: Int) = learning.getInt(key, fallback)
    private fun dp(v: Int) = (v * 0.78f * resources.displayMetrics.density).toInt()
    private fun shape(color: Int, radius: Int = 20, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (stroke != 0) setStroke(dp(1), stroke)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        render()
        if (intent.getBooleanExtra("openCustomization", false)) {
            window.decorView.post { if (!isFinishing) showAppSettingsDialog() }
            intent.removeExtra("openCustomization")
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("openCustomization", false)) {
            window.decorView.post { if (!isFinishing) showAppSettingsDialog() }
            intent.removeExtra("openCustomization")
        }
    }

    override fun onResume() {
        super.onResume()
        render()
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
        val colorKey = when(category) { "main" -> "uiMainBackgroundColor"; "cards" -> "uiCardBackgroundColor"; "app_dialogs" -> "uiDialogBackgroundColor"; else -> "uiFloatingBackgroundColor" }
        if (learning.contains(colorKey)) {
            val c = learning.getInt(colorKey, bg)
            return GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(c,c)).apply {
                cornerRadius = dp(if(category=="main") 0 else 18).toFloat()
                if(category!="main") setStroke(dp(learning.getInt("uiBorderWidth",1).coerceIn(0,5)),learning.getInt("uiBorderColor",Color.rgb(58,83,128)))
            }
        }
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
        val settingsButton=action("🎨 إعدادات الخلفيات",panel2){
            val labels=backgroundCategories.map{it.second}.toTypedArray()
            ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this,android.R.style.Theme_Material_Dialog_Alert))
                .setTitle("إعدادات الخلفيات")
                .setItems(labels){_,which->
                    val (key,label)=backgroundCategories[which]
                    val options=arrayOf("تغيير اللون الجاهز","اختيار صورة من المعرض")
                    ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this,android.R.style.Theme_Material_Dialog_Alert))
                        .setTitle(label)
                        .setItems(options){_,choice->
                            if(choice==0){
                                val next=(learning.getInt("bg_${key}_preset",learning.getInt("appBackgroundPreset",0))+1).mod(6)
                                learning.edit().putInt("bg_${key}_preset",next).remove("bg_${key}_uri").apply()
                                cachedThemeBitmap=null
                                Toast.makeText(this,"تم تغيير خلفية: "+label,Toast.LENGTH_SHORT).show()
                                render()
                            }else{
                                pendingBackgroundCategory=key
                                val pick=Intent(Intent.ACTION_OPEN_DOCUMENT).apply{addCategory(Intent.CATEGORY_OPENABLE);type="image/*";addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)}
                                startActivityForResult(pick,REQUEST_BACKGROUND_IMAGE)
                            }
                        }.setNegativeButton("رجوع",null).show()
                }.setNegativeButton("إغلاق",null).show()
        }
        parent.addView(settingsButton,LinearLayout.LayoutParams(dp(112),dp(36)))
    }

    private fun render() {
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            setPadding(dp(9), dp(7), dp(9), dp(8))
            background = backgroundDrawable("main")
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        if (!permissionsReady()) {
            buildPermissionPage(page)
        } else {
            buildHomePage(page)
        }
        setContentView(ScrollView(this).apply {
            isFillViewport = true
            addView(page)
        })
    }

    private fun buildHeader(parent: LinearLayout) {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(65, 42, 155), Color.rgb(17, 100, 175))).apply {
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), Color.rgb(109, 155, 255))
            }
        }
        val logo = TextView(this).apply {
            text = "✦"
            textSize = sp(25f)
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
            textSize = sp(20f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        brand.addView(TextView(this).apply {
            text = "نقر تلقائي بذكاء"
            textSize = sp(13f)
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
        parent.addView(space(5))
        val overlay = card()
        overlay.addView(title("٢ ـ الظهور فوق التطبيقات"))
        overlay.addView(note("مطلوبة لإظهار زر ClickNoor العائم أثناء استخدام التطبيقات الأخرى."))
        overlay.addView(action("السماح بالزر العائم", cyan) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName)))
        }, full())
        parent.addView(overlay, full())
        parent.addView(space(14))
        parent.addView(action("تحديث حالة الأذونات", panel2) { render() }, full())
        parent.addView(space(4))
        parent.addView(note("ملاحظة: إذن التقاط الشاشة يُطلب فقط عند استخدام ميزة تحتاج صورة الشاشة، وليس إذنًا دائمًا لبدء المسارات."))
    }

    private fun buildHomePage(parent: LinearLayout) {
        // Keep every control directly on the main screen; the page itself scrolls.
        buildFullControlsPage(parent)
    }

    private fun showAllControlsDialog() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        buildFullControlsPage(content)
        val scroll = ScrollView(this).apply {
            isFillViewport = false
            addView(content)
        }
        val dialog = ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("أدوات التحكم الكاملة")
            .setView(scroll)
            .setPositiveButton("إغلاق", null)
            .create()
        dialog.show()
        dialog.window?.setBackgroundDrawable(backgroundDrawable("app_dialogs"))
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.94f).toInt(),
            (resources.displayMetrics.heightPixels * 0.88f).toInt())
    }

    private fun buildFullControlsPage(parent: LinearLayout) {
        homeControlActions.clear()
        collectingHomeActions = true
        buildHeader(parent)
        val issuesCount = try {
            JSONArray(getSharedPreferences("clicknoor_ai_issues", MODE_PRIVATE).getString("issues", "[]").orEmpty()).length()
        } catch (_: Exception) { 0 }
        val topTools=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        topTools.addView(action(if(issuesCount==0) "⚠" else "⚠ $issuesCount",Color.rgb(150,55,70)){
            showPathIssuesDialog()
        },LinearLayout.LayoutParams(dp(48),dp(34)))
        topTools.addView(spaceWidth(6))
        topTools.addView(action("⚙ إعدادات التطبيق", Color.rgb(76, 91, 170)) { showAppSettingsDialog() }, LinearLayout.LayoutParams(0, dp(36), 1f))
        parent.addView(topTools,full())
        parent.addView(space(3))
        parent.addView(action("✦ مساعد ClickNoor الذكي", accent) { startActivity(Intent(this, ClickNoorChatActivity::class.java)) }, full())
        parent.addView(space(10))
        parent.addView(space(5))
        parent.addView(title("ابدأ تنفيذ مهامك"))
        parent.addView(note("سجّل خطواتك بالترتيب، احفظ المسار، ثم شغّله وقتما تريد."))
        parent.addView(space(10))
        val stabilityEnabled = learning.getBoolean("monitorUiStability", true)
        parent.addView(action(
            if (stabilityEnabled) "⏸ إيقاف متابعة استقرار الهاتف" else "▶ تشغيل متابعة استقرار الهاتف",
            if (stabilityEnabled) Color.rgb(45, 112, 153) else Color.rgb(22, 145, 116)
        ) {
            val next = !learning.getBoolean("monitorUiStability", true)
            learning.edit().putBoolean("monitorUiStability", next).apply()
            Toast.makeText(this, if (next) "تم تشغيل متابعة استقرار الهاتف" else "تم إيقاف متابعة استقرار الهاتف", Toast.LENGTH_SHORT).show()
            render()
        }, full())
        parent.addView(note(if (stabilityEnabled)
            "المتابعة تعمل عند اكتشاف بطء فعلي بعد تنفيذ الخطوة فقط، ولا تنتظر تغيّر شكل الصفحة."
            else "المتابعة متوقفة؛ ينفذ المسار الخطوات دون انتظار فحص استقرار الهاتف."), full())
        parent.addView(space(8))
        val overlayGuardEnabled = learning.getBoolean("overlayGuardEnabled", true)
        parent.addView(action(
            if (overlayGuardEnabled) "⏸ إيقاف تحديد النقرات المغطاة والإعلانات" else "▶ تشغيل فحص زر التخطي و X للإعلانات",
            if (overlayGuardEnabled) Color.rgb(45, 112, 153) else Color.rgb(22, 145, 116)
        ) {
            val next = !learning.getBoolean("overlayGuardEnabled", true)
            learning.edit().putBoolean("overlayGuardEnabled", next).apply()
            Toast.makeText(this, if (next) "تم تشغيل فحص الإعلانات وأزرار التخطي" else "تم إيقاف فحص الأغطية والإعلانات", Toast.LENGTH_SHORT).show()
            render()
        }, full())
        parent.addView(note(if (overlayGuardEnabled)
            "لن ينتظر بسبب اختفاء اسم النقرة. عند ظهور تخطي أو X واضح يضغطه مرة واحدة ثم يكمل."
            else "النقرات تعمل مباشرة دون فحص الأغطية أو الإعلانات."), full())
        parent.addView(space(4))
        val floatingHomeButton = action("☷\nالقائمة العائمة", Color.rgb(22, 145, 116)) {
            sendBroadcast(Intent(ClickAccessibilityService.SHOW_CONTROLS).setPackage(packageName))
            Toast.makeText(this@MainActivity,"تم طلب إظهار القائمة العائمة",Toast.LENGTH_SHORT).show()
        }.apply {
            textSize = sp(14f)
            minHeight = dp(50); minimumHeight = dp(50)
            setPadding(dp(8), dp(5), dp(8), dp(5))
            gravity = Gravity.CENTER
        }
        parent.addView(floatingHomeButton, LinearLayout.LayoutParams(dp(116), dp(88)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        })
        parent.addView(space(4))
        val currentCount = currentSteps().length()
        val current = card()
        current.addView(title("المسار الحالي"))
        current.addView(note("عدد الخطوات المسجلة: " + currentCount))
        val repeatRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        repeatRow.addView(TextView(this).apply {
            text = "عدد مرات تكرار المسار"
            textSize = sp(13f)
            setTextColor(textColor("uiPrimaryTextColor", white))
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        val repeatInput = EditText(this).apply {
            val activeName = learning.getString("activeSavedPath", "").orEmpty()
            val savedCounts = try { JSONObject(library.getString("pathRepeatCounts", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
            setText((if (activeName.isNotBlank()) savedCounts.optInt(activeName, learning.getInt("repeatCount", 1)) else learning.getInt("repeatCount", 1)).coerceIn(1, 100000).toString())
            hint = "1"
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
            setTextColor(textColor("uiPrimaryTextColor", white))
            setHintTextColor(muted)
            gravity = Gravity.CENTER
            background = shape(panel2, 10)
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        repeatRow.addView(repeatInput, LinearLayout.LayoutParams(dp(82), dp(46)))
        repeatRow.addView(action("حفظ", accent) {
            val count = repeatInput.text.toString().toIntOrNull()
            if (count == null || count !in 1..100000) {
                Toast.makeText(this, "أدخل عددًا من 1 إلى 100000", Toast.LENGTH_LONG).show()
            } else {
                val activeName = learning.getString("activeSavedPath", "").orEmpty()
                if (activeName.isNotBlank()) {
                    val counts = try { JSONObject(library.getString("pathRepeatCounts", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
                    counts.put(activeName, count)
                    library.edit().putString("pathRepeatCounts", counts.toString()).apply()
                }
                learning.edit().putInt("repeatCount", count).apply()
                Toast.makeText(this, if (activeName.isBlank()) "تم حفظ العدد للمسار الجاري؛ سيُحفظ مع المسار عند تسميته" else "تم حفظ $count تكرار للمسار: $activeName فقط", Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(dp(76), dp(46)).apply { marginStart = dp(8) })
        current.addView(repeatRow)
        current.addView(space(12))
        current.addView(title("التحكم الإضافي في السرعة"))
        current.addView(note("يستمر ClickNoor في حساب سرعة كل خطوة تلقائيًا كما هو. هذا التحكم يضيف تسريعًا اختياريًا فوق السرعة التكيفية دون إلغاء حساب التطبيق."))
        val speedFactor = learning.getFloat("userSpeedFactor", 1.0f).coerceIn(1.0f, 5.0f)
        val speedLabel = TextView(this).apply {
            text = "التسريع الإضافي: %.1fx".format(speedFactor)
            textSize = sp(13f); setTextColor(textColor("uiPrimaryTextColor", white)); gravity = Gravity.CENTER
        }
        current.addView(speedLabel, full())
        val speedSlider = SeekBar(this).apply {
            max = 40
            progress = ((speedFactor - 1.0f) * 10f).toInt().coerceIn(0, 40)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val factor = (1.0f + progress * 0.1f).coerceIn(1.0f, 5.0f)
                    speedLabel.text = "التسريع الإضافي: %.1fx".format(factor)
                    learning.edit().putFloat("userSpeedFactor", factor).apply()
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        current.addView(speedSlider, full())
        current.addView(space(8))
        val keepMenuSwitch = Switch(this).apply {
            text = "إيقاف اختفاء القائمة بعد الضغط على التشغيل"
            setTextColor(textColor("uiPrimaryTextColor", white))
            isChecked = !learning.getBoolean("floatingAutoHideAfterRun", true)
            setOnCheckedChangeListener { _, checked ->
                learning.edit().putBoolean("floatingAutoHideAfterRun", !checked).apply()
            }
        }
        current.addView(keepMenuSwitch, full())
        current.addView(space(8))
        current.addView(title("خاصية الزر المنقول"))
        val movedSwitch = Switch(this).apply {
            text = "تشغيل مراقبة الزر المنقول"
            setTextColor(textColor("uiPrimaryTextColor", white))
            isChecked = learning.getBoolean("movedButtonFeatureEnabled", true)
            setOnCheckedChangeListener { _, checked ->
                learning.edit().putBoolean("movedButtonFeatureEnabled", checked).apply()
            }
        }
        current.addView(movedSwitch, full())
        val movedStepInput = EditText(this).apply {
            hint = "رقم الخطوة (0 = كل الخطوات)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(learning.getInt("movedButtonStepNumber", 0).toString())
            setTextColor(textColor("uiPrimaryTextColor", white)); setHintTextColor(muted)
            setSingleLine(true)
        }
        current.addView(movedStepInput, full())
        current.addView(action("حفظ نطاق الزر المنقول", panel2) {
            val selected = movedStepInput.text.toString().toIntOrNull()
            if (selected == null || selected < 0 || selected > currentSteps().length()) {
                Toast.makeText(this, "أدخل 0 أو رقم خطوة موجودًا في المسار الحالي", Toast.LENGTH_LONG).show()
            } else {
                learning.edit().putInt("movedButtonStepNumber", selected).apply()
                Toast.makeText(this, if (selected == 0) "خاصية الزر المنقول مفعلة لكل الخطوات" else "خاصية الزر المنقول مفعلة للخطوة $selected فقط", Toast.LENGTH_SHORT).show()
            }
        }, full())
        current.addView(space(8))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        row.addView(action("▶ تشغيل", Color.rgb(22, 145, 116)) { runCurrentPath() }, weighted())
        row.addView(spaceWidth(8))
        row.addView(action("✎ تعديل النقرات", panel2) { showStepEditor(null) }, weighted())
        current.addView(row)
        current.addView(space(8))
        val saveRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        saveRow.addView(action("حفظ المسار", accent) { saveCurrentPathDialog() }, weighted())
        saveRow.addView(spaceWidth(8))
        current.addView(saveRow)
        parent.addView(current, full())
        parent.addView(space(14))
        val paths = card()
        paths.addView(title("المسارات المحفوظة"))
        paths.addView(note("احفظ مساراتك على الهاتف، أو صدّرها إلى ملف، واستوردها لاحقًا من التخزين."))
        paths.addView(action("فتح وإدارة المسارات", panel2) { showPathsDialog() }, full())
        paths.addView(space(8))
        val filesRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        filesRow.addView(action("استيراد من الهاتف", cyan) { showPhoneFileBrowser() }, weighted())
        filesRow.addView(spaceWidth(8))
        filesRow.addView(action("تصدير مسار", accent) { choosePathToExport() }, weighted())
        paths.addView(filesRow)
        parent.addView(paths, full())
        parent.addView(space(14))
        parent.addView(action("إيقاف التنفيذ", Color.rgb(178, 55, 77)) {
            sendBroadcast(Intent(ClickAccessibilityService.STOP).setPackage(packageName))
            Toast.makeText(this, "تم إرسال أمر الإيقاف", Toast.LENGTH_SHORT).show()
        }, full())
        parent.addView(space(10))
        parent.addView(note("الأذونات مفعّلة ✓     •     ClickNoor"))
        collectingHomeActions = false
        addCustomHomeGroupIcons(parent)
    }


    private fun hiddenHomeControlNames(): MutableSet<String> {
        val a = try { JSONArray(learning.getString("hiddenHomeControls", "[]").orEmpty()) } catch (_: Exception) { JSONArray() }
        return (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }.toMutableSet()
    }

    private fun customButtonGroups(): JSONArray = try {
        JSONArray(learning.getString("customButtonGroups", "[]").orEmpty())
    } catch (_: Exception) { JSONArray() }

    private fun addCustomHomeGroupIcons(parent: LinearLayout) {
        val groups = customButtonGroups()
        val visible = (0 until groups.length()).mapNotNull { try { groups.getJSONObject(it) } catch (_: Exception) { null } }
            .filter { it.optBoolean("home", false) }
        if (visible.isEmpty()) return
        parent.addView(space(8)); parent.addView(title("أيقوناتي ومجموعاتي"))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; layoutDirection = View.LAYOUT_DIRECTION_RTL }
        visible.forEach { group ->
            val icon = group.optString("icon", "✦")
            val name = group.optString("name", "مجموعة")
            row.addView(action(icon + "\\n" + name, panel2) { showCustomHomeGroup(group) },
                LinearLayout.LayoutParams(0, dp(72), 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        parent.addView(row, full())
    }

    private fun showCustomHomeGroup(group: JSONObject) {
        val names = group.optJSONArray("controls") ?: JSONArray()
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(8), dp(8), dp(8)); layoutDirection = View.LAYOUT_DIRECTION_RTL }
        val scroll = ScrollView(this).apply { addView(body) }
        for (i in 0 until names.length()) {
            val label = names.optString(i)
            val callback = homeControlActions[label]
            if(callback!=null) {
                body.addView(action(label, panel2) { callback() }, full())
            } else if(group.optBoolean("floating",false)) {
                body.addView(action(label+"  ·  افتحها من القائمة العائمة", panel2) {
                    sendBroadcast(Intent(ClickAccessibilityService.SHOW_CONTROLS).setPackage(packageName))
                    Toast.makeText(this,"افتح المجموعة نفسها من القائمة العائمة لتنفيذ هذا الزر",Toast.LENGTH_LONG).show()
                },full())
            }
            body.addView(space(4))
        }
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle(group.optString("icon", "✦") + " " + group.optString("name", "مجموعة"))
            .setView(scroll).setNegativeButton("إغلاق", null).show()
    }

    private fun showCustomGroupEditor() {
        val floatingNames = listOf(
            "الخطوات والتحكم", "فتح من خطوة أو مسار", "تشغيل آخر خطوة", "تشغيل المسار بالكامل",
            "إيقاف مؤقت / استئناف المسار", "تسجيل الخطوة التالية", "تسجيل نقرة مطولة", "خطوة سحب يدوي",
            "استبدال خطوة برقم", "إضافة خطوة لصق من الكلمات المحفوظة أو عشوائي", "إعداد تمرير للمسار",
            "إضافة تخطي داخل المسار", "إضافة نقرات متعددة للمسار", "توليد ولصق نص عشوائي أو مخصص",
            "كلمات محفوظة للصق", "بدء مسار جديد", "اختيار مسار محفوظ", "تشغيل من الخطوة الحالية",
            "تشغيل من التكرار رقم", "أوامر المساعد الذكي", "التطبيقات الأخيرة", "الرئيسية", "رجوع",
            "الإشعارات", "وضع الطيران", "فتح التطبيق", "تصغير الأزرار", "تكبير الأزرار", "إغلاق القائمة", "تشغيل/إيقاف رصد الخطوة التالية", "ترتيب الأزرار", "تخصيص القائمة والمجموعات"
        )
        val labels = (homeControlActions.keys.toList() + floatingNames).distinct()
        val nameInput = EditText(this).apply { hint = "اسم الأيقونة / المجموعة"; setTextColor(white); setHintTextColor(muted) }
        val iconInput = EditText(this).apply { hint = "شكل الأيقونة أو الإيموجي"; setText("✦"); setTextColor(white); setHintTextColor(muted) }
        val homeCheck = CheckBox(this).apply { text = "إظهارها على الشاشة الرئيسية"; setTextColor(white); isChecked = true }
        val floatingCheck = CheckBox(this).apply { text = "إظهارها في القائمة العائمة"; setTextColor(white); isChecked = true }
        val selected = ArrayList<CheckBox>()
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(6), dp(10), dp(6))
            addView(nameInput); addView(iconInput); addView(homeCheck); addView(floatingCheck)
            addView(title("اختر الأزرار التي ستوضع داخل المجموعة"))
            labels.forEach { label ->
                val check = CheckBox(this@MainActivity).apply { text = label; setTextColor(white); textSize = sp(11f) }
                selected.add(check); addView(check)
            }
        }
        val dialog = ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("إنشاء أيقونة / قائمة جديدة")
            .setMessage("يمكنك جمع أزرار الرئيسية والقائمة العائمة في مجموعة باسم وشكل تختاره.")
            .setView(ScrollView(this).apply { addView(form) })
            .setNegativeButton("إلغاء", null).setPositiveButton("إنشاء", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = nameInput.text.toString().trim()
                val chosen = labels.indices.filter { selected[it].isChecked }
                if (name.isBlank() || chosen.isEmpty() || (!homeCheck.isChecked && !floatingCheck.isChecked)) {
                    Toast.makeText(this, "اكتب اسمًا واختر زرًا ومكان ظهور واحدًا على الأقل", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                val groups = customButtonGroups()
                val chosenNames = chosen.map { labels[it] }.toSet()
                for (gIndex in 0 until groups.length()) {
                    val existing = groups.getJSONObject(gIndex)
                    val oldControls = existing.optJSONArray("controls") ?: JSONArray()
                    val keptControls = JSONArray()
                    for (cIndex in 0 until oldControls.length()) {
                        val oldName = oldControls.optString(cIndex)
                        if (oldName !in chosenNames) keptControls.put(oldName)
                    }
                    existing.put("controls", keptControls)
                }
                val controls = JSONArray(); chosen.forEach { controls.put(labels[it]) }
                groups.put(JSONObject().put("name", name).put("icon", iconInput.text.toString().trim().ifBlank { "✦" })
                    .put("home", homeCheck.isChecked).put("floating", floatingCheck.isChecked).put("controls", controls))
                val hidden = mutableSetOf<String>()
                for (gIndex in 0 until groups.length()) {
                    val g = groups.getJSONObject(gIndex)
                    if (g.optBoolean("home", false)) {
                        val cs = g.optJSONArray("controls") ?: JSONArray()
                        for (cIndex in 0 until cs.length()) if (cs.optString(cIndex) in homeControlActions.keys) hidden.add(cs.optString(cIndex))
                    }
                }
                val hiddenArray = JSONArray(); hidden.forEach { hiddenArray.put(it) }
                learning.edit().putString("customButtonGroups", groups.toString()).putString("hiddenHomeControls", hiddenArray.toString()).apply()
                dialog.dismiss(); render()
                sendBroadcast(Intent(ClickAccessibilityService.SHOW_CONTROLS).setPackage(packageName))
                Toast.makeText(this, "تم حفظ المجموعة وتوزيع أزرارها", Toast.LENGTH_SHORT).show()
            }
        }
        dialog.show()
    }

    private fun manageCustomGroups() {
        val groups = customButtonGroups()
        if (groups.length() == 0) { Toast.makeText(this, "لا توجد مجموعات مخصصة", Toast.LENGTH_SHORT).show(); return }
        val labels = (0 until groups.length()).map { i ->
            val g=groups.getJSONObject(i); g.optString("icon","✦")+" "+g.optString("name","مجموعة")
        }.toTypedArray()
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this,android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("إدارة وتعديل الأيقونات").setItems(labels) { _, index ->
                val group=groups.getJSONObject(index)
                val knownFloating=listOf("الخطوات والتحكم","فتح من خطوة أو مسار","تشغيل آخر خطوة","تشغيل المسار بالكامل","إيقاف مؤقت / استئناف المسار","تسجيل الخطوة التالية","تسجيل نقرة مطولة","خطوة سحب يدوي","استبدال خطوة برقم","إضافة خطوة لصق من الكلمات المحفوظة أو عشوائي","إعداد تمرير للمسار","إضافة تخطي داخل المسار","إضافة نقرات متعددة للمسار","توليد ولصق نص عشوائي أو مخصص","كلمات محفوظة للصق","بدء مسار جديد","اختيار مسار محفوظ","تشغيل من الخطوة الحالية","تشغيل من التكرار رقم","أوامر المساعد الذكي","التطبيقات الأخيرة","الرئيسية","رجوع","الإشعارات","وضع الطيران","فتح التطبيق","تصغير الأزرار","تكبير الأزرار","إغلاق القائمة","تشغيل/إيقاف رصد الخطوة التالية","ترتيب الأزرار","تخصيص القائمة والمجموعات")
                val options=(homeControlActions.keys.toList()+knownFloating).distinct()
                val old=group.optJSONArray("controls")?:JSONArray()
                val selected=options.map { name -> (0 until old.length()).any { old.optString(it)==name } }
                val nameInput=EditText(this).apply{setText(group.optString("name"));setTextColor(white);hint="اسم المجموعة"}
                val iconInput=EditText(this).apply{setText(group.optString("icon","✦"));setTextColor(white);hint="شكل الأيقونة"}
                val homeCheck=CheckBox(this).apply{text="إظهار على الرئيسية";setTextColor(white);isChecked=group.optBoolean("home",false)}
                val floatCheck=CheckBox(this).apply{text="إظهار في القائمة العائمة";setTextColor(white);isChecked=group.optBoolean("floating",false)}
                val checks=ArrayList<CheckBox>()
                val body=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(10),dp(8),dp(10),dp(8));addView(nameInput);addView(iconInput);addView(homeCheck);addView(floatCheck);addView(title("الأزرار داخل المجموعة"))}
                options.forEachIndexed { n,label ->
                    val cb=CheckBox(this).apply{text=label;isChecked=selected[n];setTextColor(white);textSize=sp(11f)}
                    checks.add(cb);body.addView(cb)
                }
                val edit=ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this,android.R.style.Theme_Material_Dialog_Alert))
                    .setTitle("تعديل المجموعة").setView(ScrollView(this).apply{addView(body)})
                    .setNegativeButton("إلغاء",null).setNeutralButton("حذف المجموعة",null).setPositiveButton("حفظ التعديلات",null).create()
                edit.setOnShowListener {
                    edit.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val newName=nameInput.text.toString().trim()
                        val chosen=options.indices.filter{checks[it].isChecked}
                        if(newName.isBlank()||chosen.isEmpty()||(!homeCheck.isChecked&&!floatCheck.isChecked)){
                            Toast.makeText(this,"يلزم اسم وأزرار ومكان ظهور واحد على الأقل",Toast.LENGTH_LONG).show();return@setOnClickListener
                        }
                        val arr=JSONArray();chosen.forEach{arr.put(options[it])}
                        val chosenNames=chosen.map{options[it]}.toSet()
                        // Moving a control into this group removes it from every other group.
                        for(n in 0 until groups.length())if(n!=index){
                            val other=groups.getJSONObject(n);val oldControls=other.optJSONArray("controls")?:JSONArray();val kept=JSONArray()
                            for(k in 0 until oldControls.length()){val name=oldControls.optString(k);if(name !in chosenNames)kept.put(name)}
                            other.put("controls",kept)
                        }
                        group.put("name",newName).put("icon",iconInput.text.toString().trim().ifBlank{"✦"})
                            .put("home",homeCheck.isChecked).put("floating",floatCheck.isChecked).put("controls",arr)
                        val updated=JSONArray();for(n in 0 until groups.length())updated.put(groups.getJSONObject(n))
                        val hidden=mutableSetOf<String>()
                        for(n in 0 until updated.length()){
                            val g=updated.getJSONObject(n);if(g.optBoolean("home",false)){
                                val cs=g.optJSONArray("controls")?:JSONArray()
                                for(k in 0 until cs.length())if(cs.optString(k) in homeControlActions.keys)hidden.add(cs.optString(k))
                            }
                        }
                        val h=JSONArray();hidden.forEach{h.put(it)}
                        learning.edit().putString("customButtonGroups",updated.toString()).putString("hiddenHomeControls",h.toString()).apply()
                        edit.dismiss();render();sendBroadcast(Intent(ClickAccessibilityService.SHOW_CONTROLS).setPackage(packageName))
                    }
                    edit.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                        val kept=JSONArray();for(n in 0 until groups.length())if(n!=index)kept.put(groups.getJSONObject(n))
                        val hidden=mutableSetOf<String>()
                        for(n in 0 until kept.length()){
                            val g=kept.getJSONObject(n);if(g.optBoolean("home",false)){
                                val cs=g.optJSONArray("controls")?:JSONArray()
                                for(k in 0 until cs.length())if(cs.optString(k) in homeControlActions.keys)hidden.add(cs.optString(k))
                            }
                        }
                        val h=JSONArray();hidden.forEach{h.put(it)}
                        learning.edit().putString("customButtonGroups",kept.toString()).putString("hiddenHomeControls",h.toString()).apply()
                        edit.dismiss();render();sendBroadcast(Intent(ClickAccessibilityService.SHOW_CONTROLS).setPackage(packageName))
                    }
                }
                edit.show()
            }.setNegativeButton("إغلاق",null).show()
    }


    private fun customButtonLabels(): JSONObject = try { JSONObject(learning.getString("uiButtonLabels","{}").orEmpty()) } catch (_:Exception) { JSONObject() }
    private fun customHomeButtonColors(): JSONObject = try { JSONObject(learning.getString("homeButtonColors","{}").orEmpty()) } catch (_:Exception) { JSONObject() }

    private fun showIndividualButtonEditor() {
        val floating = listOf("الخطوات والتحكم","فتح من خطوة أو مسار","تشغيل آخر خطوة","تشغيل المسار بالكامل","إيقاف مؤقت / استئناف المسار","تسجيل الخطوة التالية","تسجيل نقرة مطولة","خطوة سحب يدوي","استبدال خطوة برقم","إضافة خطوة لصق من الكلمات المحفوظة أو عشوائي","إعداد تمرير للمسار","إضافة تخطي داخل المسار","إضافة نقرات متعددة للمسار","توليد ولصق نص عشوائي أو مخصص","كلمات محفوظة للصق","بدء مسار جديد","اختيار مسار محفوظ","تشغيل من الخطوة الحالية","تشغيل من التكرار رقم","أوامر المساعد الذكي","التطبيقات الأخيرة","الرئيسية","رجوع","الإشعارات","وضع الطيران","فتح التطبيق","تصغير الأزرار","تكبير الأزرار","إغلاق القائمة","تشغيل/إيقاف رصد الخطوة التالية","ترتيب الأزرار","تخصيص القائمة والمجموعات")
        val labels=(homeControlActions.keys.toList()+floating).distinct()
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this,android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("اختر الزر المراد تخصيصه").setItems(labels.toTypedArray()) { _, index ->
                val key=labels[index]
                val names=customButtonLabels()
                val labelInput=EditText(this).apply{setText(names.optString(key,key));hint="النص الذي يظهر على الزر";setTextColor(white)}
                val savedGlyphs=try{JSONObject(learning.getString("floatingButtonGlyphs","{}").orEmpty())}catch(_:Exception){JSONObject()}
                val iconInput=EditText(this).apply{setText(savedGlyphs.optString(key,""));hint="رمز الزر العائم";setTextColor(white)}
                val colorNames=arrayOf("افتراضي","بنفسجي","سماوي","أخضر","برتقالي","وردي","كحلي","أسود","أبيض")
                val colors=intArrayOf(Color.TRANSPARENT,Color.rgb(111,74,230),Color.rgb(34,176,220),Color.rgb(20,160,110),Color.rgb(220,140,40),Color.rgb(190,80,140),Color.rgb(25,40,70),Color.BLACK,Color.WHITE)
                var colorIndex=0
                var customButtonColor:Int?=null
                val hexColorButton=Button(this).apply{
                    text="لون مخصص HEX";isAllCaps=false
                    setOnClickListener{
                        val hex=EditText(this@MainActivity).apply{hint="#RRGGBB";setTextColor(white);setHintTextColor(muted);setSingleLine(true)}
                        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this@MainActivity,android.R.style.Theme_Material_Dialog_Alert)).setTitle("لون الزر المخصص").setView(hex)
                            .setNegativeButton("إلغاء",null).setPositiveButton("تطبيق",null).create().also{d->
                                d.setOnShowListener{d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
                                    try{customButtonColor=Color.parseColor(hex.text.toString().trim());colorIndex=0;d.dismiss();text="لون مخصص تم اختياره"}
                                    catch(_:Exception){hex.error="اكتب مثل #6750A4"}
                                }}
                            }.show()
                    }
                }
                val cornerSeek=SeekBar(this).apply{
                    max=32
                    val radii=try{JSONObject(learning.getString("homeButtonCornerRadii","{}").orEmpty())}catch(_:Exception){JSONObject()}
                    progress=radii.optInt(key,learning.getInt("uiButtonCornerRadius",14)).coerceIn(0,32)
                }
                val hasCustomRadius=try{JSONObject(learning.getString("homeButtonCornerRadii","{}").orEmpty()).has(key)}catch(_:Exception){false}
                val useGlobalRadius=CheckBox(this).apply{text="استخدام الاستدارة العامة";setTextColor(white);isChecked=!hasCustomRadius}
                val body=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(8),dp(12),dp(8));addView(labelInput);addView(iconInput);addView(hexColorButton);addView(TextView(this@MainActivity).apply{text="استدارة هذا الزر";setTextColor(white)});addView(cornerSeek);addView(useGlobalRadius)}
                val dialog=ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this,android.R.style.Theme_Material_Dialog_Alert))
                    .setTitle("تخصيص: "+key).setView(body)
                    .setNeutralButton("لون الزر",null).setNegativeButton("إلغاء",null).setPositiveButton("حفظ",null).create()
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this,android.R.style.Theme_Material_Dialog_Alert)).setTitle("لون الزر").setItems(colorNames) { _, which -> colorIndex=which }.setNegativeButton("رجوع",null).show()
                    }
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val updatedLabels=customButtonLabels().put(key,labelInput.text.toString().trim().ifBlank{key})
                        val glyphs=try{JSONObject(learning.getString("floatingButtonGlyphs","{}").orEmpty())}catch(_:Exception){JSONObject()}
                        val glyphText=iconInput.text.toString().trim();if(glyphText.isBlank())glyphs.remove(key)else glyphs.put(key,glyphText)
                        val homeColors=customHomeButtonColors()
                        val floatingColors=try{JSONObject(learning.getString("floatingTileColors","{}").orEmpty())}catch(_:Exception){JSONObject()}
                        val homeRadii=try{JSONObject(learning.getString("homeButtonCornerRadii","{}").orEmpty())}catch(_:Exception){JSONObject()}
                        val floatingRadii=try{JSONObject(learning.getString("floatingTileCornerRadii","{}").orEmpty())}catch(_:Exception){JSONObject()}
                        if(customButtonColor!=null){homeColors.put(key,customButtonColor!!);floatingColors.put(key,customButtonColor!!)}else if(colorIndex==0){homeColors.remove(key);floatingColors.remove(key)}else{homeColors.put(key,colors[colorIndex]);floatingColors.put(key,colors[colorIndex])}
                        if(useGlobalRadius.isChecked){homeRadii.remove(key);floatingRadii.remove(key)}else{homeRadii.put(key,cornerSeek.progress);floatingRadii.put(key,cornerSeek.progress)}
                        learning.edit().putString("uiButtonLabels",updatedLabels.toString()).putString("floatingButtonGlyphs",glyphs.toString())
                            .putString("homeButtonColors",homeColors.toString()).putString("floatingTileColors",floatingColors.toString())
                            .putString("homeButtonCornerRadii",homeRadii.toString()).putString("floatingTileCornerRadii",floatingRadii.toString()).apply()
                        dialog.dismiss();render();sendBroadcast(Intent(ClickAccessibilityService.SHOW_CONTROLS).setPackage(packageName))
                    }
                }
                dialog.show()
            }.setNegativeButton("إغلاق",null).show()
    }

    private fun showAppSettingsDialog() {
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(8), dp(10), dp(8)); layoutDirection = View.LAYOUT_DIRECTION_RTL }
        content.addView(title("التحكم في مظهر التطبيق بالكامل"))
        content.addView(note("تُحفظ الإعدادات وتُطبق على صفحات التطبيق وأزراره وحقول الكتابة."))
        val fontScale = learning.getFloat("uiFontScale", 1f).coerceIn(0.75f, 1.6f)
        val fontLabel = TextView(this).apply { textSize = sp(13f); setTextColor(textColor("uiPrimaryTextColor", white)); gravity = Gravity.CENTER }
        fontLabel.text = "حجم الخط: " + "%.0f".format(fontScale * 100) + "%"
        val fontSeek = SeekBar(this).apply { max = 85; progress = ((fontScale - 0.75f) * 100f).toInt().coerceIn(0, 85); setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) { val scale = (0.75f + progress / 100f).coerceIn(0.75f, 1.6f); fontLabel.text = "حجم الخط: " + "%.0f".format(scale * 100) + "%" }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        }) }
        content.addView(fontLabel, full()); content.addView(fontSeek, full()); content.addView(space(8))
        val buttonScale = learning.getFloat("uiButtonScale", 1f).coerceIn(0.7f, 1.5f)
        val buttonLabel = TextView(this).apply { textSize = sp(13f); setTextColor(textColor("uiPrimaryTextColor", white)); gravity = Gravity.CENTER }
        buttonLabel.text = "حجم الأزرار: " + "%.0f".format(buttonScale * 100) + "%"
        val buttonSeek = SeekBar(this).apply { max = 80; progress = ((buttonScale - 0.7f) * 100f).toInt().coerceIn(0, 80); setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) { val scale = (0.7f + progress / 100f).coerceIn(0.7f, 1.5f); buttonLabel.text = "حجم الأزرار: " + "%.0f".format(scale * 100) + "%" }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        }) }
        content.addView(buttonLabel, full()); content.addView(buttonSeek, full()); content.addView(space(10))
        content.addView(title("ألوان النصوص"))
        val palette = intArrayOf(Color.WHITE, Color.rgb(245,247,255), Color.rgb(120,220,255), Color.rgb(255,220,120), Color.rgb(180,255,190), Color.rgb(255,170,190), Color.rgb(210,190,255), Color.rgb(30,30,30))
        val names = arrayOf("أبيض","أبيض ناعم","سماوي","ذهبي","أخضر فاتح","وردي","بنفسجي فاتح","أسود")
        fun colorChoice(label: String, key: String) { content.addView(action(label, panel2) {
            ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle("اختر " + label).setItems(names) { _, which ->
                learning.edit().putInt(key, palette[which]).apply(); Toast.makeText(this, "تم حفظ لون " + label, Toast.LENGTH_SHORT).show(); render()
            }.setNegativeButton("إلغاء", null).show()
        }, full()) }
        colorChoice("لون النص الأساسي", "uiPrimaryTextColor"); colorChoice("لون النص الثانوي", "uiSecondaryTextColor"); colorChoice("لون الكتابة على الأزرار", "uiButtonTextColor")
        colorChoice("لون خلفية أزرار الرئيسية", "uiButtonBackgroundColor")
        fun customHexColor(label:String,key:String,floating:Boolean=false){
            content.addView(action("لون مخصص HEX — "+label,panel2){
                val field=EditText(this).apply{hint="#RRGGBB أو #AARRGGBB";setTextColor(white);setHintTextColor(muted);setSingleLine(true)}
                ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this,android.R.style.Theme_Material_Dialog_Alert)).setTitle(label).setView(field)
                    .setNegativeButton("إلغاء",null).setPositiveButton("تطبيق",null).create().also{dialog->
                        dialog.setOnShowListener{dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
                            try{
                                val color=Color.parseColor(field.text.toString().trim())
                                learning.edit().putInt(key,color).apply();dialog.dismiss();render()
                                if(floating)sendBroadcast(Intent(ClickAccessibilityService.SHOW_CONTROLS).setPackage(packageName))
                            }catch(_:Exception){field.error="اكتب لونًا صحيحًا مثل #6750A4"}
                        }}
                    }.show()
            },full())
        }
        customHexColor("خلفية التطبيق","uiMainBackgroundColor")
        customHexColor("خلفية البطاقات","uiCardBackgroundColor")
        customHexColor("خلفية الأزرار","uiButtonBackgroundColor")
        customHexColor("لون النص الأساسي","uiPrimaryTextColor")
        customHexColor("لون النص الثانوي","uiSecondaryTextColor")
        customHexColor("لون النص على الأزرار","uiButtonTextColor")
        customHexColor("لون حدود الأزرار","uiBorderColor")
        customHexColor("خلفية القائمة العائمة","uiFloatingBackgroundColor",true)
        colorChoice("لون حدود الأزرار", "uiBorderColor")
        content.addView(action("سمك حدود الأزرار", panel2) {
            val values=(0..5).toList()
            ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this,android.R.style.Theme_Material_Dialog_Alert))
                .setTitle("سمك حدود الأزرار").setItems(values.map{it.toString()+" dp"}.toTypedArray()) { _,which ->
                    learning.edit().putInt("uiBorderWidth",values[which]).apply();render();sendBroadcast(Intent(ClickAccessibilityService.SHOW_CONTROLS).setPackage(packageName))
                }.setNegativeButton("إلغاء",null).show()
        },full())
        content.addView(action("حجم كتابة الأزرار", panel2) {
            val values=(70..160 step 10).toList()
            ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this,android.R.style.Theme_Material_Dialog_Alert))
                .setTitle("حجم كتابة الأزرار").setItems(values.map{it.toString()+"%"}.toTypedArray()) { _,which ->
                    learning.edit().putFloat("uiButtonTextScale",values[which]/100f).apply();render();sendBroadcast(Intent(ClickAccessibilityService.SHOW_CONTROLS).setPackage(packageName))
                }.setNegativeButton("إلغاء",null).show()
        },full())
        content.addView(space(8)); content.addView(title("شكل أزرار القائمة العائمة"))
        content.addView(note("اختر مجموعة الرموز التي تظهر على أزرار القائمة العائمة."))
        content.addView(action("تغيير شكل الرموز — " + arrayOf("الافتراضي","مشغل الوسائط","أسهم مختصرة","إيموجي ملون")[learning.getInt("floatingIconStyle",0).coerceIn(0,3)], panel2) {
            val styles = arrayOf("الافتراضي — الرموز الحالية","مشغل الوسائط — ▶️ ⏩ ⏭️ ⏯️","أسهم مختصرة — ▶ » ⏭ ⏯","إيموجي ملون — 🚀 ⏩ ⏭️ ⏯️")
            ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
                .setTitle("اختر شكل أزرار القائمة العائمة")
                .setItems(styles) { _, which ->
                    learning.edit().putInt("floatingIconStyle", which).apply()
                    sendBroadcast(Intent(ClickAccessibilityService.SHOW_CONTROLS).setPackage(packageName))
                    Toast.makeText(this, "تم تطبيق شكل الأزرار", Toast.LENGTH_SHORT).show()
                }.setNegativeButton("إلغاء", null).show()
        }, full())
        content.addView(space(8)); content.addView(title("تخطيط القائمة العائمة"))
        content.addView(note("تحكم في عدد الأعمدة والمسافات وطريقة عرض أسماء الأزرار."))
        content.addView(action("عدد الأعمدة — " + learning.getInt("floatingColumns",4).coerceIn(1,6), panel2) {
            val values = (1..6).map { it.toString() + " عمود" }.toTypedArray()
            ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
                .setTitle("عدد الأعمدة الرأسية")
                .setItems(values) { _, which ->
                    learning.edit().putInt("floatingColumns", which + 1).apply()
                    sendBroadcast(Intent(ClickAccessibilityService.SHOW_CONTROLS).setPackage(packageName))
                    Toast.makeText(this, "تم تطبيق عدد الأعمدة", Toast.LENGTH_SHORT).show()
                }.setNegativeButton("إلغاء", null).show()
        }, full())
        fun floatingGapChoice(label: String, key: String) {
            val current = learning.getInt(key, 2).coerceIn(0,12)
            content.addView(action(label + " — " + current, panel2) {
                val values = (0..12).map { it.toString() + " dp" }.toTypedArray()
                ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
                    .setTitle(label)
                    .setItems(values) { _, which ->
                        learning.edit().putInt(key, which).apply()
                        sendBroadcast(Intent(ClickAccessibilityService.SHOW_CONTROLS).setPackage(packageName))
                        Toast.makeText(this, "تم حفظ " + label, Toast.LENGTH_SHORT).show()
                    }.setNegativeButton("إلغاء", null).show()
            }, full())
        }
        floatingGapChoice("المسافة الأفقية بين الأزرار", "floatingHorizontalGap")
        floatingGapChoice("المسافة الرأسية بين الصفوف", "floatingVerticalGap")
        content.addView(action(if (learning.getBoolean("floatingShowLabels", true)) "إخفاء أسماء الأزرار" else "إظهار أسماء الأزرار", panel2) {
            val show = !learning.getBoolean("floatingShowLabels", true)
            learning.edit().putBoolean("floatingShowLabels", show).apply()
            sendBroadcast(Intent(ClickAccessibilityService.SHOW_CONTROLS).setPackage(packageName))
            Toast.makeText(this, if (show) "تم إظهار أسماء الأزرار" else "تم إخفاء أسماء الأزرار", Toast.LENGTH_SHORT).show()
            render()
        }, full())
        content.addView(space(8)); content.addView(title("استوديو التخصيص الشامل"))
        content.addView(action("إنشاء أيقونة / مجموعة أزرار", accent) { showCustomGroupEditor() }, full())
        content.addView(action("تعديل نص أو رمز أو لون زر منفرد", panel2) { showIndividualButtonEditor() }, full())
        content.addView(action("إدارة المجموعات وإخراج الأزرار أو حذفها", panel2) { manageCustomGroups() }, full())
        content.addView(action("لون خلفية التطبيق", panel2) {
            val names = arrayOf("كحلي","أزرق داكن","بنفسجي","سماوي","أخضر","أسود","أبيض")
            val colors = intArrayOf(Color.rgb(8,13,30),Color.rgb(20,45,80),Color.rgb(55,30,100),Color.rgb(20,120,160),Color.rgb(10,90,65),Color.BLACK,Color.WHITE)
            ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle("خلفية التطبيق").setItems(names) { _, which -> learning.edit().putInt("uiMainBackgroundColor", colors[which]).apply(); render() }.setNegativeButton("إلغاء",null).show()
        }, full())
        content.addView(action("لون خلفية البطاقات", panel2) {
            val names = arrayOf("كحلي","أزرق داكن","بنفسجي","سماوي","أخضر","أسود","أبيض")
            val colors = intArrayOf(Color.rgb(8,13,30),Color.rgb(20,45,80),Color.rgb(55,30,100),Color.rgb(20,120,160),Color.rgb(10,90,65),Color.BLACK,Color.WHITE)
            ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle("خلفية البطاقات").setItems(names) { _, which -> learning.edit().putInt("uiCardBackgroundColor", colors[which]).apply(); render() }.setNegativeButton("إلغاء",null).show()
        }, full())
        content.addView(action("خلفية القائمة العائمة", panel2) {
            val names = arrayOf("كحلي","أزرق","بنفسجي","أخضر","أسود")
            val colors = intArrayOf(Color.rgb(8,13,30),Color.rgb(20,45,80),Color.rgb(55,30,100),Color.rgb(10,75,65),Color.BLACK)
            ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle("خلفية القائمة العائمة").setItems(names) { _, which -> learning.edit().putInt("uiFloatingBackgroundColor", colors[which]).apply(); sendBroadcast(Intent(ClickAccessibilityService.SHOW_CONTROLS).setPackage(packageName)) }.setNegativeButton("إلغاء",null).show()
        }, full())
        content.addView(action("لون أزرار القائمة العائمة", panel2) {
            val names=arrayOf("ألوان افتراضية متنوعة","بنفسجي","سماوي","أخضر","برتقالي","وردي","كحلي","أسود")
            val colors=intArrayOf(Color.TRANSPARENT,Color.rgb(111,74,230),Color.rgb(34,176,220),Color.rgb(20,160,110),Color.rgb(220,140,40),Color.rgb(190,80,140),Color.rgb(25,40,70),Color.BLACK)
            ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this,android.R.style.Theme_Material_Dialog_Alert)).setTitle("لون أزرار القائمة").setItems(names) { _, which ->
                val edit=learning.edit(); if(which==0) edit.remove("floatingTileColor") else edit.putInt("floatingTileColor",colors[which]); edit.apply()
                sendBroadcast(Intent(ClickAccessibilityService.SHOW_CONTROLS).setPackage(packageName))
            }.setNegativeButton("إلغاء",null).show()
        }, full())
        content.addView(action("استدارة أزرار القائمة العائمة", panel2) {
            val values=(0..32 step 4).toList()
            ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this,android.R.style.Theme_Material_Dialog_Alert)).setTitle("استدارة أزرار القائمة").setItems(values.map { it.toString()+" dp" }.toTypedArray()) { _, which -> learning.edit().putInt("floatingTileCornerRadius",values[which]).apply(); sendBroadcast(Intent(ClickAccessibilityService.SHOW_CONTROLS).setPackage(packageName)) }.setNegativeButton("إلغاء",null).show()
        }, full())
        content.addView(action("استدارة الأزرار", panel2) {
            val values = (0..32 step 4).toList()
            ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle("استدارة الأزرار").setItems(values.map { it.toString() + " dp" }.toTypedArray()) { _, which -> learning.edit().putInt("uiButtonCornerRadius", values[which]).apply(); render() }.setNegativeButton("إلغاء",null).show()
        }, full())
        content.addView(action("نوع الخط", panel2) {
            val labels=arrayOf("Sans عادي","Sans مكثف","Serif كلاسيكي","Monospace ثابت")
            val values=arrayOf("sans-serif","sans-serif-condensed","serif","monospace")
            val current=learning.getString("uiFontFamily","sans-serif") ?: "sans-serif"
            ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this,android.R.style.Theme_Material_Dialog_Alert)).setTitle("نوع الخط").setItems(labels) { _, which -> learning.edit().putString("uiFontFamily",values[which]).apply();render();sendBroadcast(Intent(ClickAccessibilityService.SHOW_CONTROLS).setPackage(packageName)) }.setNegativeButton("إلغاء",null).show()
        },full())
        content.addView(action("وزن الخط", panel2) {
            val values = arrayOf("عادي","متوسط","عريض")
            ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle("وزن الخط").setItems(values) { _, which -> learning.edit().putInt("uiFontWeight", which).apply(); render() }.setNegativeButton("إلغاء",null).show()
        }, full())
        content.addView(action("استعادة المظهر الافتراضي", panel2) {
            val keys = arrayOf("uiFontScale","uiButtonScale","uiPrimaryTextColor","uiSecondaryTextColor","uiButtonTextColor","uiButtonBackgroundColor","uiButtonTextScale","uiBorderWidth","uiFontFamily","uiButtonCornerRadius","uiBorderColor","uiFontWeight","uiMainBackgroundColor","uiCardBackgroundColor","uiDialogBackgroundColor","uiFloatingBackgroundColor","uiButtonLabels","floatingButtonGlyphs","homeButtonColors","floatingTileColors","homeButtonCornerRadii","floatingTileCornerRadii")
            val edit = learning.edit(); keys.forEach { edit.remove(it) }; edit.apply(); render(); sendBroadcast(Intent(ClickAccessibilityService.SHOW_CONTROLS).setPackage(packageName))
        }, full())
        content.addView(space(8)); content.addView(title("الخلفيات")); showBackgroundSettings(content)
        val scroll = ScrollView(this).apply { addView(content) }
        val dialog = ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle("⚙ إعدادات التطبيق").setView(scroll).setNegativeButton("إغلاق", null).setPositiveButton("حفظ المقاسات", null).create()
        dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val font = (0.75f + fontSeek.progress / 100f).coerceIn(0.75f, 1.6f); val buttons = (0.7f + buttonSeek.progress / 100f).coerceIn(0.7f, 1.5f)
            learning.edit().putFloat("uiFontScale", font).putFloat("uiButtonScale", buttons).apply(); dialog.dismiss(); render(); Toast.makeText(this, "تم تطبيق أحجام الخطوط والأزرار", Toast.LENGTH_SHORT).show()
        } }
        dialog.show(); dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.92f).toInt(), (resources.displayMetrics.heightPixels * 0.86f).toInt())
    }
    private fun showPathIssuesDialog() {
        val prefs = getSharedPreferences("clicknoor_ai_issues", MODE_PRIVATE)
        val issues = try { JSONArray(prefs.getString("issues", "[]").orEmpty()) } catch (_: Exception) { JSONArray() }
        if (issues.length() == 0) {
            ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
                .setTitle("رسائل فشل المسارات والأخطاء")
                .setMessage("لا توجد رسائل أخطاء مسجلة حتى الآن. عند تعثر أي تكرار ستظهر رسالته هنا.")
                .setPositiveButton("حسنًا", null)
                .show()
            return
        }
        val rows = (0 until issues.length()).mapNotNull { index ->
            try { issues.getJSONObject(index) } catch (_: Exception) { null }
        }.reversed()
        val labels = rows.map { issue ->
            val state = when(issue.optString("status")) {
                "needs_confirmation" -> "تحتاج تأكيد"
                "moved" -> "زر منقول"
                else -> "فشل"
            }
            "$state • التكرار ${issue.optInt("cycle")} • الخطوة ${issue.optInt("step")}\n${issue.optString("reason", "خطأ غير محدد")}"
        }.toTypedArray()
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("رسائل فشل المسارات (${rows.size})")
            .setItems(labels) { _, which ->
                val issue = rows[which]
                val time = try {
                    java.text.SimpleDateFormat("yyyy/MM/dd  HH:mm:ss", java.util.Locale.getDefault())
                        .format(java.util.Date(issue.optLong("time")))
                } catch (_: Exception) { "وقت غير معروف" }
                ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
                    .setTitle("تفاصيل المشكلة")
                    .setMessage(
                        "الحالة: " + when(issue.optString("status","failed")) {
                            "needs_confirmation" -> "تحتاج تأكيدك"
                            "failed" -> "فشل مؤكد"
                            "moved" -> "تم اكتشاف زر منقول — سيتم النقر على موضعه الحالي"
                            else -> issue.optString("status")
                        } + "\n" +
                        "التكرار رقم: ${issue.optInt("cycle")}\n" +
                        "الخطوة رقم: ${issue.optInt("step")}\n" +
                        "نوع الخطوة: ${issue.optString("stepType","غير معروف")}\n" +
                        "الهدف: ${issue.optString("target","غير محدد")}\n" +
                        "وصف الخطوة: ${issue.optString("description", "غير متاح")}\n" +
                        "سبب المشكلة: ${issue.optString("reason", "غير محدد")}\n" +
                        "التطبيق الظاهر: ${issue.optString("packageName","غير معروف")}\n" +
                        "آخر حدث من الشاشة: ${issue.optString("lastUiEvent","لا يوجد")}\n" +
                        "تفاصيل الحدث: ${issue.optString("lastUiEventText","")}\n" +
                        "وقت التسجيل: $time\n\n" +
                        "محتوى عناصر الشاشة وقت المشكلة:\n" +
                        issue.optString("screenSnapshot","غير متاح").take(1100)
                    )
                    .setPositiveButton("رجوع") { _, _ -> showPathIssuesDialog() }
                    .show()
            }
            .setPositiveButton("إغلاق", null)
            .setNeutralButton("مسح السجل") { _, _ ->
                prefs.edit().putString("issues", "[]").apply()
                Toast.makeText(this, "تم مسح سجل الأخطاء", Toast.LENGTH_SHORT).show()
                render()
            }
            .show()
    }

    private fun currentSteps(): JSONArray = try {
        JSONArray(learning.getString("steps", "[]").orEmpty())
    } catch (_: Exception) { JSONArray() }

    private fun runCurrentPath() {
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7103)
        }
        val steps = currentSteps()
        if (steps.length() == 0) {
            Toast.makeText(this, "ابدأ مسارًا جديدًا وسجّل خطوة أولاً", Toast.LENGTH_LONG).show()
            return
        }
        val activeName = learning.getString("activeSavedPath", "").orEmpty()
        val savedCounts = try { JSONObject(library.getString("pathRepeatCounts", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
        val cycles = (if (activeName.isNotBlank()) savedCounts.optInt(activeName, learning.getInt("repeatCount", 1)) else learning.getInt("repeatCount", 1)).coerceIn(1, 100000)
        val currentNumber = learning.getInt("currentStepNumber", 1).coerceIn(1, steps.length())
        val currentCycle = if (learning.getBoolean("interruptedRunPending", false)) (learning.getInt("interruptedRunCyclesDone", 0) + 1).coerceIn(1, cycles) else 1
        val input = editField(currentNumber.toString(), InputType.TYPE_CLASS_NUMBER).apply { hint = "رقم الخطوة"; selectAll() }
        val cycleInput = editField(currentCycle.toString(), InputType.TYPE_CLASS_NUMBER).apply { hint = "رقم التكرار"; selectAll() }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(4), dp(10), 0)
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
    private fun saveCurrentPathDialog() {
        val steps = currentSteps()
        if (steps.length() == 0) {
            Toast.makeText(this, "لا توجد خطوات لحفظها", Toast.LENGTH_SHORT).show()
            return
        }
        val input = EditText(this).apply {
            hint = "اسم المسار"
            setText("مسار " + System.currentTimeMillis().toString().takeLast(6))
            setSingleLine(true)
        }
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle("حفظ المسار على الهاتف")
            .setView(input).setNegativeButton("إلغاء", null)
            .setPositiveButton("حفظ") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isBlank()) return@setPositiveButton
                val all = readLibrary()
                all.put(name, steps)
                val counts = try { JSONObject(library.getString("pathRepeatCounts", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
                counts.put(name, learning.getInt("repeatCount", 1).coerceIn(1, 100000))
                library.edit().putString("paths", all.toString()).putString("pathRepeatCounts", counts.toString()).apply()
                learning.edit().putString("activeSavedPath", name).apply()
                Toast.makeText(this, "تم حفظ المسار داخل ClickNoor. اختر مكانًا لحفظ نسخة في تخزين الهاتف.", Toast.LENGTH_LONG).show()
                render()
                exportPath(name)
            }.show()
    }

    private fun readLibrary(): JSONObject = try {
        JSONObject(library.getString("paths", "{}").orEmpty())
    } catch (_: Exception) { JSONObject() }

    private fun pathNames(all: JSONObject = readLibrary()): Array<String> {
        val names = ArrayList<String>()
        val keys = all.keys()
        while (keys.hasNext()) names.add(keys.next())
        return names.sorted().toTypedArray()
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
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle("اختر مسارًا")
            .setItems(names) { _, index -> showPathActions(names[index]) }
            .setNegativeButton("إغلاق", null).show()
    }

    private fun showPathActions(name: String) {
        val options = arrayOf("تحميل المسار الحالي", "تشغيل المسار", "تعديل نقرة داخله", "تصدير إلى ملف", "حذف المسار")
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle(name).setItems(options) { _, which ->
            when (which) {
                0 -> loadPath(name)
                1 -> { loadPath(name, false); runCurrentPath() }
                2 -> showStepEditor(name)
                3 -> exportPath(name)
                4 -> ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setMessage("حذف المسار " + name + "؟")
                    .setNegativeButton("إلغاء", null).setPositiveButton("حذف") { _, _ ->
                        val all = readLibrary(); all.remove(name)
                        val counts = try { JSONObject(library.getString("pathRepeatCounts", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
                        counts.remove(name)
                        library.edit().putString("paths", all.toString()).putString("pathRepeatCounts", counts.toString()).apply()
                        if (learning.getString("activeSavedPath", "") == name) {
                            learning.edit().remove("activeSavedPath").putString("steps", "[]").putInt("stepCount", 0).apply()
                        }
                        Toast.makeText(this, "تم حذف المسار وعدد تكراراته المحفوظ", Toast.LENGTH_SHORT).show()
                        render()
                    }.show()
            }
        }.show()
    }

    private fun loadPath(name: String, notify: Boolean = true) {
        val steps = readLibrary().optJSONArray(name) ?: JSONArray()
        val repeatCounts = try { JSONObject(library.getString("pathRepeatCounts", "{}").orEmpty()) } catch (_: Exception) { JSONObject() }
        val savedRepeatCount = repeatCounts.optInt(name, learning.getInt("repeatCount", 1)).coerceIn(1, 100000)
        learning.edit().putString("steps", steps.toString()).putInt("stepCount", steps.length()).putString("activeSavedPath", name).putInt("repeatCount", savedRepeatCount).apply()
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
        val categories=arrayOf("الجميع","السحب","النظام","النقرات","اللصق")
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this,android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("أقسام تعديل الخطوات")
            .setItems(categories){_,which->showStepEditorCategory(source,savedName,which)}
            .setNegativeButton("إغلاق",null).show()
    }

    private fun showStepEditorCategory(source:JSONArray,savedName:String?,category:Int){
        fun kind(step:JSONObject):Int{
            val type=step.optString("type","").lowercase()
            val action=step.optString("action","").lowercase()
            val combined=type+" "+action+" "+step.optString("description","").lowercase()
            return when{
                listOf("paste","clipboard","text","input","replace","لصق","كتابة").any{combined.contains(it)} -> 4
                listOf("swipe","drag","scroll","touch","سحب","تمرير").any{combined.contains(it)} -> 1
                listOf("home","back","recents","system","notification","airplane","navigation","نظام","رجوع","الرئيسية").any{combined.contains(it)} -> 2
                else -> 3
            }
        }
        val indices=(0 until source.length()).filter{category==0 || kind(source.optJSONObject(it)?:JSONObject())==category}
        if(indices.isEmpty()){
            Toast.makeText(this,"لا توجد خطوات في هذا القسم",Toast.LENGTH_SHORT).show()
            return
        }
        val labels=indices.map{index->
            val step=source.optJSONObject(index)?:JSONObject()
            val type=step.optString("type","خطوة")
            val accessibleName=listOf("targetLabel","text","contentDescription","recognizedImageName","imageLabel","visualLabel")
                .map{step.optString(it).trim()}.firstOrNull{it.isNotBlank()}
            val detail=when{
                accessibleName!=null && accessibleName!="سحب مسجل" -> accessibleName
                step.optBoolean("imageRecognized",false)||step.optBoolean("visualMatch",false)->"متعرف عليها"
                type=="tap"->"نقرة بدون كلمة"
                type=="touch"->"خطوة سحب"
                else->type.ifBlank{"خطوة"}
            }
            "${index+1} ـ ${detail}"
        }.toTypedArray()
        val categoryName=arrayOf("الجميع","السحب","النظام","النقرات","اللصق")[category]
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this,android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("تعديل الخطوات — "+categoryName)
            .setItems(labels){_,which->
                val index=indices[which]
                val step=source.optJSONObject(index)?:JSONObject()
                if(step.optString("type")!="tap") editStepCondition(source,index,step,savedName)
                else editTapStep(source,index,step,savedName)
            }
            .setNeutralButton("الأقسام"){_,_->showStepEditor(savedName)}
            .setNegativeButton("إغلاق",null).show()
    }

    private fun editTapStep(steps: JSONArray, index: Int, step: JSONObject, savedName: String?) {
        val x = editField(step.optDouble("x", 0.0).toString(), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val y = editField(step.optDouble("y", 0.0).toString(), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val count = editField(step.optInt("tapCount", 1).toString(), InputType.TYPE_CLASS_NUMBER)
        val hold = editField(step.optLong("longPressMs", 0L).toString(), InputType.TYPE_CLASS_NUMBER)
        val preDelaySeconds = editField((step.optLong("preDelayMs", 0L) / 1000.0).toString().trimEnd('0').trimEnd('.'), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        preDelaySeconds.hint = "0 = بدون انتظار إضافي"
        val stepEnabled = CheckBox(this).apply {
            text = "✓ تفعيل هذه الخطوة عند تشغيل المسار"
            setTextColor(textColor("uiPrimaryTextColor", white))
            isChecked = step.optBoolean("enabled", true)
        }
        val excludeFromExtraSpeed = CheckBox(this).apply {
            text = "✓ استثناء هذه الخطوة من التسريع العام (تظل 1.0x حتى لو كانت السرعة 5.0x)"
            setTextColor(textColor("uiPrimaryTextColor", white))
            isChecked = step.optBoolean("excludeFromExtraSpeed", false)
        }
        val targetLabel = editField(step.optString("targetLabel"), InputType.TYPE_CLASS_TEXT)
        targetLabel.hint = "مثال: متابعة أو تسجيل الدخول"
        val waitForCover = CheckBox(this).apply {
            text = "انتظر مرور الشريط المغطي على الكلمة ثم انقر عند ظهورها"
            setTextColor(textColor("uiPrimaryTextColor", white))
            isChecked = step.optBoolean("waitForCoverToPass", false)
        }
        val coordinateOnly = CheckBox(this).apply {
            text = "منع الرصد عن هذه الخطوة — نفّذها بالإحداثيات المحفوظة فقط"
            setTextColor(textColor("uiPrimaryTextColor", white))
            isChecked = !step.optBoolean("monitor", true) || step.optBoolean("coordinateOnly", false)
        }
        val skipWord = editField(step.optString("skipIfWordMissing"), InputType.TYPE_CLASS_TEXT)
        skipWord.hint = "مثال: تسجيل الدخول"
        val skipFollowing = editField(step.optInt("skipFollowingCount", 0).toString(), InputType.TYPE_CLASS_NUMBER)
        skipFollowing.hint = "0 = تخطي هذه الخطوة فقط"
        var editDialogRef: AlertDialog? = null
        val saveTapEdits: () -> Boolean = {
            val nx = x.text.toString().toDoubleOrNull()
            val ny = y.text.toString().toDoubleOrNull()
            if (nx == null || ny == null || nx < 0 || ny < 0) {
                Toast.makeText(this, "أدخل إحداثيات صحيحة", Toast.LENGTH_SHORT).show()
                false
            } else {
                val learnedLabel = targetLabel.text.toString().trim()
                if (waitForCover.isChecked && learnedLabel.isBlank()) {
                    Toast.makeText(this, "لا توجد هوية نصية محفوظة لهذا الهدف؛ لا يمكن تفعيل انتظار ظهوره بالاسم", Toast.LENGTH_LONG).show()
                    false
                } else {
                    step.put("x", nx).put("y", ny)
                    .put("tapCount", (count.text.toString().toIntOrNull() ?: 1).coerceIn(1, 20))
                    .put("longPressMs", (hold.text.toString().toLongOrNull() ?: 0L).coerceIn(0L, 5000L))
                    .put("preDelayMs", ((preDelaySeconds.text.toString().toDoubleOrNull() ?: 0.0) * 1000.0).toLong().coerceIn(0L, 120000L))
                    .put("enabled", stepEnabled.isChecked)
                    .put("excludeFromExtraSpeed", excludeFromExtraSpeed.isChecked)
                    .put("targetLabel", learnedLabel)
                    .put("monitor", !coordinateOnly.isChecked)
                    .put("coordinateOnly", coordinateOnly.isChecked || learnedLabel.isBlank())
                    .put("waitForCoverToPass", waitForCover.isChecked && !coordinateOnly.isChecked)
                    .put("skipIfWordMissing", skipWord.text.toString().trim())
                    .put("skipFollowingCount", parseNumber(skipFollowing.text.toString(), 0).coerceIn(0, 100))
                    steps.put(index, step)
                    saveEditedSteps(steps, savedName)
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
            addView(fieldLabel("موضع X")); addView(x)
            addView(fieldLabel("موضع Y")); addView(y)
            addView(fieldLabel("عدد الضغطات")); addView(count)
            addView(fieldLabel("مدة النقرة المطولة (0 = نقرة عادية)")); addView(hold)
            addView(fieldLabel("انتظار قبل تنفيذ هذه النقرة بالثواني (0 إلى 120)")); addView(preDelaySeconds)
            addView(note("هذا الانتظار خاص بهذه الخطوة فقط ويُنفذ قبلها كل مرة، ولا يعتمد على المساعد أو الفاصل العام."))
            addView(stepEnabled)
            addView(note("أزل علامة الصح لتعطيل هذه الخطوة مؤقتًا؛ ستظل محفوظة ويمكن تفعيلها لاحقًا."))
            addView(excludeFromExtraSpeed)
            addView(note("عند وضع علامة الصح، تُنفّذ هذه الخطوة بسرعة 1.0x ثابتة ولا تتأثر بمنزلق السرعة العام حتى 5.0x. بقية الخطوات تظل على السرعة التي اخترتها."))
            addView(note("يتعرّف ClickNoor تلقائيًا على الهدف إذا كان له اسم أو وصف واضح. إذا لم توجد هوية قابلة للتعرّف، يحفظ النقرة بالإحداثيات كما هي دون اختراع اسم."))
            addView(fieldLabel("الاسم الذي تم التقاطه تلقائيًا (للعرض فقط)")); targetLabel.isEnabled = false; addView(targetLabel)
            addView(waitForCover)
            addView(coordinateOnly)
            addView(note("عند تفعيل منع الرصد، لن يبحث التطبيق عن الكلمة أو يحاول نقل النقرة إلى مكان العنصر؛ سينفّذ X وY المحفوظين مباشرة. يتوقف انتظار ظهور الكلمة/مرور الغطاء لهذه الخطوة."))
            addView(fieldLabel("تخطَّ هذه الخطوة إذا لم تظهر الكلمة على الشاشة (اتركه فارغًا لإلغاء الشرط)")); addView(skipWord)
            addView(fieldLabel("عدد الخطوات التالية التي تريد تخطيها معها")); addView(skipFollowing)
            addView(android.widget.Button(this@MainActivity).apply {
                    animateButtonColors(this)
                text = "استبدال هذه الخطوة بحركة جديدة"
                textSize = sp(15f)
                isAllCaps = false
                setOnClickListener {
                    showReplacementGesturePicker(steps, index, savedName)
                }
            })
            addView(android.widget.Button(this@MainActivity).apply {
                    animateButtonColors(this)
                text = "＋ إضافة خطوة بين الخطوات"
                textSize = sp(15f)
                isAllCaps = false
                setOnClickListener { showInsertionGesturePicker(steps, index, savedName) }
            })
            addView(android.widget.Button(this@MainActivity).apply {
                    animateButtonColors(this, Color.rgb(178, 55, 77))
                text = "حذف هذه النقرة"
                textSize = sp(15f)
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
                minOf(dp(390), (resources.displayMetrics.heightPixels * 0.52f).toInt())
            )
        }
        val dialog = ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle("تعديل النقرة رقم " + (index + 1))
            .setView(compactScroll).setNegativeButton("إلغاء", null)
            .setPositiveButton("حفظ التعديل") { _, _ ->
                if (!saveTapEdits()) return@setPositiveButton
                Toast.makeText(this, "تم تعديل الخطوة رقم " + (index + 1), Toast.LENGTH_LONG).show()
                render()
            }.create()
        editDialogRef = dialog
        dialog.setOnShowListener {
            val width = (resources.displayMetrics.widthPixels - dp(40)).coerceAtLeast(dp(260))
            dialog.window?.setBackgroundDrawable(backgroundDrawable("app_dialogs"))
            dialog.window?.setLayout(width, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()
        dialog.window?.setBackgroundDrawable(backgroundDrawable("app_dialogs"))
    }

    private fun openStepEditorAt(steps: JSONArray, index: Int, savedName: String?) {
        if (index !in 0 until steps.length()) return
        val step = steps.optJSONObject(index) ?: return
        if (step.optString("type") == "tap") editTapStep(steps, index, step, savedName)
        else editStepCondition(steps, index, step, savedName)
    }

    private fun saveEditedSteps(steps: JSONArray, savedName: String?) {
        if (savedName == null) {
            learning.edit().putString("steps", steps.toString()).putInt("stepCount", steps.length()).apply()
        } else {
            val all = readLibrary()
            all.put(savedName, steps)
            library.edit().putString("paths", all.toString()).apply()
            if (editingSavedPath == savedName) {
                learning.edit().putString("steps", steps.toString()).putInt("stepCount", steps.length()).apply()
            }
        }
    }

    private fun showInsertionGesturePicker(steps: JSONArray, index: Int, savedName: String?) {
        val options = arrayOf("نقرة عادية", "ضغطة مطولة", "سحب أو تمرير")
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

    private fun editStepCondition(steps: JSONArray, index: Int, step: JSONObject, savedName: String?) {
        val word = editField(step.optString("skipIfWordMissing"), InputType.TYPE_CLASS_TEXT)
        word.hint = "مثال: متابعة"
        val skipFollowing = editField(step.optInt("skipFollowingCount", 0).toString(), InputType.TYPE_CLASS_NUMBER)
        skipFollowing.hint = "0 = تخطي هذه الخطوة فقط"
        val stepEnabled = CheckBox(this).apply {
            text = "✓ تفعيل هذه الخطوة عند تشغيل المسار"
            setTextColor(textColor("uiPrimaryTextColor", white))
            isChecked = step.optBoolean("enabled", true)
        }
        val excludeFromExtraSpeed = CheckBox(this).apply {
            text = "✓ استثناء هذه الخطوة من التسريع العام (تظل 1.0x حتى لو كانت السرعة 5.0x)"
            setTextColor(textColor("uiPrimaryTextColor", white))
            isChecked = step.optBoolean("excludeFromExtraSpeed", false)
        }
        var conditionDialogRef: AlertDialog? = null
        val saveCondition: () -> Unit = {
            step.put("enabled", stepEnabled.isChecked)
                .put("excludeFromExtraSpeed", excludeFromExtraSpeed.isChecked)
                .put("skipIfWordMissing", word.text.toString().trim())
                .put("skipFollowingCount", parseNumber(skipFollowing.text.toString(), 0).coerceIn(0, 100))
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
                    animateButtonColors(this, Color.rgb(190, 48, 76))
                text = "حذف هذه الخطوة"
                textSize = sp(15f)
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
            addView(stepEnabled)
            addView(note("أزل علامة الصح لتعطيل هذه الخطوة مؤقتًا دون حذفها من المسار."))
            addView(excludeFromExtraSpeed)
            addView(note("عند وضع علامة الصح، تُنفّذ هذه الخطوة بسرعة 1.0x ثابتة ولا تتأثر بمنزلق السرعة العام حتى 5.0x. بقية الخطوات تظل على السرعة التي اخترتها."))
            addView(fieldLabel("تخطَّ هذه الخطوة إذا لم تظهر الكلمة التالية على الشاشة"))
            addView(word)
            addView(fieldLabel("عدد الخطوات التالية التي تريد تخطيها معها"))
            addView(skipFollowing)
            addView(note("إذا كانت الكلمة موجودة ينفذ ClickNoor الخطوة، وإذا لم يجدها يتخطى هذه الخطوة والعدد التالي الذي تحدده. اترك الكلمة فارغة لإلغاء الشرط."))
        }
        conditionDialogRef = ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert)).setTitle("تعديل الخطوة " + (index + 1))
            .setView(form).setNegativeButton("إلغاء", null)
            .setPositiveButton("حفظ التعديل") { _, _ ->
                saveCondition()
                Toast.makeText(this, "تم حفظ تعديل الخطوة", Toast.LENGTH_SHORT).show()
                render()
            }.create().also { it.show(); it.window?.setBackgroundDrawable(backgroundDrawable("app_dialogs")) }
    }

    private fun parseNumber(value: String, fallback: Int): Int {
        val normalized = value.trim()
            .replace('٠','0').replace('١','1').replace('٢','2').replace('٣','3')
            .replace('٤','4').replace('٥','5').replace('٦','6').replace('٧','7')
            .replace('٨','8').replace('٩','9')
            .replace('۰','0').replace('۱','1').replace('۲','2').replace('۳','3')
            .replace('۴','4').replace('۵','5').replace('۶','6').replace('۷','7')
            .replace('۸','8').replace('۹','9')
        return normalized.toIntOrNull() ?: fallback
    }

    private fun editField(value: String, type: Int) = EditText(this).apply {
        setText(value); inputType = type; textSize = sp(16f)
        setTextColor(textColor("uiPrimaryTextColor", white)); setHintTextColor(textColor("uiSecondaryTextColor", muted))
        textSize = sp(16f)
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
        text = value; textSize = sp(10f); typeface = when(learning.getInt("uiFontWeight",2).coerceIn(0,2)){0->Typeface.DEFAULT;1->Typeface.create(learning.getString("uiFontFamily","sans-serif-medium") ?: "sans-serif-medium",Typeface.NORMAL);else->Typeface.create(learning.getString("uiFontFamily","sans-serif") ?: "sans-serif",Typeface.BOLD)}; setTextColor(textColor("uiSecondaryTextColor", muted)); setPadding(0, dp(4), 0, dp(2))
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

    private fun exportPath(name: String) {
        val steps = readLibrary().optJSONArray(name) ?: JSONArray()
        if (steps.length() == 0) {
            Toast.makeText(this, "المسار لا يحتوي على خطوات", Toast.LENGTH_SHORT).show()
            return
        }
        exportJson = JSONObject().put("format", "clicknoor-path-v1").put("name", name).put("steps", steps).toString(2)
        exportName = name.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json"
        showExportFileNameDialog()
    }

    private fun showExportFileNameDialog() {
        val input = editField(exportName.removeSuffix(".json"), InputType.TYPE_CLASS_TEXT)
        ThemedAppAlertBuilder(android.view.ContextThemeWrapper(this, android.R.style.Theme_Material_Dialog_Alert))
            .setTitle("اسم ملف التصدير")
            .setView(input)
            .setNegativeButton("إلغاء", null)
            .setPositiveButton("اختيار مجلد الحفظ") { _, _ ->
                val base = input.text.toString().trim().ifBlank { "ClickNoor-path" }
                exportName = if (base.endsWith(".json", true)) base else "$base.json"
                if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
                    showPhoneFileBrowser()
                    return@setPositiveButton
                }
                if (Build.VERSION.SDK_INT in 23..29 &&
                    checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 7103)
                    return@setPositiveButton
                }
                browseExportDirectory(Environment.getExternalStorageDirectory())
            }.show()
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
            }
        } else Toast.makeText(this, "لم يتم منح إذن التخزين", Toast.LENGTH_LONG).show()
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
                } catch (_: Exception) {
                    Toast.makeText(this, "تعذر قراءة الملف أو أنه غير صالح", Toast.LENGTH_LONG).show()
                }
            }.show()
    }

    private fun importPathContent(raw: String) {
        val rootValue = org.json.JSONTokener(raw).nextValue()
        val parsed = rootValue as? JSONObject
        val steps = if (rootValue is JSONArray) rootValue else parsed?.optJSONArray("steps") ?: JSONArray()
        val name = parsed?.optString("name").orEmpty().ifBlank { "مسار مستورد " + System.currentTimeMillis().toString().takeLast(5) }
        if (steps.length() == 0) throw IllegalArgumentException("الملف لا يحتوي على خطوات")
        val all = readLibrary()
        all.put(name, steps)
        library.edit().putString("paths", all.toString()).apply()
        learning.edit().putString("steps", steps.toString()).putInt("stepCount", steps.length()).apply()
        Toast.makeText(this, "تم استيراد " + name + " (" + steps.length() + " خطوة)", Toast.LENGTH_LONG).show()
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
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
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
        setPadding(dp(8), dp(7), dp(8), dp(7))
        background = backgroundDrawable("cards")
        elevation = dp(3).toFloat()
    }

    private fun title(value: String) = TextView(this).apply {
        text = value; textSize = sp(15f); typeface = when(learning.getInt("uiFontWeight",2).coerceIn(0,2)){0->Typeface.create(learning.getString("uiFontFamily","sans-serif") ?: "sans-serif",Typeface.NORMAL);1->Typeface.create(learning.getString("uiFontFamily","sans-serif") ?: "sans-serif",Typeface.BOLD);else->Typeface.create(learning.getString("uiFontFamily","sans-serif") ?: "sans-serif",Typeface.BOLD)}
        setTextColor(textColor("uiPrimaryTextColor", white)); setPadding(0, 0, 0, dp(8))
    }

    private fun note(value: String) = TextView(this).apply {
        text = value; textSize = sp(10f); typeface = when(learning.getInt("uiFontWeight",2).coerceIn(0,2)){0->Typeface.DEFAULT;1->Typeface.create("sans-serif-medium",Typeface.NORMAL);else->Typeface.DEFAULT_BOLD}; setTextColor(textColor("uiSecondaryTextColor", muted))
        setPadding(0, 0, 0, dp(12))
    }

    private var nextAnimatedButtonPalette = 0

    private fun animateButtonColors(button: android.widget.Button, base: Int? = null) {
        val hue = (nextAnimatedButtonPalette++ * 47f) % 360f
        val startColor = base ?: Color.HSVToColor(floatArrayOf(hue, 0.74f, 0.88f))
        val endColor = if (base == null) Color.HSVToColor(floatArrayOf((hue + 24f) % 360f, 0.68f, 0.96f))
            else Color.rgb((Color.red(base) * 0.62f).toInt(), (Color.green(base) * 0.62f).toInt(), (Color.blue(base) * 0.62f).toInt())
        button.setTextColor(textColor("uiButtonTextColor", Color.WHITE))
        button.minimumHeight = dp((34 * uiButtonScale()).toInt().coerceAtLeast(24))
        button.setPadding(dp((6 * uiButtonScale()).toInt()), dp((3 * uiButtonScale()).toInt()),
            dp((6 * uiButtonScale()).toInt()), dp((3 * uiButtonScale()).toInt()))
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
            override fun onViewAttachedToWindow(v: View) { if(!hasCustomButtonColor)animator.start() }
            override fun onViewDetachedFromWindow(v: View) { animator.cancel() }
        })
    }

    private var nextActionButtonColor = 0
    private fun action(value: String, color: Int, run: () -> Unit) = Button(this).apply {
        text = customButtonLabels().optString(value,value); isAllCaps = false; textSize = buttonSp(11f * learning.getFloat("uiButtonTextScale",1f).coerceIn(0.7f,1.6f))
        typeface = when(learning.getInt("uiFontWeight",2).coerceIn(0,2)){0->Typeface.create(learning.getString("uiFontFamily","sans-serif") ?: "sans-serif",Typeface.NORMAL);1->Typeface.create(learning.getString("uiFontFamily","sans-serif") ?: "sans-serif",Typeface.BOLD);else->Typeface.create(learning.getString("uiFontFamily","sans-serif") ?: "sans-serif",Typeface.BOLD)}; setTextColor(textColor("uiButtonTextColor", Color.WHITE))
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        hsv[0] = (hsv[0] + nextActionButtonColor++ * 41f) % 360f
        val uniqueColor = customHomeButtonColors().optInt(value,learning.getInt("uiButtonBackgroundColor",Color.HSVToColor(hsv)))
        val gradient = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(uniqueColor, Color.rgb((Color.red(uniqueColor) * .72f).toInt(), (Color.green(uniqueColor) * .72f).toInt(), (Color.blue(uniqueColor) * .72f).toInt()))).apply {
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), Color.argb(65, 255, 255, 255))
        }
        if (learning.contains("uiButtonBackgroundColor")) {
            val custom = learning.getInt("uiButtonBackgroundColor", uniqueColor)
            gradient.setColors(intArrayOf(custom, custom))
        }
        val perButtonRadius=try{JSONObject(learning.getString("homeButtonCornerRadii","{}").orEmpty()).optInt(value,-1)}catch(_:Exception){-1}
        gradient.cornerRadius = dp((if(perButtonRadius>=0)perButtonRadius else learning.getInt("uiButtonCornerRadius",14)).coerceIn(0,32)).toFloat()
        gradient.setStroke(dp(learning.getInt("uiBorderWidth",1).coerceIn(0,5)),learning.getInt("uiBorderColor",Color.argb(65,255,255,255)))
        background = gradient
        val hasCustomButtonColor=learning.contains("uiButtonBackgroundColor") || customHomeButtonColors().has(value)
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
        minHeight = dp((34 * uiButtonScale()).toInt().coerceAtLeast(24)); minimumHeight = dp((34 * uiButtonScale()).toInt().coerceAtLeast(24))
        setPadding(dp((5 * uiButtonScale()).toInt()), dp((2 * uiButtonScale()).toInt()), dp((5 * uiButtonScale()).toInt()), dp((2 * uiButtonScale()).toInt())); stateListAnimator = null
        if (collectingHomeActions) {
            homeControlActions[value] = run
            if (value in hiddenHomeControlNames()) visibility = View.GONE
        }
        setOnClickListener { run() }
    }

    private fun space(height: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(height)) }
    private fun spaceWidth(width: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(width), 1) }
    private fun full() = LinearLayout.LayoutParams(-1, -2)
    private fun weighted() = LinearLayout.LayoutParams(0, -2, 1f)
}