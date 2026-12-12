package com.clicknoor.app

import android.app.Activity
import android.app.AlertDialog
import android.media.projection.MediaProjectionManager
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.content.ClipData
import android.content.ClipboardManager
import android.view.WindowManager
import android.provider.Settings
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.*
import org.json.JSONObject

class RemoteControlActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("clicknoor_remote_identity", MODE_PRIVATE) }
    private val bg = Color.rgb(8, 13, 30)
    private val accent = Color.rgb(111, 74, 230)
    private var serverInput: EditText? = null
    private var idInput: EditText? = null
    private var status: TextView? = null
    private var deviceIdLabel: TextView? = null
    private var remoteReceiverRegistered = false
    private var pendingIncomingPayload = ""
    private var overlayPromptShown = false
    private var nextButtonColor = 0
    private val remoteEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val raw = intent?.getStringExtra("payload") ?: return
            try {
                val msg = JSONObject(raw)
                when (msg.optString("type")) {
                    "device_registered" -> {
                        val id = msg.optString("deviceId")
                        deviceIdLabel?.text = "معرّف هذا الهاتف الثابت: $id"
                        status?.text = "تم تسجيل الهاتف وحفظ هويته. جاهز لاستقبال طلبات الربط."
                    }
                    "authenticated" -> status?.text = "متصل بالخادم وجاهز لاستقبال الطلبات."
                    "paired_devices" -> {
                        val devices = msg.optJSONArray("devices") ?: org.json.JSONArray()
                        prefs.edit().putString("paired_devices", devices.toString()).apply()
                        status?.text = "تم تحديث قائمة الهواتف المرتبطة: ${devices.length()}"
                    }
                    "pair_request_sent" -> status?.text = if (msg.optBoolean("targetOnline"))
                        "وصل طلب الربط إلى الهاتف الآخر؛ في انتظار موافقته."
                    else "تم حفظ طلب الربط وسيصل للهاتف الآخر عند عودته للإنترنت."
                    "pair_decision" -> status?.text = if (msg.optBoolean("accepted"))
                        "تمت الموافقة على ربط الهاتفين بنجاح."
                    else "تم رفض طلب الربط."
                    "session_requested" -> status?.text = if (msg.optBoolean("targetOnline"))
                        "تم إرسال طلب جلسة التحكم؛ في انتظار موافقة الهاتف الآخر."
                    else "تم حفظ طلب الجلسة وسيظهر للهاتف الآخر عند اتصاله."
                    "session_approved" -> status?.text = "وافق الهاتف الآخر؛ جاري تجهيز جلسة العرض والتحكم."
                    "session_rejected" -> status?.text = "رفض الهاتف الآخر جلسة التحكم."
                    "peer_temporarily_offline" -> status?.text = "انقطع اتصال الطرف الآخر مؤقتًا؛ ستتم محاولة الاستعادة تلقائيًا."
                    "error" -> status?.text = "حالة الربط: " + msg.optString("message")
                }
            } catch (_: Exception) { }
        }
    }
    private var pendingHostSessionId = ""
    private val captureRequestCode = 8145
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        render()
        if (!canShowOverlays()) promptOverlayPermission()
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 8146)
        }
        handleIncomingPayload(intent.getStringExtra("incoming_payload"))
    }
    private fun render() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.TOP; setPadding(28, 30, 28, 28)
            setBackgroundColor(bg); layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL
        }
        root.addView(TextView(this).apply { text = "التحكم عن بُعد"; textSize = 24f; setTextColor(Color.WHITE) })
        root.addView(TextView(this).apply {
            text = "اربط هاتفك مرة واحدة بمعرّف ثابت، ثم اطلب الاتصال به عند الحاجة."
            textSize = 14f; setTextColor(Color.LTGRAY); setPadding(0, 12, 0, 18)
        })
        serverInput = EditText(this).apply {
            hint = "عنوان خادم الربط المنشور"; setSingleLine(true); setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
            setText(prefs.getString("server_url", "https://clicknoor.bdw423058.workers.dev"))
        }
        root.addView(serverInput)
        root.addView(button("تشغيل استقبال طلبات الربط") {
            val url = serverInput?.text?.toString()?.trim().orEmpty()
            if (url.isBlank()) { toast("أدخل عنوان الخادم أولًا"); return@button }
            val i = Intent(this, RemoteSignalingService::class.java).setAction(RemoteSignalingService.ACTION_START)
                .putExtra(RemoteSignalingService.EXTRA_SERVER, url)
            if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            prefs.edit().putString("server_url", url).apply()
            toast("بدأ استقبال طلبات الربط")
            renderStatus()
        })
        val fixedId = RemoteIdentityStore.id(this)
        deviceIdLabel = TextView(this).apply {
            text = if (fixedId.isNullOrBlank()) "معرّف هذا الهاتف: في انتظار التسجيل" else "معرّف هذا الهاتف الثابت: $fixedId"
            textSize = 17f; setTextColor(Color.rgb(90, 220, 190)); setPadding(0, 18, 0, 8)
        }
        root.addView(deviceIdLabel)
        root.addView(button("نسخ معرّف هذا الهاتف") {
            val current = RemoteIdentityStore.id(this).orEmpty()
            if (current.isNotBlank()) {
                (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("ClickNoor ID", current))
                toast("تم نسخ معرّف الهاتف")
            } else toast("انتظر تسجيل الهاتف أولًا")
        })
        idInput = EditText(this).apply {
            hint = "معرّف الهاتف الآخر (6 أرقام)"; setSingleLine(true); setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        root.addView(idInput)
        root.addView(button("اختيار هاتف مرتبط ومحفوظ") { showPairedDevices() })
        root.addView(button("إرسال طلب ربط") {
            val id = idInput?.text?.toString()?.trim()?.uppercase().orEmpty()
            if (!id.matches(Regex("\\d{6}"))) { toast("المعرّف يجب أن يتكون من 6 أرقام"); return@button }
            send(JSONObject().put("type", "pair_request").put("targetId", id)); toast("أُرسل طلب الربط إذا كان الهاتف متصلًا")
        })
        root.addView(button("طلب التحكم في الهاتف المرتبط") {
            val id = idInput?.text?.toString()?.trim()?.uppercase().orEmpty()
            if (!id.matches(Regex("\\d{6}"))) { toast("أدخل معرّف الهاتف المرتبط المكوّن من 6 أرقام"); return@button }
            send(JSONObject().put("type", "start_session").put("peerId", id)); toast("أُرسل طلب جلسة التحكم")
        })
        root.addView(button("إيقاف استقبال الطلبات") {
            startService(Intent(this, RemoteSignalingService::class.java).setAction(RemoteSignalingService.ACTION_STOP))
            toast("تم إيقاف خدمة الربط")
        })
        status = TextView(this).apply { setTextColor(Color.LTGRAY); textSize = 13f; setPadding(0, 18, 0, 0) }
        root.addView(status)
        setContentView(ScrollView(this).apply { addView(root) })
        renderStatus()
    }
    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingPayload(intent?.getStringExtra("incoming_payload"))
    }

    private fun canShowOverlays(): Boolean =
        android.os.Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)

    private fun handleIncomingPayload(payload: String?) {
        if (payload.isNullOrBlank()) return
        if (!canShowOverlays()) {
            pendingIncomingPayload = payload
            promptOverlayPermission()
            return
        }
        pendingIncomingPayload = ""
        showApproval(payload)
    }

    private fun promptOverlayPermission() {
        if (overlayPromptShown || isFinishing) return
        overlayPromptShown = true
        AlertDialog.Builder(this)
            .setTitle("السماح بنافذة الموافقة الفورية")
            .setMessage("حتى تظهر نافذة طلب الربط أو التحكم في منتصف الشاشة فور وصوله دون فتح الإشعار، فعّل إذن الظهور فوق التطبيقات مرة واحدة.")
            .setPositiveButton("تفعيل الإذن") { _, _ ->
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                } catch (_: Exception) {
                    toast("افتح إعدادات ClickNoor وفعّل الظهور فوق التطبيقات")
                }
            }
            .setNegativeButton("ليس الآن", null)
            .show()
    }
    override fun onResume() {
        super.onResume()
        if (!remoteReceiverRegistered) {
            val filter = IntentFilter("com.clicknoor.remote.EVENT")
            if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(remoteEvents, filter, Context.RECEIVER_NOT_EXPORTED)
            else @Suppress("DEPRECATION") registerReceiver(remoteEvents, filter)
            remoteReceiverRegistered = true
        }
        val id = RemoteIdentityStore.id(this)
        deviceIdLabel?.text = if (id.isNullOrBlank()) "معرّف هذا الهاتف: في انتظار التسجيل" else "معرّف هذا الهاتف الثابت: $id"
        if (pendingIncomingPayload.isNotBlank() && canShowOverlays()) {
            val payload = pendingIncomingPayload
            pendingIncomingPayload = ""
            showApproval(payload)
        }
    }
    override fun onPause() {
        if (remoteReceiverRegistered) {
            try { unregisterReceiver(remoteEvents) } catch (_: Exception) { }
            remoteReceiverRegistered = false
        }
        super.onPause()
    }
    private fun showPairedDevices() {
        val raw = prefs.getString("paired_devices", "[]").orEmpty()
        val devices = try { org.json.JSONArray(raw) } catch (_: Exception) { org.json.JSONArray() }
        if (devices.length() == 0) {
            toast("لا توجد هواتف مرتبطة بعد. أرسل طلب ربط أولًا.")
            return
        }
        val labels = ArrayList<String>()
        val ids = ArrayList<String>()
        for (i in 0 until devices.length()) {
            val item = devices.optJSONObject(i) ?: continue
            val id = item.optString("deviceId")
            if (id.matches(Regex("\\d{6}"))) {
                ids.add(id)
                labels.add(item.optString("label", "ClickNoor") + " • " + id)
            }
        }
        if (ids.isEmpty()) {
            toast("قائمة الهواتف المرتبطة فارغة")
            return
        }
        AlertDialog.Builder(this).setTitle("اختر الهاتف المرتبط")
            .setItems(labels.toTypedArray()) { _, which ->
                idInput?.setText(ids[which])
                status?.text = "تم اختيار الهاتف: ${ids[which]}"
            }.setNegativeButton("إلغاء", null).show()
    }
    private fun renderStatus() {
        val id = RemoteIdentityStore.id(this)
        status?.text = if (id == null) "الحالة: لم يتم تسجيل هذا الهاتف بعد" else
            "معرّف الهاتف: $id\nرمز المصادقة محفوظ مشفرًا باستخدام Android Keystore."
    }
    private fun showApproval(raw: String) {
        val msg = try { JSONObject(raw) } catch (_: Exception) { return }
        val pair = msg.optString("type") == "pair_request"
        val title = if (pair) "الموافقة على ربط هاتف" else "الموافقة على التحكم عن بُعد"
        val details = if (pair) "هل توافق على ربط الهاتف صاحب المعرّف " + msg.optString("fromId") + "؟"
            else "هل تسمح للهاتف " + msg.optString("fromId") + " بطلب عرض الشاشة والتحكم؟"
        val dialog = AlertDialog.Builder(this).setTitle(title).setMessage(details)
            .setPositiveButton("موافقة") { _, _ ->
                if (pair) send(JSONObject().put("type", "pair_decision").put("requestId", msg.optString("requestId"))
                    .put("peerId", msg.optString("fromId")).put("accept", true))
                else {
                    pendingHostSessionId = msg.optString("sessionId")
                    send(JSONObject().put("type", "session_decision").put("sessionId", pendingHostSessionId).put("accept", true))
                    requestScreenCapture()
                }
                toast("تم إرسال الموافقة")
            }
            .setNegativeButton("رفض") { _, _ ->
                if (pair) send(JSONObject().put("type", "pair_decision").put("requestId", msg.optString("requestId"))
                    .put("peerId", msg.optString("fromId")).put("accept", false))
                else send(JSONObject().put("type", "session_decision").put("sessionId", msg.optString("sessionId")).put("accept", false))
            }.setCancelable(false).create()
        dialog.show()
        styleDialogButton(dialog.getButton(AlertDialog.BUTTON_POSITIVE), Color.rgb(18, 150, 105), Color.rgb(82, 205, 130))
        styleDialogButton(dialog.getButton(AlertDialog.BUTTON_NEGATIVE), Color.rgb(190, 48, 83), Color.rgb(235, 92, 120))
        dialog.window?.let { window ->
            window.setBackgroundDrawable(GradientDrawable().apply {
                setColor(Color.rgb(18, 25, 48)); cornerRadius = 28f; setStroke(2, Color.rgb(112, 91, 245))
            })
            window.decorView.post {
                val metrics = resources.displayMetrics
                window.setLayout((metrics.widthPixels * 0.90f).toInt(), (metrics.heightPixels * 0.48f).toInt())
                window.setGravity(Gravity.CENTER)
            }
        }
    }
    private fun styleDialogButton(button: Button?, start: Int, end: Int) {
        button ?: return
        val gradient = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(start, end)).apply {
            cornerRadius = 16f
            setStroke(1, Color.argb(70, 255, 255, 255))
        }
        button.background = gradient
        button.setTextColor(Color.WHITE)
        val animator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2200L
            repeatCount = android.animation.ValueAnimator.INFINITE
            repeatMode = android.animation.ValueAnimator.REVERSE
            addUpdateListener { value ->
                val color = android.animation.ArgbEvaluator().evaluate(value.animatedValue as Float, start, end) as Int
                gradient.setColors(intArrayOf(color, Color.rgb((Color.red(color) * .65f).toInt(), (Color.green(color) * .65f).toInt(), (Color.blue(color) * .65f).toInt())))
            }
        }
        button.addOnAttachStateChangeListener(object : android.view.View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: android.view.View) { animator.start() }
            override fun onViewDetachedFromWindow(v: android.view.View) { animator.cancel() }
        })
    }

    private fun requestScreenCapture() {
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION") startActivityForResult(manager.createScreenCaptureIntent(), captureRequestCode)
    }
    @Deprecated("Activity result callback used for MediaProjection consent")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != captureRequestCode) return
        if (resultCode != RESULT_OK || data == null) {
            toast("لم تتم الموافقة على مشاركة الشاشة؛ لم تبدأ الجلسة")
            send(JSONObject().put("type", "end_session").put("sessionId", pendingHostSessionId))
            return
        }
        val service = Intent(this, RemoteRtcService::class.java).setAction(RemoteRtcService.ACTION_HOST)
            .putExtra(RemoteRtcService.EXTRA_SESSION, pendingHostSessionId)
            .putExtra(RemoteRtcService.EXTRA_RESULT, resultCode)
            .putExtra(RemoteRtcService.EXTRA_PROJECTION, data)
        if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(service) else startService(service)
        toast("بدأت مشاركة الشاشة بعد موافقتك")
    }
    private fun send(json: JSONObject) {
        startService(Intent(this, RemoteSignalingService::class.java).setAction(RemoteSignalingService.ACTION_SEND)
            .putExtra(RemoteSignalingService.EXTRA_MESSAGE, json.toString()))
    }
    private fun button(label: String, click: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setTextColor(Color.WHITE); textSize = 14f
        val hue = (nextButtonColor++ * 47f) % 360f
        val base = Color.HSVToColor(floatArrayOf(hue, 0.74f, 0.88f))
        val target = Color.HSVToColor(floatArrayOf((hue + 24f) % 360f, 0.68f, 0.96f))
        val gradient = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(base, target)).apply { cornerRadius = 18f; setStroke(1, Color.argb(65, 255, 255, 255)) }
        background = gradient; stateListAnimator = null
        val animator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2600L; repeatCount = android.animation.ValueAnimator.INFINITE; repeatMode = android.animation.ValueAnimator.REVERSE
            addUpdateListener { value ->
                val color = android.animation.ArgbEvaluator().evaluate(value.animatedValue as Float, base, target) as Int
                gradient.setColors(intArrayOf(color, Color.rgb((Color.red(color) * .58f).toInt(), (Color.green(color) * .58f).toInt(), (Color.blue(color) * .58f).toInt())))
            }
        }
        addOnAttachStateChangeListener(object : android.view.View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: android.view.View) { animator.start() }
            override fun onViewDetachedFromWindow(v: android.view.View) { animator.cancel() }
        })
        setOnClickListener { click() }
    }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
