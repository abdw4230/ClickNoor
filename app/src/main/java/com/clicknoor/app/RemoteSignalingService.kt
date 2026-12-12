package com.clicknoor.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import androidx.core.app.NotificationCompat
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class RemoteSignalingService : Service() {
    companion object {
        const val ACTION_START = "com.clicknoor.remote.START"
        const val ACTION_STOP = "com.clicknoor.remote.STOP"
        const val ACTION_SEND = "com.clicknoor.remote.SEND"
        const val EXTRA_SERVER = "server_url"
        const val EXTRA_MESSAGE = "message"
        private const val CHANNEL = "clicknoor_remote"
        private const val NOTIFICATION_ID = 8142
    }
    private val handler = Handler(Looper.getMainLooper())
    private var client: OkHttpClient? = null
    private var socket: WebSocket? = null
    private var serverUrl = ""
    private var retryDelay = 1500L
    private var stopped = false
    private var authenticated = false
    private val pendingOutgoing = java.util.concurrent.ConcurrentLinkedQueue<String>()

    override fun onCreate() { super.onCreate(); createChannel() }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopped = true; authenticated = false; getSharedPreferences("clicknoor_remote_identity", MODE_PRIVATE).edit().putBoolean("remote_listening_enabled", false).apply(); handler.removeCallbacksAndMessages(null); socket?.close(1000, "User stopped")
                stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return START_NOT_STICKY
            }
            ACTION_SEND -> {
                intent.getStringExtra(EXTRA_MESSAGE)?.let {
                    val active = socket
                    if (!authenticated || active == null || !active.send(it)) pendingOutgoing.add(it)
                }
            }
            ACTION_START -> {
                stopped = false
                getSharedPreferences("clicknoor_remote_identity", MODE_PRIVATE).edit().putBoolean("remote_listening_enabled", true).apply()
                authenticated = false
                serverUrl = intent.getStringExtra(EXTRA_SERVER).orEmpty().trim()
                if (serverUrl.isNotBlank()) getSharedPreferences("clicknoor_remote_identity", MODE_PRIVATE).edit().putString("server_url", serverUrl).apply()
            }
        }
        if (serverUrl.isBlank()) serverUrl = getSharedPreferences("clicknoor_remote_identity", MODE_PRIVATE).getString("server_url", "").orEmpty()
        startForeground(NOTIFICATION_ID, statusNotification("خدمة استقبال طلبات الربط تعمل"))
        if (serverUrl.isNotBlank() && socket == null) connect()
        return START_STICKY
    }
    private fun connect() {
        if (stopped || serverUrl.isBlank()) return
        try {
            val url = when {
                serverUrl.startsWith("https://") -> "wss://" + serverUrl.removePrefix("https://").trimEnd('/')
                serverUrl.startsWith("http://") -> "ws://" + serverUrl.removePrefix("http://").trimEnd('/')
                serverUrl.startsWith("ws://") || serverUrl.startsWith("wss://") -> serverUrl.trimEnd('/')
                else -> "wss://$serverUrl"
            }
            client = OkHttpClient.Builder().pingInterval(25, TimeUnit.SECONDS).connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.MILLISECONDS).build()
            socket = client!!.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    authenticated = false
                    retryDelay = 1500L
                    val id = RemoteIdentityStore.id(this@RemoteSignalingService)
                    val token = RemoteIdentityStore.token(this@RemoteSignalingService)
                    val auth = if (!id.isNullOrBlank() && !token.isNullOrBlank())
                        JSONObject().put("type", "authenticate").put("deviceId", id).put("deviceToken", token)
                    else JSONObject().put("type", "register_device").put("label", Build.MODEL ?: "ClickNoor")
                    webSocket.send(auth.toString())
                    updateNotification("متصل بخادم الربط — جاري تأكيد هوية الهاتف")
                }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    try {
                        val msg = JSONObject(text)
                        when (msg.optString("type")) {
                            "device_registered" -> {
                                val id = msg.optString("deviceId"); val token = msg.optString("deviceToken")
                                if (id.isNotBlank() && token.isNotBlank()) RemoteIdentityStore.save(this@RemoteSignalingService, id, token)
                                authenticated = true
                                flushOutgoing(webSocket)
                                updateNotification("معرّف الهاتف الثابت: $id")
                            }
                            "ice_config" -> {
                                getSharedPreferences("clicknoor_remote_identity", MODE_PRIVATE).edit()
                                    .putString("ice_servers", msg.optJSONArray("servers")?.toString()).apply()
                            }
                            "paired_devices" -> {
                                getSharedPreferences("clicknoor_remote_identity", MODE_PRIVATE).edit()
                                    .putString("paired_devices", msg.optJSONArray("devices")?.toString() ?: "[]").apply()
                            }
                            "authenticated" -> {
                                authenticated = true
                                flushOutgoing(webSocket)
                                updateNotification("جاهز لاستقبال طلبات الربط • " + msg.optString("deviceId"))
                            }
                            "pair_request" -> showIncoming("طلب ربط جديد", "هاتف " + msg.optString("fromId") + " يريد إضافتك", msg)
                            "incoming_session" -> showIncoming("طلب تحكم عن بُعد", "طلب اتصال من " + msg.optString("fromId"), msg)
                            "peer_temporarily_offline" -> updateNotification("انقطع الإنترنت لدى الطرف الآخر — في انتظار عودته")
                            "session_restore" -> {
                                updateNotification("تم استعادة حالة جلسة الاتصال")
                                if (msg.optString("role") == "viewer") startViewerSession(msg.optString("sessionId"))
                            }
                            "session_approved" -> {
                                updateNotification("تمت الموافقة على الاتصال")
                                if (msg.optString("role") == "viewer") startViewerSession(msg.optString("sessionId"))
                            }
                            "session_ended", "session_rejected" -> {
                                updateNotification("انتهت جلسة التحكم")
                                stopService(Intent(this@RemoteSignalingService, RemoteRtcService::class.java))
                            }
                            "signal" -> RemoteRtcService.deliverSignal(this@RemoteSignalingService, text)
                            "error" -> updateNotification("خطأ في الربط: " + msg.optString("message"))
                        }
                        if (msg.optString("type") != "signal") {
                            sendBroadcast(Intent("com.clicknoor.remote.EVENT").setPackage(packageName).putExtra("payload", text))
                        }
                    } catch (_: Exception) { }
                }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { disconnected() }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { disconnected() }
            })
        } catch (_: Exception) { disconnected() }
    }
    private fun flushOutgoing(webSocket: WebSocket) {
        while (true) {
            val queued = pendingOutgoing.poll() ?: break
            if (!webSocket.send(queued)) { pendingOutgoing.add(queued); break }
        }
    }
    private fun startViewerSession(sessionId: String) {
        if (sessionId.isBlank()) return
        val i = Intent(this, RemoteRtcService::class.java).setAction(RemoteRtcService.ACTION_VIEWER)
            .putExtra(RemoteRtcService.EXTRA_SESSION, sessionId)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        val open = Intent(this, RemoteViewerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pi = PendingIntent.getActivity(this, sessionId.hashCode(), open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        try { startActivity(open) } catch (_: Exception) { /* Full-screen notification remains available if background launch is restricted. */ }
        val n = NotificationCompat.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("تمت الموافقة على جلسة ClickNoor").setContentText("اضغط لعرض الشاشة والتحكم").setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true).setContentIntent(pi).build()
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(sessionId.hashCode(), n)
    }
    private fun disconnected() {
        authenticated = false
        socket = null
        if (stopped) return
        updateNotification("انقطع الاتصال — إعادة المحاولة تلقائيًا")
        handler.removeCallbacks(reconnect)
        handler.postDelayed(reconnect, retryDelay)
        retryDelay = (retryDelay * 2).coerceAtMost(30000L)
    }
    private val reconnect = Runnable { if (!stopped) connect() }
    private fun showIncoming(title: String, body: String, msg: JSONObject) {
        val raw = msg.toString()
        val open = Intent(this, RemoteControlActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("incoming_payload", raw)
        val requestKey = msg.optString("requestId", msg.optString("sessionId"))
        val pi = PendingIntent.getActivity(this, requestKey.hashCode(), open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        // With the one-time overlay permission, Android permits this incoming approval screen
        // to appear immediately instead of requiring a notification tap.
        if (Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)) {
            try { startActivity(open) } catch (_: Exception) { }
        }
        val n = NotificationCompat.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle(title).setContentText(body).setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL).setAutoCancel(true).setContentIntent(pi)
            .setFullScreenIntent(pi, true).addAction(0, "فتح للموافقة", pi).build()
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(requestKey.hashCode(), n)
    }
    private fun statusNotification(text: String): Notification = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth).setContentTitle("ClickNoor • الربط عن بُعد")
        .setContentText(text).setOngoing(true).setCategory(NotificationCompat.CATEGORY_SERVICE).build()
    private fun updateNotification(text: String) { (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIFICATION_ID, statusNotification(text)) }
    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, "الربط والتحكم عن بُعد", NotificationManager.IMPORTANCE_HIGH)
            channel.description = "إشعارات طلبات الربط وجلسات التحكم عن بُعد"
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }
    override fun onDestroy() {
        stopped = true; handler.removeCallbacksAndMessages(null); socket?.close(1000, "Service destroyed")
        client?.dispatcher?.executorService?.shutdown(); super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}
