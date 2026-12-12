package com.clicknoor.app

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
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

// In-app transport diagnostics are read-only and never expose ICE credentials.
class RemoteViewerActivity : Activity() {
    private lateinit var renderer: SurfaceViewRenderer
    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private var attached = false
    private var sourceWidth = RemoteRtcService.remoteVideoWidth
    private var sourceHeight = RemoteRtcService.remoteVideoHeight
    private lateinit var overlay: TextView
    private lateinit var diagnosticPanel: TextView
    private var diagnosticsVisible = false
    private val diagnosticItems = linkedMapOf<String, String>()
    private var videoReady = RemoteRtcService.remoteVideoTrack != null
    private var channelReady = RemoteRtcService.controlChannelOpen
    private var iceState = "NEW"
    private val events = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                "com.clicknoor.remote.RTC_VIDEO_READY" -> { videoReady = true; attach(); updateOverlay() }
                "com.clicknoor.remote.RTC_CHANNEL_STATE" -> { channelReady = intent?.getBooleanExtra("open", false) == true; updateOverlay() }
                "com.clicknoor.remote.RTC_ICE_STATE" -> { iceState = intent?.getStringExtra("state") ?: "UNKNOWN"; updateOverlay() }
                "com.clicknoor.remote.RTC_VIDEO_DIMENSIONS" -> {
                    sourceWidth = intent?.getIntExtra("width", 0) ?: 0
                    sourceHeight = intent?.getIntExtra("height", 0) ?: 0
                }
                "com.clicknoor.remote.RTC_DIAGNOSTICS" -> {
                    val key = intent?.getStringExtra("key") ?: return
                    val value = intent.getStringExtra("value") ?: ""
                    diagnosticItems[key] = value
                    renderDiagnostics()
                }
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
            text = "إنهاء المشاهدة"; isAllCaps = false; setTextColor(Color.WHITE)
            val gradient = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.rgb(185, 55, 100), Color.rgb(105, 55, 190))).apply { cornerRadius = 18f }
            background = gradient
            val animator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 2400L; repeatCount = android.animation.ValueAnimator.INFINITE; repeatMode = android.animation.ValueAnimator.REVERSE
                addUpdateListener { value ->
                    val c = android.animation.ArgbEvaluator().evaluate(value.animatedValue as Float, Color.rgb(185, 55, 100), Color.rgb(40, 170, 195)) as Int
                    gradient.setColors(intArrayOf(c, Color.rgb((Color.red(c) * .60f).toInt(), (Color.green(c) * .60f).toInt(), (Color.blue(c) * .60f).toInt())))
                }
            }
            addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) { animator.start() }
                override fun onViewDetachedFromWindow(v: View) { animator.cancel() }
            })
            setOnClickListener {
                startService(Intent(this@RemoteViewerActivity, RemoteRtcService::class.java).setAction(RemoteRtcService.ACTION_STOP))
                finish()
            }
        }
        root.addView(stop, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END))
        val diagnosticButton = Button(this).apply {
            text = "تشخيص الاتصال"; isAllCaps = false; setTextColor(Color.WHITE)
            setBackgroundColor(0xFF34466F.toInt())
            setOnClickListener {
                diagnosticsVisible = !diagnosticsVisible
                diagnosticPanel.visibility = if (diagnosticsVisible) View.VISIBLE else View.GONE
                renderDiagnostics()
            }
        }
        root.addView(diagnosticButton, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START))
        diagnosticPanel = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 12f; gravity = Gravity.START
            setPadding(18, 14, 18, 14); setBackgroundColor(0xE6202940.toInt())
            visibility = View.GONE
        }
        val diagnosticParams = FrameLayout.LayoutParams(-1, -2, Gravity.CENTER)
        diagnosticParams.setMargins(20, 90, 20, 90)
        root.addView(diagnosticPanel, diagnosticParams)
        val hint = TextView(this).apply {
            text = "المس الشاشة لإرسال نقرة للهاتف الآخر"
            setTextColor(Color.WHITE)
            setBackgroundColor(0x88000000.toInt())
            setPadding(14, 8, 14, 8)
        }
        root.addView(hint, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        overlay = TextView(this).apply {
            text = "جاري الاتصال بالهاتف واستقبال الشاشة…"
            setTextColor(Color.WHITE); textSize = 16f; gravity = Gravity.CENTER
            setPadding(24, 18, 24, 18); setBackgroundColor(0xCC17213D.toInt())
        }
        root.addView(overlay, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        setContentView(root)
        renderer.setOnTouchListener { _, event -> handleTouch(event) }
        val filter = IntentFilter().apply {
            addAction("com.clicknoor.remote.RTC_VIDEO_READY")
            addAction("com.clicknoor.remote.RTC_CHANNEL_STATE")
            addAction("com.clicknoor.remote.RTC_ICE_STATE")
            addAction("com.clicknoor.remote.RTC_VIDEO_DIMENSIONS")
            addAction("com.clicknoor.remote.RTC_ENDED")
            addAction("com.clicknoor.remote.RTC_DIAGNOSTICS")
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(events, filter, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("DEPRECATION") registerReceiver(events, filter)
        diagnosticItems.putAll(RemoteRtcService.diagnosticSnapshot())
        attach()
        updateOverlay()
        renderDiagnostics()
    }

    private fun attach() {
        if (!attached && RemoteRtcService.remoteVideoTrack != null) {
            attached = RemoteRtcService.attachRenderer(renderer)
            if (!attached) {
                overlay.text = "تم الاتصال • إعادة تهيئة عارض الشاشة…"
                overlay.visibility = View.VISIBLE
            }
        }
    }

    private fun renderDiagnostics() {
        if (!::diagnosticPanel.isInitialized) return
        val rows = diagnosticItems.entries.joinToString("\n") { "${it.key}: ${it.value}" }
        diagnosticPanel.text = "تشخيص WebRTC\n" + if (rows.isBlank()) "في انتظار بيانات الاتصال…" else rows
    }

    private fun updateOverlay() {
        overlay.visibility = if (videoReady && channelReady) View.GONE else View.VISIBLE
        overlay.text = when {
            !videoReady && iceState == "FAILED" -> "تعذر إنشاء اتصال فيديو عبر الشبكة. قد تحتاج هذه الشبكة إلى خادم TURN."
            !videoReady && iceState == "DISCONNECTED" -> "انقطع مسار الفيديو • جارٍ محاولة إعادة الاتصال…"
            !videoReady -> "جاري استقبال صورة الشاشة… • حالة الشبكة: $iceState"
            !channelReady -> "الصورة وصلت • جاري تجهيز قناة التحكم…"
            else -> "متصل وجاهز للتحكم"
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
                val first = mapToSource(downX, downY, width, height) ?: return true
                val second = mapToSource(event.x, event.y, width, height) ?: return true
                val x1 = first.first
                val y1 = first.second
                val x2 = second.first
                val y2 = second.second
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

    private fun mapToSource(x: Float, y: Float, viewWidth: Float, viewHeight: Float): Pair<Float, Float>? {
        if (sourceWidth <= 0 || sourceHeight <= 0) return (x / viewWidth).coerceIn(0f, 1f) to (y / viewHeight).coerceIn(0f, 1f)
        val sourceAspect = sourceWidth.toFloat() / sourceHeight.toFloat()
        val viewAspect = viewWidth / viewHeight
        val contentWidth: Float
        val contentHeight: Float
        val left: Float
        val top: Float
        if (viewAspect > sourceAspect) {
            contentHeight = viewHeight
            contentWidth = viewHeight * sourceAspect
            left = (viewWidth - contentWidth) / 2f
            top = 0f
        } else {
            contentWidth = viewWidth
            contentHeight = viewWidth / sourceAspect
            left = 0f
            top = (viewHeight - contentHeight) / 2f
        }
        val nx = (x - left) / contentWidth
        val ny = (y - top) / contentHeight
        if (nx !in 0f..1f || ny !in 0f..1f) return null
        return nx to ny
    }

    override fun onDestroy() {
        try { unregisterReceiver(events) } catch (_: Exception) { }
        if (attached) RemoteRtcService.detachRenderer(renderer) else renderer.release()
        super.onDestroy()
    }
}
