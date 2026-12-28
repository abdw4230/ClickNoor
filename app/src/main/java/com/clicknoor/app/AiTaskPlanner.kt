package com.clicknoor.app

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class AiStep(
    val type: String,
    val text: String = "",
    val x: Float = 0f,
    val y: Float = 0f,
    val value: Long = 0L,
    val conditionText: String = "",
    val skipFollowingCount: Int = 0,
    val conditionMustBeAbsent: Boolean = false,
    val conditionWord: String = ""
) {
    fun toJson(): JSONObject {
        val out = JSONObject().put("type", type).put("text", text)
            .put("x", x.toDouble()).put("y", y.toDouble()).put("value", value)
        if (conditionText.isNotBlank()) {
            // A positive condition: run this action only when the word is visible.
            out.put("skipIfWordMissing", conditionText)
                .put("skipFollowingCount", skipFollowingCount.coerceIn(0, 20))
        }
        if (conditionMustBeAbsent && conditionWord.isNotBlank()) {
            // A negative condition: run this action only when the word is absent.
            out.put("skipIfWordPresent", conditionWord)
                .put("skipFollowingCount", skipFollowingCount.coerceIn(0, 20))
        }
        return out
    }
}

object AiTaskPlanner {
    private val connectors = Regex("(?i)\\s*(?:ثم|وبعدها|بعد ذلك|،|;)\\s*")

    fun planLocal(command: String): List<AiStep> {
        val parts = command.trim().split(connectors).filter { it.isNotBlank() }
        val steps = mutableListOf<AiStep>()
        for (raw in parts) {
            val part = raw.trim().trimEnd('.', '!')
            val missingCondition = Regex("^(?:وشوف\\s+)?لو\\s+(?:مش|ما)\\s+(?:لقيت|وجدت|ظهر|ظهرت)\\s+(.+?)\\s+(?:فـ|ف|اعمل|نفذ|اضغط على|انقر على|اضغط|انقر|افتحه|افتحها|افتح|اكتب|استنى|انتظر)\\s+(.+)$")
                .find(part)
            if (missingCondition != null) {
                val keyword = missingCondition.groupValues[1].trim()
                    .removePrefix("كلمة ").removePrefix("نص ").trim()
                val actionText = missingCondition.groupValues[2].trim()
                if (keyword.isBlank()) continue
                val guarded = parseAction(actionText)
                if (guarded.isNotEmpty()) {
                    val last = guarded.lastIndex
                    guarded.forEachIndexed { index, step ->
                        steps.add(if (index == 0) step.copy(skipFollowingCount = last, conditionMustBeAbsent = true, conditionWord = keyword) else step)
                    }
                }
                continue
            }
            val condition = Regex("^(?:وشوف\\s+)?لو\\s+(?:لقيت|وجدت|ظهر|ظهرت)\\s+(.+?)\\s+(?:فـ|ف|اعمل|نفذ|اضغط على|انقر على|اضغط|انقر|افتحه|افتحها|افتح|اكتب|استنى|انتظر)\\s+(.+)$")
                .find(part)
            if (condition != null) {
                val keyword = condition.groupValues[1].trim()
                    .removePrefix("كلمة ").removePrefix("نص ").trim()
                val actionText = condition.groupValues[2].trim()
                if (keyword.isBlank()) continue
                val guarded = parseAction(actionText, keyword)
                if (guarded.isNotEmpty()) {
                    val last = guarded.lastIndex
                    guarded.forEachIndexed { index, step ->
                        steps.add(if (index == 0) step.copy(skipFollowingCount = last) else step)
                    }
                }
                continue
            }
            steps.addAll(parseAction(part))
        }
        return steps.take(20)
    }

