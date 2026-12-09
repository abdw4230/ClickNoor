package com.clicknoor.app

import android.app.Activity
import android.app.AlertDialog
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.*
import android.text.InputType

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("clicknoor_macros", MODE_PRIVATE) }
    private lateinit var nameField: EditText
    private lateinit var delayField: EditText
    private lateinit var repeatField: EditText
    private lateinit var tapDurationField: EditText
    private lateinit var coordsField: EditText
    private lateinit var targetField: EditText
    private lateinit var imageTargetLabel: TextView
    private var targetImageUri: Uri? = null
    private lateinit var aiCommandField: EditText
    private lateinit var aiRepeatField: EditText
    private lateinit var aiTapIntervalField: EditText
    private lateinit var aiEndpointField: EditText
    private lateinit var aiKeyField: EditText
    private lateinit var aiStatusLabel: TextView
    private var pendingDelay = 1000L
    private var manualClickImageStatus: TextView? = null
    companion object { private const val REQUEST_TARGET_IMAGE = 4101; private const val REQUEST_SCREEN_CAPTURE = 4102; private const val REQUEST_RECORD_CAPTURE = 4103; private const val REQUEST_MANUAL_CLICK_IMAGE = 4104 }
    private lateinit var macroSpinner: Spinner
    private lateinit var macroNames: MutableList<String>
    private lateinit var macroAdapter: ArrayAdapter<String>

    private val bg = Color.rgb(10, 16, 30)
    private val surface = Color.rgb(19, 29, 48)
    private val surface2 = Color.rgb(25, 38, 59)
    private val accent = Color.rgb(20, 184, 166)
    private val textMain = Color.rgb(240, 246, 255)
    private val textMuted = Color.rgb(151, 167, 190)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radius: Int = 18, stroke: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
            if (stroke != 0) setStroke(dp(1), stroke)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            setPadding(dp(18), dp(18), dp(18), dp(28))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = rounded(surface, 22, Color.rgb(37, 58, 78))
        }
        val logo = TextView(this).apply {
            text = "✦"
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = rounded(accent, 16)
        }
        header.addView(logo, LinearLayout.LayoutParams(dp(58), dp(58)))
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
        }
        brand.addView(TextView(this).apply {
            text = "ClickNoor"
            textSize = 23f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textMain)
        })
        brand.addView(TextView(this).apply {
            text = "تحكم ذكي في اللمسات والنقرات"
            textSize = 12f
            setTextColor(textMuted)
        })
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        page.addView(header)
        page.addView(space(14))

        val intro = TextView(this).apply {
            text = "لوحة التحكم"
            textSize = 21f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textMain)
        }
        page.addView(intro)
        page.addView(TextView(this).apply {
            text = "جهّز النقرات واحفظ خطواتك وشغّلها بسهولة."
            textSize = 13f
            setTextColor(textMuted)
            setPadding(0, dp(4), 0, dp(12))
        })

        val settingsCard = card()
        settingsCard.addView(sectionTitle("إعدادات النقر"))
        nameField = field("اسم السيناريو — مثال: المهمة اليومية")
        addField(settingsCard, "اسم السيناريو", nameField)
        delayField = field("1000").apply {
            setText("1000")
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        addField(settingsCard, "الفاصل الزمني بين النقرات (مللي ثانية)", delayField)
        repeatField = field("0 = تشغيل مستمر").apply {
            setText("0")
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        addField(settingsCard, "عدد مرات التكرار (0 = بلا حد)", repeatField)
        tapDurationField = field("60").apply {
            setText("60")
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        addField(settingsCard, "مدة النقرة (مللي ثانية)", tapDurationField)
        coordsField = field("500,900;500,1000").apply { setText("500,900") }
        addField(settingsCard, "نقاط النقر — X,Y;X,Y", coordsField)
        targetField = field("اكتب اسم أو نص الزر")
        addField(settingsCard, "التعرّف على الزر بالاسم (اختياري)", targetField)
        imageTargetLabel = TextView(this).apply {
            text = "اختر صورة مقصوصة للزر نفسه، ويفضل بدون فراغات حوله"
            textSize = 12f
            setTextColor(textMuted)
            setPadding(0, dp(4), 0, dp(8))
        }
        settingsCard.addView(imageTargetLabel)
        settingsCard.addView(actionButton("▧  اختيار صورة الزر", surface2) { chooseTargetImage() }, fullButton())
        settingsCard.addView(space(6))
        settingsCard.addView(actionButton("إزالة صورة الهدف", Color.rgb(90, 66, 78)) {
            targetImageUri = null
            getSharedPreferences("clicknoor_runtime", MODE_PRIVATE).edit().remove("targetImageUri").apply()
            imageTargetLabel.text = "لم يتم اختيار صورة للهدف"
        }, fullButton())
        restoreTargetImage()
        page.addView(settingsCard)
        page.addView(space(14))

        val macrosCard = card()
        macrosCard.addView(sectionTitle("السيناريوهات المحفوظة"))
        macroNames = prefs.all.keys.sorted().toMutableList()
        macroAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, macroNames).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        macroSpinner = Spinner(this).apply {
            adapter = macroAdapter
            background = rounded(surface2, 12)
            setPadding(dp(10), dp(5), dp(10), dp(5))
        }
        macrosCard.addView(macroSpinner, matchWrap())
        macrosCard.addView(space(8))
        val macroActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        macroActions.addView(actionButton("حفظ", accent) { saveMacro() }, weighted())
        macroActions.addView(spaceWidth(8))
        macroActions.addView(actionButton("تحميل", surface2) { loadMacro() }, weighted())
        macroActions.addView(spaceWidth(8))
        macroActions.addView(actionButton("حذف", Color.rgb(115, 48, 62)) { deleteMacro() }, weighted())
        macrosCard.addView(macroActions)
        page.addView(macrosCard)
        page.addView(space(14))

        val runCard = card()
        runCard.addView(sectionTitle("التشغيل والتحكم"))
        runCard.addView(actionButton("▶   بدء النقر التلقائي", accent) {
            val d = delayField.text.toString().toLongOrNull()?.coerceIn(100, 60000) ?: 1000L
            val cycles = repeatField.text.toString().toIntOrNull()?.coerceIn(0, 100000) ?: 0
            val tapDuration = tapDurationField.text.toString().toLongOrNull()?.coerceIn(40, 1000) ?: 60L
            saveRuntimeSettings(d, cycles, tapDuration)
            pendingDelay = d
            if (targetImageUri != null && !ScreenCaptureService.running) {
                val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_SCREEN_CAPTURE)
            } else {
                if (targetImageUri != null && ScreenCaptureService.running) {
                    startService(Intent(this, ScreenCaptureService::class.java).apply {
                        action = ScreenCaptureService.ACTION_UPDATE_TEMPLATE
                        putExtra(ScreenCaptureService.EXTRA_IMAGE_URI, targetImageUri.toString())
                    })
                }
                sendAutomationStart(d, cycles, tapDuration)
            }
        }, fullButton())
        runCard.addView(space(8))
        runCard.addView(actionButton("لوحة التحكم العائمة", surface2) {
            getSharedPreferences("clicknoor_runtime", MODE_PRIVATE).edit()
                .putLong("delay", delayField.text.toString().toLongOrNull() ?: 1000L)
                .putString("points", coordsField.text.toString()).putString("target", targetField.text.toString())
                .putString("targetImageUri", targetImageUri?.toString())
                .putInt("cycles", repeatField.text.toString().toIntOrNull() ?: 0)
                .putLong("tapDuration", tapDurationField.text.toString().toLongOrNull() ?: 60L).apply()
            sendBroadcast(Intent(ClickAccessibilityService.SHOW_CONTROLS).setPackage(packageName))
            toast("تم طلب إظهار لوحة التحكم العائمة")
        }, fullButton())
        runCard.addView(space(8))
        runCard.addView(actionButton("■   إيقاف النقر", Color.rgb(178, 61, 76)) {
            sendBroadcast(Intent(ClickAccessibilityService.STOP).setPackage(packageName))
            toast("تم إرسال أمر الإيقاف")
        }, fullButton())
        page.addView(runCard)
        page.addView(space(14))


        val aiCard = card()
        aiCard.addView(sectionTitle("✦ ClickNoor AI — المساعد الذكي"))
        aiCard.addView(TextView(this).apply {
            text = "اكتب المهمة بالعربية، وسيحلل ClickNoor الشاشة المتاحة ثم يخطط للخطوات وينفذها تلقائيًا."
            textSize = 12f
            setTextColor(textMuted)
            setPadding(0, 0, 0, dp(10))
        })
        aiCommandField = field("مثال: افتح واتساب ثم ابحث عن أحمد واكتب مرحبًا").apply {
            minLines = 3
            maxLines = 5
            gravity = Gravity.TOP or Gravity.RIGHT
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        addField(aiCard, "ما المهمة التي تريد تنفيذها؟", aiCommandField)
        aiRepeatField = field("1").apply {
            setText(getSharedPreferences("clicknoor_ai", MODE_PRIVATE).getInt("repeatCount", 1).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        addField(aiCard, "عدد مرات تنفيذ مسار الذكاء الاصطناعي", aiRepeatField)
        aiTapIntervalField = field("1.0").apply {
            setText(getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).getFloat("tapIntervalSeconds", 1.0f).toString())
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        addField(aiCard, "المدة بين النقرات المتتالية (ثانية)", aiTapIntervalField)
        aiCard.addView(actionButton("⚠  مشكلات المسارات", Color.rgb(171, 82, 57)) {
            showAiIssuesDialog()
        }, fullButton())
        aiCard.addView(space(6))
        aiEndpointField = field("https://api.openai.com/v1/chat/completions").apply {
            setText(getSharedPreferences("clicknoor_ai", MODE_PRIVATE).getString("endpoint", "https://api.openai.com/v1/chat/completions"))
        }
        addField(aiCard, "عنوان واجهة الذكاء الاصطناعي المتوافقة مع OpenAI", aiEndpointField)
        aiKeyField = field("مفتاح API (اختياري — للتخطيط السحابي)").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(getSharedPreferences("clicknoor_ai", MODE_PRIVATE).getString("apiKey", ""))
        }
        addField(aiCard, "مفتاح الاتصال", aiKeyField)
        aiStatusLabel = TextView(this).apply {
            text = "الوضع الهجين: يستخدم التخطيط المحلي عند عدم إدخال مفتاح API."
            textSize = 12f
            setTextColor(textMuted)
            setPadding(0, dp(4), 0, dp(10))
        }
        aiCard.addView(aiStatusLabel)
        aiCard.addView(actionButton("✦  فهم المهمة وتنفيذها تلقائيًا", accent) {
            runAiTask()
        }, fullButton())
        aiCard.addView(space(6))
        aiCard.addView(actionButton("☝  اطلب مني تحديد مكان النقرة على الشاشة", Color.rgb(44, 105, 155)) {
            requestAiTapLocation()
        }, fullButton())
        aiCard.addView(space(6))
        aiCard.addView(actionButton("⤿  إضافة نقرات متعددة للمسار", Color.rgb(38, 132, 119)) {
            val countField = field("2").apply {
                setText("2")
                inputType = InputType.TYPE_CLASS_NUMBER
            }
            val intervalField = field("1.0").apply {
                setText(aiTapIntervalField.text.toString().ifBlank { "1.0" })
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            }
            val form = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(8), dp(20), 0)
                addView(TextView(this@MainActivity).apply {
                    text = "عدد الضغطات (1 إلى 20)"
                    setTextColor(textMain)
                })
                addView(countField, matchWrap())
                addView(space(8))
                addView(TextView(this@MainActivity).apply {
                    text = "المدة بين كل ضغطة والثانية (بالثواني)"
                    setTextColor(textMain)
                })
                addView(intervalField, matchWrap())
            }
            AlertDialog.Builder(this)
                .setTitle("إضافة نقرات متعددة")
                .setView(form)
                .setNegativeButton("إلغاء", null)
                .setPositiveButton("اختيار المكان وإضافة للمسار") { _, _ ->
                    val count = countField.text.toString().toIntOrNull()?.coerceIn(1, 20) ?: 2
                    val seconds = (intervalField.text.toString().toFloatOrNull() ?: 1f).coerceIn(0.1f, 60f)
                    aiTapIntervalField.setText(seconds.toString())
                    getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).edit()
                        .putFloat("tapIntervalSeconds", seconds).apply()
                    sendBroadcast(Intent(ClickAccessibilityService.AI_SELECT_TAP).setPackage(packageName)
                        .putExtra("prompt", "حدد مكان النقرات المتعددة على الشاشة")
                        .putExtra("tapCount", count)
                        .putExtra("tapIntervalMs", (seconds * 1000f).toLong()))
                    aiStatusLabel.text = "حدد موضع النقرات؛ ستضاف " + count + " ضغطات للمسار بالفاصل " + seconds + " ثانية."
                }
                .show()
        }, fullButton())
        aiCard.addView(space(6))
        aiCard.addView(actionButton("＋  بدء مسار تعلم جديد وإظهار الزر العائم", Color.rgb(126, 83, 170)) {
            sendBroadcast(Intent(ClickAccessibilityService.AI_LEARNING_START).setPackage(packageName))
            aiStatusLabel.text = "بدأ تعلم مسار جديد. استخدم الزر العائم لتسجيل كل خطوة بالترتيب."
            toast("ظهر زر تسجيل الخطوة التالية فوق التطبيقات")
        }, fullButton())
        aiCard.addView(space(6))
        aiCard.addView(actionButton("▶  تشغيل المسار الذي تعلمته", accent) {
            val learned = getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).getString("steps", "[]").orEmpty()
            val learnedSteps = try { org.json.JSONArray(learned) } catch (_: Exception) { org.json.JSONArray() }
            if (learnedSteps.length() == 0) {
                toast("سجّل خطوات المسار أولاً من الزر العائم")
            } else {
                val cycles = aiRepeatField.text.toString().toIntOrNull()?.coerceIn(1, 100000) ?: 1
                aiRepeatField.setText(cycles.toString())
                getSharedPreferences("clicknoor_ai", MODE_PRIVATE).edit().putInt("repeatCount", cycles).apply()
                val intervalSeconds = (aiTapIntervalField.text.toString().toFloatOrNull() ?: 1.0f).coerceIn(0.1f, 60f)
                aiTapIntervalField.setText(intervalSeconds.toString())
                getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).edit().putFloat("tapIntervalSeconds", intervalSeconds).apply()
                val intervalMs = (intervalSeconds * 1000f).toLong()
                for (i in 0 until learnedSteps.length()) {
                    val step = learnedSteps.optJSONObject(i) ?: continue
                    if (step.optString("type") == "tap") step.put("tapIntervalMs", intervalMs)
                }
                aiStatusLabel.text = "تشغيل المسار المتعلم: " + learnedSteps.length() + " خطوة × " + cycles + " مرة"
                sendBroadcast(Intent(ClickAccessibilityService.AI_EXECUTE).setPackage(packageName)
                    .putExtra("steps", learnedSteps.toString()).putExtra("cycles", cycles))
            }
        }, fullButton())
        aiCard.addView(space(6))
        aiCard.addView(actionButton("⏭  تشغيل آخر خطوة فقط", Color.rgb(53, 118, 166)) {
            val learned = getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).getString("steps", "[]").orEmpty()
            val steps = try { org.json.JSONArray(learned) } catch (_: Exception) { org.json.JSONArray() }
            if (steps.length() == 0) toast("لا توجد خطوة لتشغيلها")
            else {
                val intervalSeconds = (aiTapIntervalField.text.toString().toFloatOrNull() ?: 1.0f).coerceIn(0.1f, 60f)
                aiTapIntervalField.setText(intervalSeconds.toString())
                getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).edit().putFloat("tapIntervalSeconds", intervalSeconds).apply()
                val last = steps.getJSONObject(steps.length() - 1)
                if (last.optString("type") == "tap") last.put("tapIntervalMs", (intervalSeconds * 1000f).toLong())
                val one = org.json.JSONArray().put(last)
                sendBroadcast(Intent(ClickAccessibilityService.AI_EXECUTE).setPackage(packageName)
                    .putExtra("steps", one.toString()).putExtra("cycles", 1))
                aiStatusLabel.text = "جارٍ تشغيل آخر خطوة منفردة"
            }
        }, fullButton())
        aiCard.addView(space(6))
        aiCard.addView(actionButton("▣  حفظ المسار بالكامل باسم", Color.rgb(112, 83, 164)) {
            saveLearnedPathDialog()
        }, fullButton())
        aiCard.addView(space(6))
        aiCard.addView(actionButton("▤  فتح مسار محفوظ", Color.rgb(55, 112, 139)) {
            loadLearnedPathDialog()
        }, fullButton())
        aiCard.addView(space(6))
        aiCard.addView(actionButton("حفظ إعدادات الاتصال", surface2) {
            getSharedPreferences("clicknoor_ai", MODE_PRIVATE).edit()
                .putString("endpoint", aiEndpointField.text.toString().trim())
                .putString("apiKey", aiKeyField.text.toString().trim()).apply()
            toast("تم حفظ إعدادات الذكاء الاصطناعي على الهاتف")
        }, fullButton())
        page.addView(aiCard)
        page.addView(space(14))

        val recordCard = card()
        recordCard.addView(sectionTitle("مسجل الأحداث"))
        recordCard.addView(TextView(this).apply {
            text = "سجّل نقرات عناصر الواجهة والتمرير الذي تسمح به التطبيقات، ثم اعرض التسجيل أو حاول تشغيله."
            textSize = 12f
            setTextColor(textMuted)
            setPadding(0, 0, 0, dp(12))
        })
        recordCard.addView(actionButton("●   بدء التسجيل بالاسم والصورة", Color.rgb(40, 133, 105)) {
            if (!ScreenCaptureService.running) {
                val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_RECORD_CAPTURE)
            } else {
                sendBroadcast(Intent(ClickAccessibilityService.REC_START).setPackage(packageName))
                toast("بدأ تسجيل أسماء العناصر وصورها")
            }
        }, fullButton())
        recordCard.addView(space(8))
        recordCard.addView(actionButton("＋  إضافة النقرة التالية يدويًا بالاسم والصورة", Color.rgb(44, 105, 155)) {
            showAddManualClickDialog()
        }, fullButton())
        recordCard.addView(space(8))
        recordCard.addView(actionButton("▣  تحديد اسم وصورة أيقونة يدويًا", Color.rgb(92, 86, 150)) {
            showAddManualClickDialog(true)
        }, fullButton())
        recordCard.addView(space(8))
        recordCard.addView(actionButton("إيقاف التسجيل", surface2) {
            sendBroadcast(Intent(ClickAccessibilityService.REC_STOP).setPackage(packageName))
            toast("تم إيقاف التسجيل")
        }, fullButton())
        recordCard.addView(space(8))
        recordCard.addView(actionButton("عرض الأحداث المسجلة", surface2) {
            val events = getSharedPreferences("clicknoor_recording", MODE_PRIVATE)
                .getString("events", "").orEmpty()
            AlertDialog.Builder(this)
                .setTitle("الأحداث المسجلة")
                .setMessage(if (events.isBlank()) "لا توجد أحداث مسجلة بعد. ابدأ التسجيل ثم استخدم التطبيق الآخر." else events)
                .setPositiveButton("حسنًا", null)
                .show()
        }, fullButton())
        recordCard.addView(space(8))
        recordCard.addView(actionButton("⟳   تشغيل التسجيل", accent) {
            val events = getSharedPreferences("clicknoor_recording", MODE_PRIVATE)
                .getString("events", "").orEmpty()
            if (events.isBlank()) {
                toast("سجل بعض الأحداث أولاً")
            } else {
                val interval = delayField.text.toString().toLongOrNull()?.coerceIn(250, 60000) ?: 1000L
                sendBroadcast(Intent(ClickAccessibilityService.REC_PLAY).setPackage(packageName)
                    .putExtra("delay", interval))
                toast("بدأ تشغيل التسجيل — استخدم الزر العائم للإيقاف")
            }
        }, fullButton())
        page.addView(recordCard)
        page.addView(space(14))

        val permissionsCard = card()
        permissionsCard.addView(sectionTitle("إعداد أول مرة"))
        permissionsCard.addView(actionButton("تفعيل خدمة إمكانية الوصول", surface2) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }, fullButton())
        permissionsCard.addView(space(8))
        permissionsCard.addView(actionButton("السماح بالزر العائم", surface2) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }, fullButton())
        page.addView(permissionsCard)
        page.addView(space(14))

        page.addView(TextView(this).apply {
            text = "ClickNoor  •  إصدار تجريبي\nملاحظة: تسجيل الأحداث لا يلتقط كل إحداثيات حركة الإصبع. إعادة التشغيل تعتمد على العناصر التي تتيحها التطبيقات لخدمة إمكانية الوصول."
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(textMuted)
            setPadding(dp(8), dp(10), dp(8), dp(10))
        })

        setContentView(ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            setPadding(0, 0, 0, dp(8))
            addView(page)
        })
    }



    private fun saveLearnedPathDialog() {
        val steps = getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE)
            .getString("steps", "[]").orEmpty()
        val array = try { org.json.JSONArray(steps) } catch (_: Exception) { org.json.JSONArray() }
        if (array.length() == 0) { toast("سجّل خطوة واحدة على الأقل قبل الحفظ"); return }
        val nameInput = EditText(this).apply {
            hint = "مثال: مسار تسجيل الدخول"
            setText("مسار جديد " + java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date()))
            setSingleLine(true)
        }
        AlertDialog.Builder(this).setTitle("حفظ المسار بالكامل")
            .setMessage("سيتم حفظ جميع الخطوات (" + array.length() + ") مع إمكانية تشغيلها لاحقًا.")
            .setView(nameInput)
            .setNegativeButton("إلغاء", null)
            .setPositiveButton("حفظ") { _, _ ->
                val name = nameInput.text.toString().trim()
                if (name.isBlank()) { toast("اكتب اسمًا للمسار"); return@setPositiveButton }
                val store = getSharedPreferences("clicknoor_ai_library", MODE_PRIVATE)
                val all = try { org.json.JSONObject(store.getString("paths", "{}").orEmpty()) } catch (_: Exception) { org.json.JSONObject() }
                all.put(name, array)
                store.edit().putString("paths", all.toString()).apply()
                toast("تم حفظ المسار: " + name)
                aiStatusLabel.text = "تم حفظ " + array.length() + " خطوة باسم " + name
            }.show()
    }

    private fun loadLearnedPathDialog() {
        val store = getSharedPreferences("clicknoor_ai_library", MODE_PRIVATE)
        val all = try { org.json.JSONObject(store.getString("paths", "{}").orEmpty()) } catch (_: Exception) { org.json.JSONObject() }
        val names = (0 until all.length()).map { all.names()?.optString(it).orEmpty() }.filter { it.isNotBlank() }
        if (names.isEmpty()) { toast("لا توجد مسارات محفوظة بعد"); return }
        AlertDialog.Builder(this).setTitle("اختر المسار المحفوظ")
            .setItems(names.toTypedArray()) { _, which ->
                val name = names[which]
                val steps = all.optJSONArray(name) ?: org.json.JSONArray()
                getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).edit()
                    .putString("steps", steps.toString()).putInt("stepCount", steps.length()).apply()
                aiStatusLabel.text = "تم تحميل " + name + " — " + steps.length() + " خطوة. حدد عدد مرات التشغيل ثم اضغط تشغيل المسار."
                toast("تم تحميل المسار: " + name)
            }.setNegativeButton("إغلاق", null).show()
    }


    private fun showAiIssuesDialog() {
        val prefs = getSharedPreferences("clicknoor_ai_issues", MODE_PRIVATE)
        val issues = try { org.json.JSONArray(prefs.getString("issues", "[]").orEmpty()) }
            catch (_: Exception) { org.json.JSONArray() }
        if (issues.length() == 0) {
            val emptyDialog = AlertDialog.Builder(this)
                .setTitle("⚠ مشكلات المسارات")
                .setMessage("لا توجد تعثرات مسجلة حتى الآن.")
                .setPositiveButton("حسنًا", null)
                .create()
            emptyDialog.setOnShowListener { styleAiIssuesDialog(emptyDialog) }
            emptyDialog.show()
            return
        }
        val details = StringBuilder()
        for (i in issues.length() - 1 downTo 0) {
            val item = issues.optJSONObject(i) ?: continue
            val cycle = item.optInt("cycle", 0)
            val step = item.optInt("step", 0)
            val description = item.optString("description", "خطوة غير محددة")
            val reason = item.optString("reason", "تعذر التأكد من اكتمال الخطوة")
            val time = java.text.SimpleDateFormat("yyyy/MM/dd  HH:mm", java.util.Locale.getDefault())
                .format(java.util.Date(item.optLong("time", 0L)))
            details.append("⚠ التكرار رقم ").append(cycle).append(" به مشكلة\n")
                .append("الخطوة: ").append(step).append(" — ").append(description).append("\n")
                .append("السبب: ").append(reason).append("\n")
                .append("الوقت: ").append(time).append("\n")
                .append("────────────────\n")
        }
        val content = TextView(this).apply {
            text = details.toString()
            textSize = 14f
            setTextColor(Color.rgb(242, 246, 252))
            setPadding(dp(18), dp(12), dp(18), dp(12))
            textDirection = View.TEXT_DIRECTION_RTL
            setBackgroundColor(Color.rgb(17, 27, 43))
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.rgb(17, 27, 43))
            addView(content)
            isFillViewport = true
        }
        val issuesDialog = AlertDialog.Builder(this)
            .setTitle("⚠ مشكلات المسارات (" + issues.length() + ")")
            .setView(scroll)
            .setPositiveButton("إغلاق", null)
            .setNeutralButton("مسح السجل") { _, _ ->
                prefs.edit().putString("issues", "[]").apply()
                toast("تم مسح سجل المشكلات")
            }
            .create()
        issuesDialog.setOnShowListener { styleAiIssuesDialog(issuesDialog) }
        issuesDialog.show()
    }

    private fun styleAiIssuesDialog(dialog: AlertDialog) {
        dialog.window?.setBackgroundDrawable(GradientDrawable().apply {
            setColor(Color.rgb(17, 27, 43))
            cornerRadius = dp(18).toFloat()
            setStroke(dp(1), Color.rgb(55, 82, 112))
        })
        dialog.findViewById<TextView>(android.R.id.message)?.setTextColor(Color.rgb(225, 233, 244))
        listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL).forEach { which ->
            dialog.getButton(which)?.apply {
                setTextColor(Color.rgb(125, 205, 220))
                isAllCaps = false
            }
        }
    }

    private fun runAiTask() {
        val command = aiCommandField.text.toString().trim()
        if (command.matches(Regex("(?i).*(اضغط هنا|انقر هنا|حدد مكان النقرة|اختار مكان النقرة).*"))) {
            requestAiTapLocation()
            return
        }
        if (command.isBlank()) {
            toast("اكتب المهمة أولاً")
            return
        }
        getSharedPreferences("clicknoor_ai", MODE_PRIVATE).edit()
            .putString("endpoint", aiEndpointField.text.toString().trim())
            .putString("apiKey", aiKeyField.text.toString().trim()).apply()
        aiStatusLabel.text = "جاري قراءة عناصر الشاشة وتحليل المهمة..."
        val handler = Handler(Looper.getMainLooper())
        var completed = false
        var screenContext = ""
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: android.content.Context?, intent: Intent?) {
                if (completed) return
                completed = true
                screenContext = intent?.getStringExtra("context").orEmpty()
                try { unregisterReceiver(this) } catch (_: Exception) {}
                createAiPlan(command, screenContext)
            }
        }
        try {
            val filter = IntentFilter(ClickAccessibilityService.AI_CONTEXT_RESULT)
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, android.content.Context.RECEIVER_NOT_EXPORTED)
            else @Suppress("DEPRECATION") registerReceiver(receiver, filter)
            sendBroadcast(Intent(ClickAccessibilityService.AI_GET_CONTEXT).setPackage(packageName))
            handler.postDelayed({
                if (!completed) {
                    completed = true
                    try { unregisterReceiver(receiver) } catch (_: Exception) {}
                    createAiPlan(command, "")
                }
            }, 900L)
        } catch (_: Exception) {
            createAiPlan(command, "")
        }
    }

    private fun requestAiTapLocation() {
        aiStatusLabel.text = "المساعد يسألك: أين تريدني أن أنقر؟ انتقل إلى الشاشة المطلوبة واضغط على المكان."
        sendBroadcast(Intent(ClickAccessibilityService.AI_SELECT_TAP).setPackage(packageName)
            .putExtra("prompt", "اضغط مرة واحدة على المكان الذي تريد من ClickNoor النقر عليه"))
        toast("وضع تحديد مكان النقرة جاهز. اضغط على الهدف المطلوب.")
    }

    override fun onResume() {
        super.onResume()
        if (::aiStatusLabel.isInitialized) {
            val result = getSharedPreferences("clicknoor_ai", MODE_PRIVATE)
                .getString("lastInteractiveResult", null)
            if (!result.isNullOrBlank()) aiStatusLabel.text = result
        }
    }

    private fun createAiPlan(command: String, screenContext: String) {
        val key = aiKeyField.text.toString().trim()
        val endpoint = aiEndpointField.text.toString().trim()
        if (key.isNotBlank()) {
            aiStatusLabel.text = "جاري طلب خطة ذكية مع تحليل عناصر الشاشة..."
            AiTaskPlanner.planRemote(command, screenContext, endpoint, key) { result ->
                val remoteSteps = result.getOrNull().orEmpty()
                if (remoteSteps.isNotEmpty()) {
                    executeAiSteps(remoteSteps, "خطة الذكاء الاصطناعي السحابي")
                } else {
                    val local = AiTaskPlanner.planLocal(command)
                    if (local.isNotEmpty()) executeAiSteps(local, "الخطة المحلية الاحتياطية")
                    else aiStatusLabel.text = "لم أتمكن من تكوين خطوات. راجع الأمر أو إعدادات API."
                    result.exceptionOrNull()?.let { aiStatusLabel.text = "تعذر الاتصال بالسحابة؛ تمت محاولة الخطة المحلية. ${it.message ?: ""}" }
                }
            }
        } else {
            val local = AiTaskPlanner.planLocal(command)
            if (local.isEmpty()) {
                aiStatusLabel.text = "لم أتعرف على صيغة المهمة محليًا. أضف مفتاح API لتفعيل التخطيط اللغوي المتقدم."
                toast("الأمر يحتاج إلى اتصال ذكاء اصطناعي أو صياغة أبسط")
            } else executeAiSteps(local, "الخطة المحلية")
        }
    }

    private fun executeAiSteps(steps: List<AiStep>, source: String) {
        val payload = org.json.JSONArray()
        steps.take(20).forEach { payload.put(it.toJson()) }
        val repeatCount = aiRepeatField.text.toString().toIntOrNull()?.coerceIn(1, 100000) ?: 1
        aiRepeatField.setText(repeatCount.toString())
        getSharedPreferences("clicknoor_ai", MODE_PRIVATE).edit().putInt("repeatCount", repeatCount).apply()
        aiStatusLabel.text = "$source — تنفيذ ${steps.size} خطوة × $repeatCount مرة..."
        sendBroadcast(Intent(ClickAccessibilityService.AI_EXECUTE).setPackage(packageName)
            .putExtra("steps", payload.toString()).putExtra("cycles", repeatCount))
        toast("تم إرسال خطة التنفيذ إلى ClickNoor")
    }

    private fun showAddManualClickDialog(isIcon: Boolean = false) {
        getSharedPreferences("clicknoor_recording", MODE_PRIVATE).edit().remove("pending_manual_click_image").apply()
        val nameInput = EditText(this).apply {
            hint = if (isIcon) "اسم الأيقونة أو وظيفتها" else "اسم الزر أو وصفه"
            setSingleLine(true)
            textSize = 15f
        }
        val xInput = EditText(this).apply {
            hint = "X (اختياري)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
            textSize = 14f
        }
        val yInput = EditText(this).apply {
            hint = "Y (اختياري)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
            textSize = 14f
        }
        val imageStatus = TextView(this).apply {
            text = if (isIcon) "لم يتم اختيار صورة الأيقونة" else "لم يتم اختيار صورة للعنصر"
            setTextColor(textMuted)
            textSize = 12f
            setPadding(0, dp(8), 0, dp(8))
        }
        manualClickImageStatus = imageStatus
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(nameInput, matchWrap())
            val coordinates = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                addView(xInput, weighted())
                addView(spaceWidth(8))
                addView(yInput, weighted())
            }
            addView(coordinates, matchWrap())
            addView(TextView(this@MainActivity).apply {
                text = "الإحداثيات اختيارية، وتُستخدم كنقرة احتياطية إذا لم تنجح مطابقة الصورة أو الاسم."
                textSize = 11f
                setTextColor(textMuted)
                setPadding(0, dp(5), 0, dp(5))
            }, matchWrap())
            addView(actionButton("اختيار صورة العنصر", surface2) {
                val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/*"
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                }
                startActivityForResult(pick, REQUEST_MANUAL_CLICK_IMAGE)
            }, fullButton())
            addView(imageStatus)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (isIcon) "تحديد اسم وصورة الأيقونة" else "إضافة النقرة التالية يدويًا")
            .setMessage(if (isIcon) "اكتب اسم الأيقونة أو وظيفتها واختر صورة واضحة لها. ستُحفظ كهدف معروف ويمكن ربطها بنقرة مسجلة." else "اكتب اسم العنصر واختر صورة واضحة له. ستُضاف النقرة في نهاية قائمة التسجيل.")
            .setView(content)
            .setNegativeButton("إلغاء", null)
            .setPositiveButton("إضافة", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = nameInput.text.toString().trim()
                if (name.isBlank()) {
                    nameInput.error = "اكتب اسم العنصر"
                    return@setOnClickListener
                }
                val path = getSharedPreferences("clicknoor_recording", MODE_PRIVATE)
                    .getString("pending_manual_click_image", null)
                if (path.isNullOrBlank()) {
                    toast("اختر صورة العنصر أولاً")
                    return@setOnClickListener
                }
                val xText = xInput.text.toString().trim()
                val yText = yInput.text.toString().trim()
                if (xText.isNotBlank() != yText.isNotBlank()) {
                    toast("أدخل إحداثيي X وY معًا أو اتركهما فارغين")
                    return@setOnClickListener
                }
                val x = if (xText.isBlank()) 0 else xText.toIntOrNull()
                val y = if (yText.isBlank()) 0 else yText.toIntOrNull()
                if (x == null || y == null || x < 0 || y < 0) {
                    toast("الإحداثيات يجب أن تكون أرقامًا صحيحة موجبة")
                    return@setOnClickListener
                }
                val safeName = name.replace("|", " ").replace("\n", " ").take(160)
                val id = java.util.UUID.randomUUID().toString()
                val timestamp = android.os.SystemClock.uptimeMillis()
                val prefs = getSharedPreferences("clicknoor_recording", MODE_PRIVATE)
                val old = prefs.getString("events", "").orEmpty()
                prefs.edit()
                    .putString("events", old + "CLICK|MANUAL|" + safeName + "|" + x + "|" + y + "|" + path + "|" + id + "|" + timestamp + "\n")
                    .remove("pending_manual_click_image")
                    .apply()
                toast(if (isIcon) "تم حفظ اسم الأيقونة وصورتها كهدف يدوي" else if (x > 0 && y > 0) "تمت إضافة النقرة بالاسم والصورة والإحداثيات الاحتياطية" else "تمت إضافة النقرة بالاسم والصورة")
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun saveManualClickImage(uri: Uri) {
        try {
            val directory = java.io.File(filesDir, "recorded_targets").apply { mkdirs() }
            val destination = java.io.File(directory, "manual_target_" + System.currentTimeMillis() + ".png")
            contentResolver.openInputStream(uri)?.use { input ->
                destination.outputStream().use { output -> input.copyTo(output) }
            } ?: run {
                toast("تعذر قراءة الصورة")
                return
            }
            getSharedPreferences("clicknoor_recording", MODE_PRIVATE).edit()
                .putString("pending_manual_click_image", destination.absolutePath).apply()
            manualClickImageStatus?.text = "تم اختيار صورة العنصر ✓"
            toast("تم اختيار صورة العنصر؛ اضغط إضافة لإكمال النقرة.")
        } catch (_: Exception) {
            toast("تعذر حفظ صورة العنصر")
        }
    }

    private fun chooseTargetImage() {
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(pick, REQUEST_TARGET_IMAGE)
    }

    private fun restoreTargetImage() {
        val saved = getSharedPreferences("clicknoor_runtime", MODE_PRIVATE).getString("targetImageUri", null)
        targetImageUri = saved?.let { Uri.parse(it) }
        imageTargetLabel.text = if (targetImageUri != null) "صورة الهدف محفوظة ✓" else "اختر صورة مقصوصة للزر نفسه، ويفضل بدون فراغات حوله"
    }

    private fun saveRuntimeSettings(delay: Long, cycles: Int, tapDuration: Long) {
        getSharedPreferences("clicknoor_runtime", MODE_PRIVATE).edit()
            .putLong("delay", delay).putString("points", coordsField.text.toString())
            .putString("target", targetField.text.toString()).putInt("cycles", cycles)
            .putLong("tapDuration", tapDuration).putString("targetImageUri", targetImageUri?.toString()).apply()
    }

    private fun sendAutomationStart(delay: Long, cycles: Int, tapDuration: Long) {
        sendBroadcast(Intent(ClickAccessibilityService.START).setPackage(packageName)
            .putExtra("delay", delay).putExtra("points", coordsField.text.toString())
            .putExtra("target", targetField.text.toString()).putExtra("cycles", cycles)
            .putExtra("tapDuration", tapDuration).putExtra("targetImageUri", targetImageUri?.toString()))
        toast("بدأ التعرف بالاسم والصورة عند توفرهما")
    }

    @Deprecated("Deprecated in Android API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_MANUAL_CLICK_IMAGE && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            saveManualClickImage(uri)
        } else if (requestCode == REQUEST_TARGET_IMAGE && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {}
            targetImageUri = uri
            imageTargetLabel.text = "تم اختيار صورة الهدف ✓"
            getSharedPreferences("clicknoor_runtime", MODE_PRIVATE).edit()
                .putString("targetImageUri", uri.toString()).apply()
            if (ScreenCaptureService.running) {
                startService(Intent(this, ScreenCaptureService::class.java).apply {
                    action = ScreenCaptureService.ACTION_UPDATE_TEMPLATE
                    putExtra(ScreenCaptureService.EXTRA_IMAGE_URI, uri.toString())
                })
            }
            toast("تم حفظ صورة الهدف")
        } else if (requestCode == REQUEST_RECORD_CAPTURE) {
            if (resultCode != RESULT_OK || data == null) {
                toast("يلزم السماح بالتقاط الشاشة لتسجيل صور الأزرار")
                return
            }
            val capture = Intent(this, ScreenCaptureService::class.java).apply {
                action = ScreenCaptureService.ACTION_START
                putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
                putExtra(ScreenCaptureService.EXTRA_DATA, data)
            }
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(capture) else startService(capture)
            sendBroadcast(Intent(ClickAccessibilityService.REC_START).setPackage(packageName))
            toast("بدأ تسجيل الأسماء والصور — استخدم التطبيق الذي تريد تسجيله")
        } else if (requestCode == REQUEST_SCREEN_CAPTURE) {
            if (resultCode != RESULT_OK || data == null) {
                toast("لم يتم منح إذن التقاط الشاشة؛ سيعمل التعرف بالاسم فقط")
                targetImageUri = null
                imageTargetLabel.text = "لم يتم اختيار صورة للهدف"
                getSharedPreferences("clicknoor_runtime", MODE_PRIVATE).edit().remove("targetImageUri").apply()
                sendAutomationStart(pendingDelay, repeatField.text.toString().toIntOrNull()?.coerceIn(0, 100000) ?: 0,
                    tapDurationField.text.toString().toLongOrNull()?.coerceIn(40, 1000) ?: 60L)
                return
            }
            val capture = Intent(this, ScreenCaptureService::class.java).apply {
                action = ScreenCaptureService.ACTION_START
                putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
                putExtra(ScreenCaptureService.EXTRA_DATA, data)
                putExtra(ScreenCaptureService.EXTRA_IMAGE_URI, targetImageUri?.toString())
            }
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(capture) else startService(capture)
            sendAutomationStart(pendingDelay, repeatField.text.toString().toIntOrNull()?.coerceIn(0, 100000) ?: 0,
                tapDurationField.text.toString().toLongOrNull()?.coerceIn(40, 1000) ?: 60L)
        }
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
        background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.rgb(25, 39, 61), Color.rgb(15, 25, 43))
        ).apply {
            cornerRadius = dp(20).toFloat()
            setStroke(dp(1), Color.rgb(43, 66, 91))
        }
        elevation = dp(3).toFloat()
    }

    private fun sectionTitle(text: String) = TextView(this).apply {
        this.text = text
        textSize = 16f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(textMain)
        setPadding(0, 0, 0, dp(12))
    }

    private fun field(hintText: String) = EditText(this).apply {
        hint = hintText
        textSize = 14f
        setTextColor(textMain)
        setHintTextColor(textMuted)
        maxLines = 1
        setSingleLine(true)
        background = rounded(surface2, 12, Color.rgb(47, 66, 91))
        setPadding(dp(13), dp(11), dp(13), dp(11))
    }

    private fun addField(parent: LinearLayout, caption: String, input: EditText) {
        parent.addView(TextView(this).apply {
            text = caption
            textSize = 12f
            setTextColor(textMuted)
            setPadding(0, dp(3), 0, dp(6))
        })
        parent.addView(input, matchWrap())
        parent.addView(space(10))
    }

    private fun actionButton(text: String, color: Int, action: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.WHITE)
        val darker = Color.rgb(
            (Color.red(color) * 0.72f).toInt().coerceIn(0, 255),
            (Color.green(color) * 0.72f).toInt().coerceIn(0, 255),
            (Color.blue(color) * 0.72f).toInt().coerceIn(0, 255)
        )
        background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(color, darker)
        ).apply {
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), Color.argb(70, 255, 255, 255))
        }
        stateListAnimator = null
        minHeight = dp(52)
        elevation = dp(2).toFloat()
        setPadding(dp(14), dp(10), dp(14), dp(10))
        setOnClickListener { action() }
    }

    private fun space(height: Int) = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(height))
    }

    private fun spaceWidth(width: Int) = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(dp(width), 1)
    }

    private fun matchWrap() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    )

    private fun fullButton() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    )

    private fun weighted() = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private fun saveMacro() {
        val name = nameField.text.toString().trim()
        if (name.isBlank()) {
            toast("اكتب اسم السيناريو أولاً")
            return
        }
        val delay = delayField.text.toString().toLongOrNull()?.coerceIn(100, 60000) ?: 1000L
        val points = coordsField.text.toString().trim()
        if (points.isBlank()) {
            toast("أدخل نقطة نقر واحدة على الأقل")
            return
        }
        val cycles = repeatField.text.toString().toIntOrNull()?.coerceIn(0, 100000) ?: 0
        val tapDuration = tapDurationField.text.toString().toLongOrNull()?.coerceIn(40, 1000) ?: 60L
        prefs.edit().putString(name, "$delay|$points|${targetField.text}|$cycles|$tapDuration|${targetImageUri?.toString().orEmpty()}").apply()
        refreshMacros(name)
        toast("تم حفظ السيناريو: $name")
    }

    private fun loadMacro() {
        val name = macroSpinner.selectedItem?.toString() ?: return
        val data = prefs.getString(name, null) ?: return
        val parts = data.split("|", limit = 6)
        if (parts.size < 3) return
        nameField.setText(name)
        delayField.setText(parts[0])
        coordsField.setText(parts[1])
        targetField.setText(parts[2])
        repeatField.setText(parts.getOrNull(3) ?: "0")
        tapDurationField.setText(parts.getOrNull(4) ?: "60")
        targetImageUri = parts.getOrNull(5)?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
        targetImageUri?.let { imageTargetLabel.text = "صورة الهدف محفوظة ✓" } ?: run { imageTargetLabel.text = "لم يتم اختيار صورة للهدف" }
        toast("تم تحميل السيناريو")
    }

    private fun deleteMacro() {
        val name = macroSpinner.selectedItem?.toString() ?: return
        prefs.edit().remove(name).apply()
        refreshMacros(null)
        toast("تم حذف السيناريو")
    }

    private fun refreshMacros(selectName: String?) {
        macroNames.clear()
        macroNames.addAll(prefs.all.keys.sorted())
        macroAdapter.notifyDataSetChanged()
        val index = selectName?.let { macroNames.indexOf(it) } ?: -1
        if (index >= 0) macroSpinner.setSelection(index)
    }
}