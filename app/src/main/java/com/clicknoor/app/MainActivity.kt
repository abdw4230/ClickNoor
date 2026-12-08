package com.clicknoor.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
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
        targetField = field("اكتب نص الزر للعثور عليه تلقائياً")
        addField(settingsCard, "التعرّف على الزر بالنص (اختياري)", targetField)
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
            getSharedPreferences("clicknoor_runtime", MODE_PRIVATE).edit()
                .putLong("delay", d).putString("points", coordsField.text.toString())
                .putString("target", targetField.text.toString()).putInt("cycles", cycles)
                .putLong("tapDuration", tapDuration).apply()
            sendBroadcast(Intent(ClickAccessibilityService.START).setPackage(packageName)
                .putExtra("delay", d).putExtra("points", coordsField.text.toString())
                .putExtra("target", targetField.text.toString()).putExtra("cycles", cycles)
                .putExtra("tapDuration", tapDuration))
            toast("تم إرسال أمر بدء النقر")
        }, fullButton())
        runCard.addView(space(8))
        runCard.addView(actionButton("لوحة التحكم العائمة", surface2) {
            getSharedPreferences("clicknoor_runtime", MODE_PRIVATE).edit()
                .putLong("delay", delayField.text.toString().toLongOrNull() ?: 1000L)
                .putString("points", coordsField.text.toString()).putString("target", targetField.text.toString())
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

        val recordCard = card()
        recordCard.addView(sectionTitle("مسجل الأحداث"))
        recordCard.addView(TextView(this).apply {
            text = "سجّل نقرات عناصر الواجهة والتمرير الذي تسمح به التطبيقات، ثم اعرض التسجيل أو حاول تشغيله."
            textSize = 12f
            setTextColor(textMuted)
            setPadding(0, 0, 0, dp(12))
        })
        recordCard.addView(actionButton("●   بدء التسجيل", Color.rgb(40, 133, 105)) {
            sendBroadcast(Intent(ClickAccessibilityService.REC_START).setPackage(packageName))
            toast("بدأ تسجيل أحداث الواجهة")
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

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
        background = rounded(surface, 20, Color.rgb(34, 49, 70))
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
        background = rounded(color, 13)
        stateListAnimator = null
        minHeight = dp(48)
        setPadding(dp(12), dp(8), dp(12), dp(8))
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
        prefs.edit().putString(name, "$delay|$points|${targetField.text}|$cycles|$tapDuration").apply()
        refreshMacros(name)
        toast("تم حفظ السيناريو: $name")
    }

    private fun loadMacro() {
        val name = macroSpinner.selectedItem?.toString() ?: return
        val data = prefs.getString(name, null) ?: return
        val parts = data.split("|", limit = 5)
        if (parts.size < 3) return
        nameField.setText(name)
        delayField.setText(parts[0])
        coordsField.setText(parts[1])
        targetField.setText(parts[2])
        repeatField.setText(parts.getOrNull(3) ?: "0")
        tapDurationField.setText(parts.getOrNull(4) ?: "60")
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