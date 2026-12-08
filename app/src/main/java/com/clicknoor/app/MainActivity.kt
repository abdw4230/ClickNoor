package com.clicknoor.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.*

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("clicknoor_macros", MODE_PRIVATE) }
    private lateinit var nameField: EditText
    private lateinit var delayField: EditText
    private lateinit var coordsField: EditText
    private lateinit var targetField: EditText
    private lateinit var macroSpinner: Spinner
    private lateinit var macroNames: MutableList<String>
    private lateinit var macroAdapter: ArrayAdapter<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
            setBackgroundColor(0xFF0B1220.toInt())
        }
        fun label(s: String) = TextView(this).apply {
            text = s; textSize = 16f; setTextColor(-1); setPadding(0, 12, 0, 6)
        }
        fun field(hintText: String) = EditText(this).apply {
            hint = hintText; setTextColor(-1); setHintTextColor(0xFFAAAAAA.toInt()); maxLines = 1
        }
        fun btn(s: String, action: () -> Unit) = Button(this).apply {
            text = s; isAllCaps = false; setOnClickListener { action() }
        }

        box.addView(label("ClickNoor — النقر التلقائي"))
        box.addView(label("اسم السيناريو"))
        nameField = field("مثال: فتح التطبيق"); box.addView(nameField)
        box.addView(label("الفاصل الزمني بالمللي ثانية"))
        delayField = field("1000").apply { setText("1000"); inputType = 2 }; box.addView(delayField)
        box.addView(label("نقاط النقر بصيغة X,Y;X,Y"))
        coordsField = field("500,900;500,1000").apply { setText("500,900") }; box.addView(coordsField)
        box.addView(label("البحث عن زر بالنص (اختياري)"))
        targetField = field("اكتب نص الزر إن وجد"); box.addView(targetField)

        box.addView(label("السيناريوهات المحفوظة"))
        macroNames = prefs.all.keys.sorted().toMutableList()
        macroAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, macroNames).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        macroSpinner = Spinner(this).apply { adapter = macroAdapter }; box.addView(macroSpinner)
        box.addView(btn("حفظ السيناريو الحالي") { saveMacro() })
        box.addView(btn("تحميل السيناريو المحدد") { loadMacro() })
        box.addView(btn("حذف السيناريو المحدد") { deleteMacro() })

        box.addView(btn("تفعيل خدمة إمكانية الوصول") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        box.addView(btn("السماح بالزر العائم") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        box.addView(btn("بدء النقر") {
            val d = delayField.text.toString().toLongOrNull()?.coerceIn(100, 60000) ?: 1000L
            sendBroadcast(Intent(ClickAccessibilityService.START).setPackage(packageName)
                .putExtra("delay", d).putExtra("points", coordsField.text.toString())
                .putExtra("target", targetField.text.toString()))
        })
        box.addView(btn("إيقاف") {
            sendBroadcast(Intent(ClickAccessibilityService.STOP).setPackage(packageName))
        })
        box.addView(btn("بدء تسجيل النقرات والعناصر") { sendBroadcast(Intent(ClickAccessibilityService.REC_START).setPackage(packageName)); Toast.makeText(this, "بدأ تسجيل أحداث الواجهة", Toast.LENGTH_SHORT).show() })
        box.addView(btn("إيقاف التسجيل") { sendBroadcast(Intent(ClickAccessibilityService.REC_STOP).setPackage(packageName)); Toast.makeText(this, "تم إيقاف التسجيل", Toast.LENGTH_SHORT).show() })
        box.addView(btn("عرض التسجيل") {
            val events = getSharedPreferences("clicknoor_recording", MODE_PRIVATE).getString("events", "").orEmpty()
            AlertDialog.Builder(this).setTitle("الأحداث المسجلة").setMessage(if(events.isBlank()) "لا توجد أحداث مسجلة بعد. اضغط بدء التسجيل ثم استخدم التطبيق الآخر." else events).setPositiveButton("حسنًا", null).show()
        })

        box.addView(btn("تشغيل التسجيل") {
            val events = getSharedPreferences("clicknoor_recording", MODE_PRIVATE).getString("events", "").orEmpty()
            if (events.isBlank()) {
                Toast.makeText(this, "سجل بعض الأحداث أولاً", Toast.LENGTH_SHORT).show()
            } else {
                val interval = delayField.text.toString().toLongOrNull()?.coerceIn(250, 60000) ?: 1000L
                sendBroadcast(Intent(ClickAccessibilityService.REC_PLAY).setPackage(packageName).putExtra("delay", interval))
                Toast.makeText(this, "بدأ تشغيل التسجيل — استخدم الزر العائم للإيقاف", Toast.LENGTH_LONG).show()
            }
        })
        box.addView(label("ملاحظة: هذه النسخة تحفظ سيناريوهات نقاط النقر وتعيد تشغيلها. لا تسجل تلقائيًا إحداثيات لمس الإصبع داخل التطبيقات الأخرى. البحث بالنص يعتمد على العناصر التي يتيحها التطبيق لخدمة إمكانية الوصول."))
        setContentView(ScrollView(this).apply { addView(box) })
    }

    private fun saveMacro() {
        val name = nameField.text.toString().trim()
        if (name.isBlank()) {
            Toast.makeText(this, "اكتب اسم السيناريو أولاً", Toast.LENGTH_SHORT).show(); return
        }
        val delay = delayField.text.toString().toLongOrNull()?.coerceIn(100, 60000) ?: 1000L
        val points = coordsField.text.toString().trim()
        if (points.isBlank()) {
            Toast.makeText(this, "أدخل نقطة نقر واحدة على الأقل", Toast.LENGTH_SHORT).show(); return
        }
        val data = "$delay|$points|${targetField.text}"
        prefs.edit().putString(name, data).apply()
        refreshMacros(name)
        Toast.makeText(this, "تم حفظ السيناريو: $name", Toast.LENGTH_SHORT).show()
    }

    private fun loadMacro() {
        val name = macroSpinner.selectedItem?.toString() ?: return
        val data = prefs.getString(name, null) ?: return
        val parts = data.split("|", limit = 3)
        if (parts.size < 3) return
        nameField.setText(name); delayField.setText(parts[0]); coordsField.setText(parts[1]); targetField.setText(parts[2])
        Toast.makeText(this, "تم تحميل السيناريو", Toast.LENGTH_SHORT).show()
    }

    private fun deleteMacro() {
        val name = macroSpinner.selectedItem?.toString() ?: return
        prefs.edit().remove(name).apply()
        refreshMacros(null)
        Toast.makeText(this, "تم حذف السيناريو", Toast.LENGTH_SHORT).show()
    }

    private fun refreshMacros(selectName: String?) {
        macroNames.clear(); macroNames.addAll(prefs.all.keys.sorted()); macroAdapter.notifyDataSetChanged()
        val index = selectName?.let { macroNames.indexOf(it) } ?: -1
        if (index >= 0) macroSpinner.setSelection(index)
    }
}