    private fun parseAction(partRaw: String, conditionText: String = ""): List<AiStep> {
        val part = partRaw.trim().trimEnd('.', '!')
        val result = mutableListOf<AiStep>()
        when {
            Regex("^(ارجع|عودة|رجوع|اضغط رجوع)$").containsMatchIn(part) ->
                result.add(AiStep("back"))
            Regex("^(مرر|اسحب|انزل|انزل لأسفل|مرر لأسفل)").containsMatchIn(part) ->
                result.add(AiStep("scroll", text = "down"))
            Regex("^(اصعد|مرر لأعلى|اسحب لأعلى)").containsMatchIn(part) ->
                result.add(AiStep("scroll", text = "up"))
            part.startsWith("انتظر") || part.startsWith("استنى") -> {
                val seconds = Regex("(\\d+)\\s*(?:ثانية|ثواني|ثانيه)").find(part)?.groupValues?.get(1)?.toLongOrNull()
                val raw = Regex("(\\d+)").find(part)?.groupValues?.get(1)?.toLongOrNull() ?: 1L
                val ms = (seconds?.times(1000L) ?: raw).coerceIn(250L, 60000L)
                result.add(AiStep("wait", value = ms))
            }
            part.startsWith("اكتب ") || part.startsWith("اكتب:") || part.startsWith("أدخل ") ->
                result.add(AiStep("type", text = part.replaceFirst(Regex("^(اكتب:?|أدخل)\\s*"), "").trim()))
            part.startsWith("ابحث عن ") || part.startsWith("ابحث ") -> {
                val query = part.removePrefix("ابحث عن ").removePrefix("ابحث ").trim()
                if (query.isNotBlank()) {
                    result.add(AiStep("type", text = query))
                    result.add(AiStep("press_enter"))
                }
            }
            part.startsWith("افتح تطبيق ") || part.startsWith("شغّل تطبيق ") || part.startsWith("شغل تطبيق ") || part.startsWith("افتح التطبيق ") ->
                result.add(AiStep("launch_app", text = part.removePrefix("افتح تطبيق ").removePrefix("افتح التطبيق ").removePrefix("شغّل تطبيق ").removePrefix("شغل تطبيق ").trim()))
            part.startsWith("افتح ") && conditionText.isBlank() ->
                result.add(AiStep("launch_app", text = part.removePrefix("افتح ").trim()))
            part.startsWith("افتحه") || part.startsWith("افتحها") -> {
                if (conditionText.isNotBlank()) {
                    result.add(AiStep("tap_text", text = conditionText, conditionText = conditionText))
                    if (part.contains("ابدأ") || part.contains("ابدا")) {
                        result.add(AiStep("tap_text", text = "ابدأ الإجابة"))
                    }
                }
            }
            part.startsWith("اضغط على ") || part.startsWith("انقر على ") || part.startsWith("اختار ") || part.startsWith("اختر ") || part.startsWith("اضغط ") -> {
                val label = part.replaceFirst(Regex("^(اضغط على|انقر على|اختار|اختر|اضغط)\\s*"), "").trim()
                if (label.isNotBlank()) result.add(AiStep("tap_text", text = label, conditionText = conditionText))
            }
            part.startsWith("ابدأ") || part.startsWith("تابع") -> {
                val label = part.removePrefix("ابدأ").removePrefix("تابع").trim()
                if (label.isNotBlank()) result.add(AiStep("tap_text", text = label, conditionText = conditionText))
            }
        }
        if (conditionText.isNotBlank() && result.isNotEmpty() && result.first().conditionText.isBlank()) {
            result[0] = result[0].copy(conditionText = conditionText)
        }
        return result
    }

    fun planRemote(
        command: String,
        screenContext: String,
        endpoint: String,
        apiKey: String,
        callback: (Result<List<AiStep>>) -> Unit
    ) {
        Thread {
            try {
                val url = URL(endpoint.trim().ifBlank { "https://api.openai.com/v1/chat/completions" })
                val connection = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 15000
                    readTimeout = 30000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
                }
                val systemPrompt = """You are the task planner for an Android accessibility automation app. Return ONLY JSON: {"steps":[...]}.
Allowed actions: tap_text{text}, type{text}, tap{x,y}, scroll{text:"up"|"down"}, back{}, wait{value milliseconds 250..60000}, press_enter{}, launch_app{text}.
Use the current visible UI context to choose exact labels. Never invent coordinates. Limit to 20 steps. If the request is unclear or impossible, return {"steps":[]}."""
                val body = JSONObject()
                    .put("model", "gpt-4o-mini")
                    .put("temperature", 0.1)
                    .put("messages", JSONArray()
                        .put(JSONObject().put("role", "system").put("content", systemPrompt))
                        .put(JSONObject().put("role", "user").put("content",
                            "Task: $command\nVisible accessibility UI context:\n$screenContext")))
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                connection.disconnect()
                if (code !in 200..299) throw IllegalStateException("AI API HTTP $code: ${response.take(300)}")
                val content = JSONObject(response).getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").getString("content")
                    .replace("```json", "").replace("```", "").trim()
                val root = JSONObject(content)
                val array = root.optJSONArray("steps") ?: JSONArray()
                val steps = mutableListOf<AiStep>()
                for (i in 0 until minOf(array.length(), 20)) {
                    val item = array.optJSONObject(i) ?: continue
                    val type = item.optString("type")
                    if (type !in setOf("tap_text", "type", "tap", "scroll", "back", "wait", "press_enter", "launch_app")) continue
                    steps.add(AiStep(type, item.optString("text").take(300),
                        item.optDouble("x", 0.0).toFloat().coerceIn(0f, 10000f),
                        item.optDouble("y", 0.0).toFloat().coerceIn(0f, 20000f),
                        item.optLong("value", 1000L).coerceIn(250L, 60000L)))
                }
                Handler(Looper.getMainLooper()).post { callback(Result.success(steps)) }
            } catch (e: Exception) {
                Handler(Looper.getMainLooper()).post { callback(Result.failure(e)) }
            }
        }.start()
    }
}
