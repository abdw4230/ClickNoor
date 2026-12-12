package com.clicknoor.app

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import org.json.JSONObject
import org.webrtc.SurfaceViewRenderer
import kotlin.math.abs

class RemoteViewerActivity : Activity() {
    private lateinit var renderer: SurfaceViewRenderer
    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private var attached = false
    private val events = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                "com.clicknoor.remote.RTC_VIDEO_READY" -> attach()
                "com.clicknoor.remote.RTC_ENDED" -> finish()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        renderer = SurfaceViewRenderer(this)
        root.addView(renderer, FrameLayout.LayoutParams(-1, -1))
        val stop = Button(this).apply {
            text = "إنهاء المشاهدة"
            isAllCaps = false
            setOnClickListener {
                startService(Intent(this@RemoteViewerActivity, RemoteRtcService::class.java).setAction(RemoteRtcService.ACTION_STOP))
                finish()
            }
        }
        root.addView(stop, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END))
        val hint = TextView(this).apply {
            text = "المس الشاشة لإرسال نقرة للهاتف الآخر"
            setTextColor(Color.WHITE)
            setBackgroundColor(0x88000000.toInt())
            setPadding(14, 8, 14, 8)
        }
        root.addView(hint, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        setContentView(root)
        renderer.setOnTouchListener { _, event -> handleTouch(event) }
        val filter = IntentFilter().apply {
            addAction("com.clicknoor.remote.RTC_VIDEO_READY")
            addAction("com.clicknoor.remote.RTC_ENDED")
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(events, filter, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("DEPRECATION") registerReceiver(events, filter)
        attach()
    }

    private fun attach() {
        if (!attached && RemoteRtcService.remoteVideoTrack != null) {
            RemoteRtcService.attachRenderer(renderer)
            attached = true
        }
    }

    private fun handleTouch(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                downAt = System.currentTimeMillis()
                return true
            }
            MotionEvent.ACTION_UP -> {
                val width = renderer.width.coerceAtLeast(1).toFloat()
                val height = renderer.height.coerceAtLeast(1).toFloat()
                val x1 = (downX / width).coerceIn(0f, 1f)
                val y1 = (downY / height).coerceIn(0f, 1f)
                val x2 = (event.x / width).coerceIn(0f, 1f)
                val y2 = (event.y / height).coerceIn(0f, 1f)
                val dx = abs(event.x - downX)
                val dy = abs(event.y - downY)
                val elapsed = System.currentTimeMillis() - downAt
                val payload = when {
                    dx > 35f || dy > 35f -> JSONObject().put("action", "swipe")
                        .put("x1", x1).put("y1", y1).put("x2", x2).put("y2", y2)
                        .put("duration", elapsed.coerceIn(180L, 1200L))
                    elapsed >= 600L -> JSONObject().put("action", "long").put("x", x1).put("y", y1)
                        .put("duration", elapsed.coerceIn(650L, 3000L))
                    else -> JSONObject().put("action", "tap").put("x", x1).put("y", y1)
                }
                if (!RemoteRtcService.sendGesture(payload)) {
                    android.widget.Toast.makeText(this, "قناة التحكم غير متصلة", android.widget.Toast.LENGTH_SHORT).show()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> return true
        }
        return true
    }

    override fun onDestroy() {
        try { unregisterReceiver(events) } catch (_: Exception) { }
        if (attached) RemoteRtcService.detachRenderer(renderer) else renderer.release()
        super.onDestroy()
    }
}
