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
    val value: Long = 0L
) {
    fun toJson(): JSONObject = JSONObject().put("type", type).put("text", text)
        .put("x", x.toDouble()).put("y", y.toDouble()).put("value", value)
}

object AiTaskPlanner {
    fun planLocal(command: String): List<AiStep> {
        val parts = command.trim().split(Regex("(?i)\\s*(?:ثم|وبعدها|بعد ذلك|،|;)\\s*"))
            .filter { it.isNotBlank() }
        val steps = mutableListOf<AiStep>()
        for (partRaw in parts) {
            val part = partRaw.trim().trimEnd('.', '!')
            when {
                Regex("^(ارجع|عودة|رجوع|اضغط رجوع)$").containsMatchIn(part) ->
                    steps.add(AiStep("back"))
                Regex("^(مرر|اسحب|انزل|انزل لأسفل|مرر لأسفل)").containsMatchIn(part) ->
                    steps.add(AiStep("scroll", text = "down"))
                Regex("^(اصعد|مرر لأعلى|اسحب لأعلى)").containsMatchIn(part) ->
                    steps.add(AiStep("scroll", text = "up"))
                part.startsWith("انتظر") || part.startsWith("استنى") -> {
                    val ms = Regex("(\\d+)").find(part)?.groupValues?.get(1)?.toLongOrNull() ?: 1000L
                    steps.add(AiStep("wait", value = ms.coerceIn(250, 10000)))
                }
                part.startsWith("اكتب ") || part.startsWith("اكتب:") || part.startsWith("أدخل ") ->
                    steps.add(AiStep("type", text = part.replaceFirst(Regex("^(اكتب:?|أدخل)\\s*"), "").trim()))
                part.startsWith("ابحث عن ") || part.startsWith("ابحث ") -> {
                    val query = part.removePrefix("ابحث عن ").removePrefix("ابحث ").trim()
                    if (query.isNotBlank()) {
                        steps.add(AiStep("type", text = query))
                        steps.add(AiStep("press_enter"))
                    }
                }
                part.startsWith("افتح تطبيق ") || part.startsWith("افتح ") ->
                    steps.add(AiStep("launch_app", text = part.removePrefix("افتح تطبيق ").removePrefix("افتح ").trim()))
                part.startsWith("اضغط على ") || part.startsWith("انقر على ") || part.startsWith("اختار ") || part.startsWith("اختر ") -> {
                    val label = part.replaceFirst(Regex("^(اضغط على|انقر على|اختار|اختر)\\s*"), "").trim()
                    if (label.isNotBlank()) steps.add(AiStep("tap_text", text = label))
                }
            }
        }
        return steps.take(20)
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
Allowed actions: tap_text{text}, type{text}, tap{x,y}, scroll{text:"up"|"down"}, back{}, wait{value milliseconds 250..10000}, press_enter{}, launch_app{text}.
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
                        item.optLong("value", 1000L).coerceIn(250L, 10000L)))
                }
                Handler(Looper.getMainLooper()).post { callback(Result.success(steps)) }
            } catch (e: Exception) {
                Handler(Looper.getMainLooper()).post { callback(Result.failure(e)) }
            }
        }.start()
    }
}
