package com.clicknoor.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Local, bounded diagnostic journal. Never pass passwords, message bodies, or user-entered text.
 * The journal survives process death and device restarts through SharedPreferences.
 */
object ClickNoorDiagnostics {
    private const val PREFS = "clicknoor_diagnostics"
    private const val KEY_EVENTS = "events"
    private const val MAX_EVENTS = 2000
    private const val MAX_DETAIL = 240

    @Synchronized
    fun log(context: Context, area: String, action: String, detail: String = "") {
        try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val old = try { JSONArray(prefs.getString(KEY_EVENTS, "[]")) } catch (_: Exception) { JSONArray() }
            val event = JSONObject()
                .put("time", System.currentTimeMillis())
                .put("area", area.take(40))
                .put("action", action.take(80))
                .put("detail", detail.replace(Regex("[\\r\\n\\t]"), " ").take(MAX_DETAIL))
            val next = JSONArray()
            val start = (old.length() - MAX_EVENTS + 1).coerceAtLeast(0)
            for (i in start until old.length()) next.put(old.get(i))
            next.put(event)
            prefs.edit().putString(KEY_EVENTS, next.toString()).commit()
        } catch (_: Exception) {
            // Diagnostics must never crash or block the feature being diagnosed.
        }
    }

    fun export(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val events = try { JSONArray(prefs.getString(KEY_EVENTS, "[]")) } catch (_: Exception) { JSONArray() }
        return JSONObject()
            .put("format", "clicknoor-diagnostics-v1")
            .put("exportedAt", System.currentTimeMillis())
            .put("eventCount", events.length())
            .put("events", events)
            .toString(2)
    }

    fun recent(context: Context, count: Int = 100): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val events = try { JSONArray(prefs.getString(KEY_EVENTS, "[]")) } catch (_: Exception) { JSONArray() }
        val start = (events.length() - count.coerceIn(1, MAX_EVENTS)).coerceAtLeast(0)
        val out = JSONArray()
        for (i in start until events.length()) out.put(events.get(i))
        return out.toString(2)
    }

    fun count(context: Context): Int {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return try { JSONArray(prefs.getString(KEY_EVENTS, "[]")).length() } catch (_: Exception) { 0 }
    }

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_EVENTS).commit()
        log(context, "diagnostics", "journal_cleared")
    }
}
