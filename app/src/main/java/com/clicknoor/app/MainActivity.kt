package com.clicknoor.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.ClipboardManager
import android.content.ClipData
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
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

    companion object {
        private const val REQUEST_IMPORT_PATH = 7101
        private const val REQUEST_EXPORT_PATH = 7102
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun shape(color: Int, radius: Int = 20, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (stroke != 0) setStroke(dp(1), stroke)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ClickNoorDiagnostics.installCrashCapture(this)
        getSharedPreferences("clicknoor_ai_issues", MODE_PRIVATE).edit().clear().apply()
        ClickNoorDiagnostics.log(this, "app", "activity_created")
        render()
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

    private fun render() {
        ClickNoorDiagnostics.log(this, "screen", if (permissionsReady()) "home_screen_shown" else "permissions_screen_shown")
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(22), dp(20), dp(28))
            setBackgroundColor(bg)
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
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(65, 42, 155), Color.rgb(17, 100, 175))).apply {
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), Color.rgb(109, 155, 255))
            }
        }
        val logo = TextView(this).apply {
            text = "✦"
            textSize = 34f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = shape(Color.rgb(126, 83, 238), 18, Color.WHITE)
        }
        header.addView(logo, LinearLayout.LayoutParams(dp(62), dp(62)))
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
        }
        brand.addView(TextView(this).apply {
            text = "ClickNoor"
            textSize = 25f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        brand.addView(TextView(this).apply {
            text = "نقر تلقائي بذكاء"
            textSize = 13f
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
        parent.addView(note("ملاحظة: إذن التقاط الشاشة يُطلب فقط عند استخدام ميزة تحتاج صورة الشاشة، وليس إذنًا دائمًا لبدء المسارات."))
    }

    private fun buildHomePage(parent: LinearLayout) {
        buildHeader(parent)
        parent.addView(space(20))
        parent.addView(title("ابدأ تنفيذ مهامك"))
        parent.addView(note("سجّل خطواتك بالترتيب، احفظ المسار، ثم شغّله وقتما تريد."))
        parent.addView(space(10))
        val start = TextView(this).apply {
            text = "＋\nبدء مسار جديد"
            textSize = 25f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(16), dp(20), dp(16), dp(20))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(132, 74, 244), Color.rgb(20, 142, 208))).apply {
                cornerRadius = dp(28).toFloat()
                setStroke(dp(2), Color.rgb(178, 207, 255))
            }
            elevation = dp(7).toFloat()
            setOnClickListener {
                sendBroadcast(Intent(ClickAccessibilityService.AI_LEARNING_START).setPackage(packageName))
                Toast.makeText(this@MainActivity, "بدأ مسار جديد وظهر الزر العائم", Toast.LENGTH_LONG).show()
            }
        }
        parent.addView(start, LinearLayout.LayoutParams(-1, dp(150)))
        parent.addView(space(12))
        val currentCount = currentSteps().length()
        val current = card()
        current.addView(title("المسار الحالي"))
        current.addView(note("عدد الخطوات المسجلة: " + currentCount))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        row.addView(action("▶ تشغيل من خطوة", Color.rgb(22, 145, 116)) { runCurrentPath() }, weighted())
        row.addView(spaceWidth(8))
        row.addView(action("✎ تعديل النقرات", panel2) { showStepEditor(null) }, weighted())
        current.addView(row)
        current.addView(space(8))
        val saveRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        saveRow.addView(action("حفظ المسار", accent) { saveCurrentPathDialog() }, weighted())
        saveRow.addView(spaceWidth(8))
        saveRow.addView(action("إظهار الزر العائم", panel2) {
            sendBroadcast(Intent(ClickAccessibilityService.SHOW_CONTROLS).setPackage(packageName))
            Toast.makeText(this@MainActivity, "تم طلب إظهار الزر العائم", Toast.LENGTH_SHORT).show()
        }, weighted())
        current.addView(saveRow)
        parent.addView(current, full())
        parent.addView(space(14))
        val paths = card()
        paths.addView(title("المسارات المحفوظة"))
        paths.addView(note("احفظ مساراتك على الهاتف، أو صدّرها إلى ملف، واستوردها لاحقًا من التخزين."))
        paths.addView(action("فتح وإدارة المسارات", panel2) { showPathsDialog() }, full())
        paths.addView(space(8))
        val filesRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        filesRow.addView(action("استيراد من الهاتف", cyan) { importPathFile() }, weighted())
        filesRow.addView(spaceWidth(8))
        filesRow.addView(action("تصدير مسار", accent) { choosePathToExport() }, weighted())
        paths.addView(filesRow)
        parent.addView(paths, full())
        parent.addView(space(14))
        val diagnostics = card()
        diagnostics.addView(title("التشخيص الشامل"))
        diagnostics.addView(note("مراقبة أحداث التطبيق والأخطاء غير المتوقعة وحالة الجهاز والاتصال، مع تقرير محلي قابل للتصدير."))
        diagnostics.addView(note("الأحداث المسجلة: ${ClickNoorDiagnostics.count(this)}    •    الأخطاء: ${ClickNoorDiagnostics.errorCount(this)}"))
        diagnostics.addView(action("فتح لوحة التشخيص الشامل", cyan) { showComprehensiveDiagnosticsDialog() }, full())
        parent.addView(diagnostics, full())
        parent.addView(space(14))
        parent.addView(action("إيقاف التنفيذ", Color.rgb(178, 55, 77)) {
            sendBroadcast(Intent(ClickAccessibilityService.STOP).setPackage(packageName))
            Toast.makeText(this, "تم إرسال أمر الإيقاف", Toast.LENGTH_SHORT).show()
        }, full())
        parent.addView(space(10))
        parent.addView(note("الأذونات مفعّلة ✓     •     ClickNoor"))
    }

    private fun currentSteps(): JSONArray = try {
        JSONArray(learning.getString("steps", "[]").orEmpty())
    } catch (_: Exception) { JSONArray() }

    private fun runCurrentPath() {
        val steps = currentSteps()
        if (steps.length() == 0) {
            Toast.makeText(this, "ابدأ مسارًا جديدًا وسجّل خطوة أولاً", Toast.LENGTH_LONG).show()
            return
        }
        val currentNumber = learning.getInt("currentStepNumber", 1).coerceIn(1, steps.length())
        val input = editField(currentNumber.toString(), InputType.TYPE_CLASS_NUMBER).apply {
            hint = "رقم الخطوة"
            selectAll()
        }
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(note("الخطوة الحالية المحفوظة: $currentNumber من ${steps.length()}"))
            addView(fieldLabel("تشغيل من الخطوة رقم"))
            addView(input)
        }
        AlertDialog.Builder(this).setTitle("تشغيل من خطوة محددة")
            .setView(info).setNegativeButton("إلغاء", null)
            .setPositiveButton("تشغيل") { _, _ ->
                val requested = input.text.toString().toIntOrNull()
                if (requested == null || requested !in 1..steps.length()) {
                    Toast.makeText(this, "أدخل رقمًا من 1 إلى ${steps.length()}", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val cycles = learning.getInt("repeatCount", 1).coerceIn(1, 100000)
                sendBroadcast(Intent(ClickAccessibilityService.AI_EXECUTE).setPackage(packageName)
                    .putExtra("steps", steps.toString())
                    .putExtra("cycles", cycles)
                    .putExtra("startIndex", requested - 1))
                Toast.makeText(this, "بدأ التشغيل من الخطوة رقم $requested", Toast.LENGTH_SHORT).show()
            }.show()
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
        AlertDialog.Builder(this).setTitle("حفظ المسار على الهاتف")
            .setView(input).setNegativeButton("إلغاء", null)
            .setPositiveButton("حفظ") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isBlank()) return@setPositiveButton
                val all = readLibrary()
                all.put(name, steps)
                library.edit().putString("paths", all.toString()).apply()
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
            AlertDialog.Builder(this).setTitle("المسارات المحفوظة")
                .setMessage("لا توجد مسارات محفوظة بعد. احفظ المسار الحالي أو استورد ملفًا من الهاتف.")
                .setPositiveButton("حسنًا", null).show()
            return
        }
        AlertDialog.Builder(this).setTitle("اختر مسارًا")
            .setItems(names) { _, index -> showPathActions(names[index]) }
            .setNegativeButton("إغلاق", null).show()
    }

    private fun showPathActions(name: String) {
        val options = arrayOf("تحميل المسار الحالي", "تشغيل المسار", "تعديل نقرة داخله", "تصدير إلى ملف", "حذف المسار")
        AlertDialog.Builder(this).setTitle(name).setItems(options) { _, which ->
            when (which) {
                0 -> loadPath(name)
                1 -> { loadPath(name, false); runCurrentPath() }
                2 -> showStepEditor(name)
                3 -> exportPath(name)
                4 -> AlertDialog.Builder(this).setMessage("حذف المسار " + name + "؟")
                    .setNegativeButton("إلغاء", null).setPositiveButton("حذف") { _, _ ->
                        val all = readLibrary(); all.remove(name)
                        library.edit().putString("paths", all.toString()).apply()
                        Toast.makeText(this, "تم حذف المسار", Toast.LENGTH_SHORT).show()
                    }.show()
            }
        }.show()
    }

    private fun loadPath(name: String, notify: Boolean = true) {
        val steps = readLibrary().optJSONArray(name) ?: JSONArray()
        learning.edit().putString("steps", steps.toString()).putInt("stepCount", steps.length()).apply()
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
        val labels = ArrayList<String>()
        for (i in 0 until source.length()) {
            val step = source.optJSONObject(i) ?: JSONObject()
            val type = step.optString("type", "خطوة")
            val detail = if (type == "tap") {
                "نقرة " + (step.optDouble("x", 0.0)).toInt() + "," + (step.optDouble("y", 0.0)).toInt()
            } else step.optString("text", type)
            labels.add((i + 1).toString() + " ـ " + detail)
        }
        AlertDialog.Builder(this).setTitle("اختر النقرة التي تريد تعديلها")
            .setItems(labels.toTypedArray()) { _, index ->
                val step = source.optJSONObject(index) ?: JSONObject()
                if (step.optString("type") != "tap") {
                    Toast.makeText(this, "التعديل اليدوي متاح حاليًا لخطوات النقر؛ باقي أنواع الخطوات محفوظة كما هي.", Toast.LENGTH_LONG).show()
                } else editTapStep(source, index, step, savedName)
            }.setNegativeButton("إغلاق", null).show()
    }

    private fun editTapStep(steps: JSONArray, index: Int, step: JSONObject, savedName: String?) {
        val x = editField(step.optDouble("x", 0.0).toString(), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val y = editField(step.optDouble("y", 0.0).toString(), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val count = editField(step.optInt("tapCount", 1).toString(), InputType.TYPE_CLASS_NUMBER)
        val interval = editField(step.optLong("tapIntervalMs", 1000L).toString(), InputType.TYPE_CLASS_NUMBER)
        val hold = editField(step.optLong("longPressMs", 0L).toString(), InputType.TYPE_CLASS_NUMBER)
        val insert = action("＋ إضافة خطوة بين الخطوات", cyan) {
            insertTapStepDialog(steps, index, step, savedName)
        }
        val delete = action("حذف هذه النقرة", Color.rgb(178, 55, 77)) {
            AlertDialog.Builder(this).setTitle("تأكيد حذف النقرة")
                .setMessage("هل تريد حذف النقرة رقم ${index + 1} نهائيًا من هذا المسار؟")
                .setNegativeButton("إلغاء", null)
                .setPositiveButton("حذف") { _, _ ->
                    val updated = JSONArray()
                    for (i in 0 until steps.length()) if (i != index) updated.put(steps.get(i))
                    persistEditedSteps(updated, savedName)
                    Toast.makeText(this, "تم حذف النقرة وإعادة ترقيم الخطوات", Toast.LENGTH_LONG).show()
                    render()
                }.show()
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(fieldLabel("موضع X")); addView(x)
            addView(fieldLabel("موضع Y")); addView(y)
            addView(fieldLabel("عدد الضغطات")); addView(count)
            addView(fieldLabel("الفاصل بين الضغطات (مللي ثانية)")); addView(interval)
            addView(fieldLabel("مدة النقرة المطولة (0 = نقرة عادية)")); addView(hold)
            addView(space(8)); addView(insert, full())
            addView(space(6)); addView(delete, full())
        }
        AlertDialog.Builder(this).setTitle("تعديل النقرة رقم " + (index + 1))
            .setView(form).setNegativeButton("إلغاء", null)
            .setPositiveButton("حفظ التعديل") { _, _ ->
                val nx = x.text.toString().toDoubleOrNull()
                val ny = y.text.toString().toDoubleOrNull()
                if (nx == null || ny == null || nx < 0 || ny < 0) {
                    Toast.makeText(this, "أدخل إحداثيات صحيحة", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                step.put("x", nx).put("y", ny)
                    .put("tapCount", (count.text.toString().toIntOrNull() ?: 1).coerceIn(1, 20))
                    .put("tapIntervalMs", (interval.text.toString().toLongOrNull() ?: 1000L).coerceIn(100L, 60000L))
                    .put("longPressMs", (hold.text.toString().toLongOrNull() ?: 0L).coerceIn(0L, 5000L))
                steps.put(index, step)
                persistEditedSteps(steps, savedName)
                Toast.makeText(this, "تم تعديل النقرة رقم " + (index + 1), Toast.LENGTH_LONG).show()
                render()
            }.show()
    }

    private fun persistEditedSteps(steps: JSONArray, savedName: String?) {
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

    private fun insertTapStepDialog(steps: JSONArray, afterIndex: Int, template: JSONObject, savedName: String?) {
        val x = editField(template.optDouble("x", 0.0).toString(), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val y = editField(template.optDouble("y", 0.0).toString(), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val count = editField("1", InputType.TYPE_CLASS_NUMBER)
        val interval = editField("1000", InputType.TYPE_CLASS_NUMBER)
        val hold = editField("0", InputType.TYPE_CLASS_NUMBER)
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(fieldLabel("موضع X للخطوة الجديدة")); addView(x)
            addView(fieldLabel("موضع Y للخطوة الجديدة")); addView(y)
            addView(fieldLabel("عدد الضغطات")); addView(count)
            addView(fieldLabel("الفاصل بين الضغطات (مللي ثانية)")); addView(interval)
            addView(fieldLabel("مدة الضغط المطول (0 = عادي)")); addView(hold)
        }
        AlertDialog.Builder(this).setTitle("إضافة خطوة بعد الخطوة رقم ${afterIndex + 1}")
            .setView(form).setNegativeButton("إلغاء", null)
            .setPositiveButton("إضافة") { _, _ ->
                val nx = x.text.toString().toDoubleOrNull()
                val ny = y.text.toString().toDoubleOrNull()
                if (nx == null || ny == null || nx < 0 || ny < 0) {
                    Toast.makeText(this, "أدخل إحداثيات صحيحة", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val added = JSONObject().put("type", "tap").put("x", nx).put("y", ny)
                    .put("tapCount", (count.text.toString().toIntOrNull() ?: 1).coerceIn(1, 20))
                    .put("tapIntervalMs", (interval.text.toString().toLongOrNull() ?: 1000L).coerceIn(100L, 60000L))
                    .put("longPressMs", (hold.text.toString().toLongOrNull() ?: 0L).coerceIn(0L, 5000L))
                    .put("monitor", template.optBoolean("monitor", true))
                val updated = JSONArray()
                for (i in 0 until steps.length()) {
                    updated.put(steps.get(i))
                    if (i == afterIndex) updated.put(added)
                }
                persistEditedSteps(updated, savedName)
                Toast.makeText(this, "تمت إضافة خطوة جديدة بين الخطوات", Toast.LENGTH_LONG).show()
                render()
            }.show()
    }

    private fun editField(value: String, type: Int) = EditText(this).apply {
        setText(value); inputType = type; textSize = 16f
        setTextColor(white); setPadding(dp(12), dp(8), dp(12), dp(8))
        background = shape(panel2, 10)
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
        AlertDialog.Builder(this).setTitle("اختر مسارًا للتصدير")
            .setItems(names) { _, which -> exportPath(names[which]) }
            .setNegativeButton("إلغاء", null).show()
    }

    private fun exportPath(name: String) {
        val steps = readLibrary().optJSONArray(name) ?: JSONArray()
        if (steps.length() == 0) return
        exportJson = JSONObject().put("format", "clicknoor-path-v1").put("name", name).put("steps", steps).toString(2)
        exportName = name.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json"
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "application/json"
            putExtra(Intent.EXTRA_TITLE, exportName)
        }
        startActivityForResult(intent, REQUEST_EXPORT_PATH)
    }

    private fun importPathFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivityForResult(intent, REQUEST_IMPORT_PATH)
    }

    @Deprecated("Deprecated in Android API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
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
                } catch (e: Exception) {
                    Toast.makeText(this, "ملف المسار غير صالح أو لا يمكن قراءته", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.rgb(27, 38, 67), Color.rgb(15, 22, 43))).apply {
            cornerRadius = dp(22).toFloat()
            setStroke(dp(1), Color.rgb(49, 67, 105))
        }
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

    private fun action(value: String, color: Int, run: () -> Unit) = Button(this).apply {
        text = value; isAllCaps = false; textSize = 13f
        typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.WHITE)
        background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(color, Color.rgb((Color.red(color) * .72f).toInt(), (Color.green(color) * .72f).toInt(), (Color.blue(color) * .72f).toInt()))).apply {
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), Color.argb(55, 255, 255, 255))
        }
        minHeight = dp(48); stateListAnimator = null
        setOnClickListener {
            val started = SystemClock.elapsedRealtime()
            ClickNoorDiagnostics.log(this@MainActivity, "ui", "button_clicked", value)
            try {
                run()
                ClickNoorDiagnostics.log(this@MainActivity, "ui", "button_action_succeeded",
                    "$value; durationMs=${SystemClock.elapsedRealtime() - started}")
            } catch (e: Exception) {
                ClickNoorDiagnostics.log(this@MainActivity, "ui", "button_action_failed",
                    "$value; ${e.javaClass.simpleName}; durationMs=${SystemClock.elapsedRealtime() - started}")
                throw e
            }
        }
    }

    private fun showComprehensiveDiagnosticsDialog() {
        val recent = ClickNoorDiagnostics.recent(this, 100)
        val summary = "التشخيص الشامل — الإصدار الثاني\n" +
            "إجمالي الأحداث: ${ClickNoorDiagnostics.count(this)}\n" +
            "الأخطاء المسجلة: ${ClickNoorDiagnostics.errorCount(this)}\n\n" +
            "آخر ١٠٠ حدث:\n\n" + recent
        AlertDialog.Builder(this)
            .setTitle("لوحة التشخيص الشامل")
            .setMessage(summary)
            .setPositiveButton("نسخ التقرير الكامل") { _, _ ->
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("ClickNoor comprehensive diagnostics", ClickNoorDiagnostics.export(this)))
                Toast.makeText(this, "تم نسخ تقرير التشخيص الشامل", Toast.LENGTH_LONG).show()
                ClickNoorDiagnostics.log(this, "diagnostics", "comprehensive_report_copied")
            }
            .setNeutralButton("مشاركة التقرير") { _, _ ->
                val currentReport = ClickNoorDiagnostics.export(this)
                ClickNoorDiagnostics.log(this, "diagnostics", "comprehensive_report_share_requested")
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "application/json"
                    putExtra(Intent.EXTRA_SUBJECT, "ClickNoor comprehensive diagnostics")
                    putExtra(Intent.EXTRA_TEXT, currentReport)
                }, "مشاركة تقرير التشخيص الشامل"))
            }
            .setNegativeButton("مسح السجل") { _, _ ->
                AlertDialog.Builder(this)
                    .setMessage("مسح جميع الأحداث والأخطاء المحلية؟")
                    .setNegativeButton("إلغاء", null)
                    .setPositiveButton("مسح") { _, _ ->
                        ClickNoorDiagnostics.clear(this)
                        Toast.makeText(this, "تم مسح السجل المحلي", Toast.LENGTH_SHORT).show()
                        render()
                    }.show()
            }
            .show()
    }

    private fun space(height: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(height)) }
    private fun spaceWidth(width: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(width), 1) }
    private fun full() = LinearLayout.LayoutParams(-1, -2)
    private fun weighted() = LinearLayout.LayoutParams(0, -2, 1f)
}