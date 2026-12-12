package com.clicknoor.app

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject

/**
 * Offline ClickNoor helper. No cloud API, API key, billing, or network requests.
 * It intentionally executes only locally implemented, validated commands.
 */
class ClickNoorChatActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("clicknoor_chat", MODE_PRIVATE) }
    private lateinit var log: LinearLayout
    private lateinit var input: EditText
    private lateinit var send: Button
    private val history = JSONArray()
    private var busy = false

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = 0xff080d1e.toInt()
        window.navigationBarColor = 0xff080d1e.toInt()

        // Remove any obsolete Gemini credential from the previous implementation.
        prefs.edit().remove("key").apply()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            setBackgroundColor(0xff080d1e.toInt())
            layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(this).apply {
            text = "مساعد ClickNoor المحلي"
            textSize = 21f
            setTextColor(Color.WHITE)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(Button(this).apply {
            text = "الأوامر"
            isAllCaps = false
            setOnClickListener { showHelp() }
        })
        root.addView(header)

        root.addView(TextView(this).apply {
            text = "يعمل بدون إنترنت أو مفتاح API أو اشتراك. ينفذ الأوامر المحلية المدعومة فقط."
            textSize = 12f
            setTextColor(0xffaab6d3.toInt())
            setPadding(0, dp(6), 0, dp(10))
        })

        val scroll = ScrollView(this)
        log = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(log)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        input = EditText(this).apply {
            hint = "اكتب أمرًا أو اسأل عن ClickNoor"
            setTextColor(Color.WHITE)
            setHintTextColor(0xff9aa8c8.toInt())
            minLines = 2
        }
        root.addView(input)
        send = Button(this).apply {
            text = "إرسال"
            isAllCaps = false
            setOnClickListener { sendMessage() }
        }
        root.addView(send)
        root.addView(Button(this).apply {
            text = "مسح المحادثة"
            isAllCaps = false
            setOnClickListener {
                prefs.edit().remove("history").apply()
                while (history.length() > 0) history.remove(0)
                log.removeAllViews()
            }
        })
        setContentView(root)
        restoreHistory()
        if (history.length() == 0) {
            val welcome = "أهلًا بك! أنا المساعد المحلي في ClickNoor. أستطيع تنفيذ الأوامر المبرمجة داخل التطبيق، مثل ضبط انتظار خطوة. اضغط «الأوامر» لمعرفة ما هو مدعوم."
            appendMessage(welcome, false)
            saveMessage(welcome, false)
        }
    }

    private fun addBubble(message: String, fromUser: Boolean) {
        val bubble = TextView(this).apply {
            text = message
            textSize = 15f
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundColor(if (fromUser) 0xff493691.toInt() else 0xff1f2f4b.toInt())
        }
        log.addView(LinearLayout(this).apply {
            gravity = if (fromUser) Gravity.START else Gravity.END
            setPadding(0, dp(4), 0, dp(4))
            addView(bubble, LinearLayout.LayoutParams(-2, -2).apply { width = (resources.displayMetrics.widthPixels * 0.82f).toInt() })
        })
    }

    private fun appendMessage(message: String, fromUser: Boolean) {
        addBubble(message, fromUser)
    }

    private fun saveMessage(message: String, fromUser: Boolean) {
        val saved = try { JSONArray(prefs.getString("history", "[]")) } catch (_: Exception) { JSONArray() }
        saved.put(JSONObject().put("text", message).put("user", fromUser))
        while (saved.length() > 40) saved.remove(0)
        prefs.edit().putString("history", saved.toString()).apply()
        history.put(JSONObject().put("text", message).put("user", fromUser))
        while (history.length() > 40) history.remove(0)
    }

    private fun restoreHistory() {
        try {
            val saved = JSONArray(prefs.getString("history", "[]"))
            for (i in 0 until saved.length()) {
                val item = saved.getJSONObject(i)
                val text = item.optString("text")
                val user = item.optBoolean("user")
                addBubble(text, user)
                history.put(JSONObject().put("text", text).put("user", user))
            }
        } catch (_: Exception) {
            prefs.edit().remove("history").apply()
        }
    }

    private fun normalizeDigits(value: String): String {
        val arabic = "٠١٢٣٤٥٦٧٨٩"
        val persian = "۰۱۲۳۴۵۶۷۸۹"
        var result = value
        for (i in 0..9) {
            result = result.replace(arabic[i], ('0'.code + i).toChar())
                .replace(persian[i], ('0'.code + i).toChar())
        }
        return result
    }

    private fun sendMessage() {
        if (busy) return
        val question = input.text.toString().trim()
        if (question.isEmpty()) return
        input.setText("")
        appendMessage(question, true)
        saveMessage(question, true)
        val answer = handleLocalCommand(question)
        appendMessage(answer, false)
        saveMessage(answer, false)
    }

    private fun handleLocalCommand(original: String): String {
        val query = normalizeDigits(original).lowercase()

        val delayMatch = Regex(
            "(?:بطئ|بطّئ|بطء|زود الانتظار|انتظر)\\s*(?:في\\s*)?(?:الخطوة|خطوه)\\s*(\\d+)(?:\\s*(?:ب|لمدة|مقدار)\\s*(\\d+)\\s*(?:ثانية|ثواني|ثانيه))?"
        ).find(query)
        if (delayMatch != null) {
            val stepNumber = delayMatch.groupValues[1].toIntOrNull()
                ?: return "رقم الخطوة غير صحيح."
            val seconds = (delayMatch.groupValues[2].toIntOrNull() ?: 2).coerceIn(1, 120)
            val stepPrefs = getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE)
            return try {
                val steps = JSONArray(stepPrefs.getString("steps", "[]"))
                if (stepNumber !in 1..steps.length()) {
                    "الخطوة رقم $stepNumber غير موجودة. عدد الخطوات الحالي: ${steps.length()}."
                } else {
                    val step = steps.getJSONObject(stepNumber - 1)
                    step.put("preDelayMs", seconds * 1000L)
                    steps.put(stepNumber - 1, step)
                    stepPrefs.edit().putString("steps", steps.toString()).apply()
                    "تم ضبط انتظار إضافي قدره $seconds ثانية قبل الخطوة رقم $stepNumber في بيانات الخطوات الحالية."
                }
            } catch (_: Exception) {
                "لم أستطع قراءة الخطوات الحالية. افتح المسار وتأكد من حفظه ثم أعد المحاولة."
            }
        }

        if (query.contains("عدد الخطوات") || query.contains("كم خطوة") || query.contains("كام خطوة")) {
            val count = try {
                JSONArray(getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).getString("steps", "[]")).length()
            } catch (_: Exception) { 0 }
            return "عدد الخطوات المسجلة في بيانات التشغيل الحالية هو $count."
        }

        if (query.contains("مساعدة") || query == "الأوامر" || query == "اوامر" || query.contains("تقدر تعمل")) {
            return helpText()
        }

        if (query.contains("جيميناي") || query.contains("gemini") || query.contains("مفتاح") || query.contains("فيزا") || query.contains("اشتراك")) {
            return "تم الاستغناء عن Gemini ومفتاح API في هذه النسخة. المساعد الحالي يعمل محليًا دون فيزا أو اشتراك أو اتصال بخدمة ذكاء اصطناعي."
        }

        if (query.contains("مرحبا") || query.contains("اهلا") || query.contains("السلام عليكم")) {
            return "أهلًا بك! اكتب «مساعدة» لمعرفة الأوامر المحلية المتاحة."
        }

        return "أنا أعمل محليًا دون إنترنت، لكن لا أمتلك حاليًا نموذج محادثة توليديًا عامًا. أستطيع تنفيذ الأوامر المحددة داخل ClickNoor فقط. اكتب «مساعدة» لعرضها، ولن أدّعي تنفيذ أمر غير مدعوم."
    }

    private fun helpText(): String =
        "الأوامر المحلية المتاحة حاليًا:\n" +
        "• «بطّئ الخطوة 3 لمدة 5 ثوانٍ»: يضيف انتظارًا قبل الخطوة المحددة (من 1 إلى 120 ثانية).\n" +
        "• «عدد الخطوات»: يعرض عدد الخطوات في بيانات التشغيل الحالية.\n\n" +
        "باقي أوامر تعديل المسارات وتشغيلها وإيقافها ليست موصولة بالمساعد بعد. هذه نسخة محلية قائمة على أوامر محددة وليست نموذج محادثة عامًا."

    private fun showHelp() {
        AlertDialog.Builder(this)
            .setTitle("الأوامر المدعومة")
            .setMessage(helpText())
            .setPositiveButton("حسنًا", null)
            .show()
    }
}
