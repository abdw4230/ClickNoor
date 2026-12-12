package com.clicknoor.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import org.json.JSONObject
import org.webrtc.*
import java.nio.ByteBuffer
import android.util.DisplayMetrics
import android.view.WindowManager

class RemoteRtcService : Service() {
    companion object {
        const val ACTION_HOST = "com.clicknoor.remote.RTC_HOST"
        const val ACTION_VIEWER = "com.clicknoor.remote.RTC_VIEWER"
        const val ACTION_STOP = "com.clicknoor.remote.RTC_STOP"
        const val ACTION_REMOTE_END = "com.clicknoor.remote.RTC_REMOTE_END"
        const val EXTRA_SESSION = "rtc_session_id"
        const val EXTRA_RESULT = "rtc_result_code"
        const val EXTRA_PROJECTION = "rtc_projection_data"
        const val ACTION_REMOTE_GESTURE = "com.clicknoor.remote.GESTURE"
        @Volatile var remoteVideoTrack: VideoTrack? = null
        @Volatile var sharedEgl: EglBase? = null
        @Volatile var remoteVideoWidth: Int = 0
        @Volatile var remoteVideoHeight: Int = 0
        @Volatile var controlChannelOpen: Boolean = false
        @Volatile private var instance: RemoteRtcService? = null
        private val pendingSignalEnvelopes = java.util.concurrent.ConcurrentLinkedQueue<String>()
        private val diagnosticValues = java.util.concurrent.ConcurrentHashMap<String, String>()
        fun diagnosticSnapshot(): Map<String, String> = HashMap(diagnosticValues)
        fun deliverSignal(context: Context, raw: String) {
            val service = instance
            if (service == null || !service.receiverRegistered || service.peer == null) {
                pendingSignalEnvelopes.add(raw)
            } else {
                context.sendBroadcast(Intent("com.clicknoor.remote.EVENT").setPackage(context.packageName).putExtra("payload", raw))
            }
        }
        fun attachRenderer(renderer: SurfaceViewRenderer): Boolean {
            val egl = sharedEgl ?: return false
            return try {
                renderer.init(egl.eglBaseContext, null)
                renderer.setEnableHardwareScaler(true)
                renderer.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                renderer.setMirror(false)
                remoteVideoTrack?.let { track ->
                    track.setEnabled(true)
                    track.addSink(renderer)
                } ?: run {
                    renderer.release()
                    return false
                }
                true
            } catch (_: Exception) {
                try { renderer.release() } catch (_: Exception) { }
                false
            }
        }
        fun detachRenderer(renderer: SurfaceViewRenderer) {
            remoteVideoTrack?.removeSink(renderer)
            renderer.release()
        }
        fun sendGesture(payload: JSONObject): Boolean = instance?.sendData(payload.toString()) ?: false
    }

    private var sessionId = ""
    private var captureWidth = 0
    private var captureHeight = 0
    private var host = false
    private var factory: PeerConnectionFactory? = null
    private var peer: PeerConnection? = null
    private var capturer: ScreenCapturerAndroid? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var dataChannel: DataChannel? = null
    private var projection: MediaProjection? = null
    private var receiverRegistered = false
    private var remoteDescriptionReady = false
    private val pendingRemoteIce = java.util.concurrent.ConcurrentLinkedQueue<IceCandidate>()
    private var localIceCount = 0
    private var remoteIceCount = 0
    private var sentSignalCount = 0
    private var receivedSignalCount = 0

    private fun diagnostic(key: String, value: String) {
        diagnosticValues[key] = value
        sendBroadcast(Intent("com.clicknoor.remote.RTC_DIAGNOSTICS").setPackage(packageName)
            .putExtra("key", key).putExtra("value", value))
    }

    private val signalingReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val raw = intent?.getStringExtra("payload") ?: return
            try {
                val envelope = JSONObject(raw)
                if (envelope.optString("sessionId") != sessionId) return
                when (envelope.optString("type")) {
                    "signal" -> handleSignal(envelope.optJSONObject("data") ?: return)
                    "session_restore" -> if (host) restartIceOffer()
                }
            } catch (_: Exception) { }
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        val filter = IntentFilter("com.clicknoor.remote.EVENT")
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(signalingReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("DEPRECATION") registerReceiver(signalingReceiver, filter)
        receiverRegistered = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSession(true)
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_REMOTE_END) {
            stopSession(false)
            return START_NOT_STICKY
        }
        val startIntent = intent ?: run { stopSelf(); return START_NOT_STICKY }
        if (peer != null) return START_STICKY
        diagnosticValues.clear()
        diagnostic("الدور", if (startIntent.action == ACTION_HOST) "مشاركة الشاشة" else "مشاهدة")
        diagnostic("تهيئة الخدمة", "بدأت")
        sessionId = startIntent.getStringExtra(EXTRA_SESSION).orEmpty()
        if (sessionId.isBlank()) { stopSelf(); return START_NOT_STICKY }
        host = startIntent.action == ACTION_HOST
        val notification = notification(if (host) "مشاركة الشاشة نشطة بموافقتك" else "متصل بجلسة المشاهدة")
        if (Build.VERSION.SDK_INT >= 29 && host) {
            startForeground(8143, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else if (Build.VERSION.SDK_INT >= 29) {
            startForeground(8143, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else startForeground(8143, notification)
        try {
            initializePeer()
            drainPendingSignals()
            if (host) {
                val result = startIntent.getIntExtra(EXTRA_RESULT, 0)
                val data = if (Build.VERSION.SDK_INT >= 33) startIntent.getParcelableExtra(EXTRA_PROJECTION, Intent::class.java)
                    else @Suppress("DEPRECATION") startIntent.getParcelableExtra(EXTRA_PROJECTION)
                if (result != android.app.Activity.RESULT_OK || data == null) {
                    updateNotification("لم يتم منح إذن مشاركة الشاشة")
                    stopSession(true)
                    return START_NOT_STICKY
                }
                startScreenCapture(data)
                createOffer()
            }
        } catch (e: Exception) {
            updateNotification("تعذر بدء جلسة WebRTC: ${e.message ?: "خطأ غير معروف"}")
            stopSession(true)
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun drainPendingSignals() {
        while (true) {
            val raw = pendingSignalEnvelopes.poll() ?: break
            try {
                val envelope = JSONObject(raw)
                if (envelope.optString("sessionId") == sessionId) {
                    sendBroadcast(Intent("com.clicknoor.remote.EVENT").setPackage(packageName).putExtra("payload", raw))
                }
            } catch (_: Exception) { }
        }
    }

    private fun initializePeer() {
        if (factory != null) return
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(applicationContext).createInitializationOptions()
        )
        val egl = EglBase.create()
        sharedEgl = egl
        val encoder = DefaultVideoEncoderFactory(egl.eglBaseContext, true, true)
        val decoder = DefaultVideoDecoderFactory(egl.eglBaseContext)
        factory = PeerConnectionFactory.builder().setVideoEncoderFactory(encoder)
            .setVideoDecoderFactory(decoder).createPeerConnectionFactory()
        val ice = buildIceServers()
        val config = PeerConnection.RTCConfiguration(ice).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        peer = factory?.createPeerConnection(config, object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState) { diagnostic("Signaling", state.name) }
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
                diagnostic("ICE", state.name)
                when (state) {
                    PeerConnection.IceConnectionState.DISCONNECTED,
                    PeerConnection.IceConnectionState.FAILED -> {
                        adaptScreenBandwidth(220_000, 6)
                        updateNotification("الشبكة ضعيفة — تم تقليل جودة البث لتثبيت الاتصال")
                    }
                    PeerConnection.IceConnectionState.CONNECTED,
                    PeerConnection.IceConnectionState.COMPLETED -> {
                        adaptScreenBandwidth(500_000, 10)
                        updateNotification("اتصال الشاشة نشط")
                    }
                    else -> updateNotification("حالة اتصال WebRTC: $state")
                }
                sendBroadcast(Intent("com.clicknoor.remote.RTC_ICE_STATE").setPackage(packageName).putExtra("state", state.name))
                if (state == PeerConnection.IceConnectionState.FAILED || state == PeerConnection.IceConnectionState.CLOSED) {
                    getSharedPreferences("clicknoor_remote_identity", MODE_PRIVATE).edit().putBoolean("remote_control_active", false).apply()
                }
            }
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) { diagnostic("جمع ICE", state.name) }
            override fun onIceCandidate(candidate: IceCandidate) {
                localIceCount++
                diagnostic("مرشحو ICE المحليون", localIceCount.toString())
                val type = when {
                    candidate.sdp.contains(" typ relay") -> "relay"
                    candidate.sdp.contains(" typ srflx") -> "srflx"
                    candidate.sdp.contains(" typ host") -> "host"
                    else -> "unknown"
                }
                diagnostic("آخر نوع مرشح محلي", type)
                sendSignal(JSONObject().put("kind", "ice").put("sdpMid", candidate.sdpMid)
                    .put("sdpMLineIndex", candidate.sdpMLineIndex).put("candidate", candidate.sdp))
            }
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) {}
            override fun onAddStream(stream: MediaStream) { stream.videoTracks.firstOrNull()?.let(::showRemoteVideo) }
            override fun onRemoveStream(stream: MediaStream) { remoteVideoTrack = null }
            override fun onDataChannel(channel: DataChannel) { observeDataChannel(channel) }
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(receiver: RtpReceiver, mediaStreams: Array<out MediaStream>) {
                (receiver.track() as? VideoTrack)?.let(::showRemoteVideo)
            }
            override fun onTrack(transceiver: RtpTransceiver) {
                (transceiver.receiver.track() as? VideoTrack)?.let(::showRemoteVideo)
            }
        }) ?: error("PeerConnection creation failed")
        diagnostic("PeerConnection", if (peer != null) "تم الإنشاء" else "فشل الإنشاء")
        diagnostic("مصدر الفيديو", if (host) "بانتظار بدء الالتقاط" else "بانتظار المسار البعيد")
    }

    private fun buildIceServers(): List<PeerConnection.IceServer> {
        val result = ArrayList<PeerConnection.IceServer>()
        val raw = getSharedPreferences("clicknoor_remote_identity", MODE_PRIVATE).getString("ice_servers", null)
        try {
            val servers = if (raw.isNullOrBlank()) null else org.json.JSONArray(raw)
            if (servers != null) for (i in 0 until servers.length()) {
                val item = servers.optJSONObject(i) ?: continue
                val urls = item.optJSONArray("urls")
                val values = if (urls != null) (0 until urls.length()).mapNotNull { urls.optString(it).takeIf(String::isNotBlank) }
                    else listOf(item.optString("urls")).filter(String::isNotBlank)
                for (url in values) {
                    val builder = PeerConnection.IceServer.builder(url)
                    if (item.has("username")) builder.setUsername(item.optString("username"))
                    if (item.has("credential")) builder.setPassword(item.optString("credential"))
                    result.add(builder.createIceServer())
                }
            }
        } catch (_: Exception) { }
        if (result.isEmpty()) result.add(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer())
        diagnostic("خوادم ICE", result.size.toString())
        diagnostic("خادم TURN", if (result.any { server -> server.urls.any { it.startsWith("turn:", true) || it.startsWith("turns:", true) } }) "موجود بالإعدادات" else "غير موجود بالإعدادات")
        return result
    }

    private fun startScreenCapture(data: Intent) {
        val egl = sharedEgl ?: error("EGL unavailable")
        val f = factory ?: error("WebRTC factory unavailable")
        capturer = ScreenCapturerAndroid(data, object : MediaProjection.Callback() {
            override fun onStop() {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    updateNotification("تم إيقاف مشاركة الشاشة من النظام")
                    stopSession(true)
                }
            }
        })
        val textureHelper = SurfaceTextureHelper.create("ClickNoorScreenCapture", egl.eglBaseContext)
        videoSource = f.createVideoSource(true)
        capturer!!.initialize(textureHelper, applicationContext, videoSource!!.capturerObserver)
        videoTrack = f.createVideoTrack("clicknoor-screen", videoSource!!)
        videoTrack!!.setEnabled(true)
        val sender = peer?.addTrack(videoTrack!!, listOf("clicknoor-screen-stream"))
        // Keep screen sharing usable on weak mobile connections: cap the long edge
        // at 720 px and start at 10 fps. WebRTC can then spend bandwidth on text clarity.
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION") (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        val sourceWidth = metrics.widthPixels.coerceAtLeast(320)
        val sourceHeight = metrics.heightPixels.coerceAtLeast(320)
        val scale = minOf(1f, 720f / maxOf(sourceWidth, sourceHeight).toFloat())
        captureWidth = ((sourceWidth * scale).toInt() / 2 * 2).coerceAtLeast(320)
        captureHeight = ((sourceHeight * scale).toInt() / 2 * 2).coerceAtLeast(320)
        sender?.let { tuneScreenSender(it) }
        capturer!!.startCapture(captureWidth, captureHeight, 10)
        getSharedPreferences("clicknoor_remote_identity", MODE_PRIVATE).edit().putBoolean("remote_control_active", false).apply()
    }

    private fun tuneScreenSender(sender: RtpSender) = setEncodingLimits(sender, 500_000, 10)

    private fun adaptScreenBandwidth(maxBitrate: Int, fps: Int) {
        if (!host) return
        peer?.senders?.forEach { sender ->
            if (sender.track()?.kind() == "video") setEncodingLimits(sender, maxBitrate, fps)
        }
    }

    private fun setEncodingLimits(sender: RtpSender, maxBitrate: Int, fps: Int) {
        try {
            val parameters = sender.parameters
            parameters.encodings?.forEach { encoding ->
                encoding.maxBitrateBps = maxBitrate
                encoding.maxFramerate = fps
            }
            sender.setParameters(parameters)
        } catch (_: Exception) {
            // Older device codecs may reject runtime encoding limits; capture remains capped.
        }
    }

    private fun createOffer(iceRestart: Boolean = false) {
        val pc = peer ?: return
        val constraints = MediaConstraints()
        if (iceRestart) constraints.mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
        if (!iceRestart) pc.createDataChannel("clicknoor-control", DataChannel.Init()).also(::observeDataChannel)
        diagnostic("SDP", if (iceRestart) "إنشاء عرض لإعادة ICE" else "إنشاء Offer")
        pc.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(description: SessionDescription) {
                diagnostic("SDP المحلي", "Offer جاهز")
                pc.setLocalDescription(object : SimpleSdpObserver() {
                    override fun onSetSuccess() {
                        diagnostic("SDP المحلي", "Offer مثبت")
                        sendSignal(JSONObject().put("kind", "offer").put("sdp", description.description)
                            .put("width", captureWidth).put("height", captureHeight))
                    }
                    override fun onSetFailure(error: String) { updateNotification("تعذر تجهيز عرض الشاشة: $error") }
                }, description)
            }
            override fun onCreateFailure(error: String) { updateNotification("تعذر إنشاء اتصال الشاشة: $error") }
        }, constraints)
    }

    private fun restartIceOffer() {
        val pc = peer ?: return
        try {
            remoteDescriptionReady = false
            pc.restartIce()
            createOffer(true)
            updateNotification("عاد اتصال الإشارة — جاري إعادة تفاوض WebRTC")
        } catch (_: Exception) {
            updateNotification("تعذر استعادة اتصال الشاشة تلقائيًا")
        }
    }

    private fun handleSignal(data: JSONObject) {
        val pc = peer ?: return
        when (data.optString("kind")) {
            "offer" -> {
                receivedSignalCount++
                diagnostic("إشارات مستلمة", receivedSignalCount.toString())
                diagnostic("SDP بعيد", "وصل Offer")
                remoteVideoWidth = data.optInt("width", remoteVideoWidth)
                remoteVideoHeight = data.optInt("height", remoteVideoHeight)
                sendBroadcast(Intent("com.clicknoor.remote.RTC_VIDEO_DIMENSIONS").setPackage(packageName)
                    .putExtra("width", remoteVideoWidth).putExtra("height", remoteVideoHeight))
                remoteDescriptionReady = false
                val desc = SessionDescription(SessionDescription.Type.OFFER, data.optString("sdp"))
                pc.setRemoteDescription(object : SimpleSdpObserver() {
                    override fun onSetSuccess() {
                        remoteDescriptionReady = true
                        flushRemoteIce(pc)
                        pc.createAnswer(object : SimpleSdpObserver() {
                            override fun onCreateSuccess(answer: SessionDescription) {
                                diagnostic("SDP المحلي", "Answer جاهز")
                                pc.setLocalDescription(object : SimpleSdpObserver() {
                                    override fun onSetSuccess() {
                                        diagnostic("SDP المحلي", "Answer مثبت")
                                        sendSignal(JSONObject().put("kind", "answer").put("sdp", answer.description))
                                    }
                                    override fun onSetFailure(error: String) { updateNotification("تعذر تثبيت رد الشاشة: $error") }
                                }, answer)
                            }
                            override fun onCreateFailure(error: String) { updateNotification("تعذر إنشاء رد الاتصال: $error") }
                        }, MediaConstraints())
                    }
                    override fun onSetFailure(error: String) { updateNotification("تعذر تثبيت عرض الشاشة: $error") }
                }, desc)
            }
            "answer" -> {
                receivedSignalCount++
                diagnostic("إشارات مستلمة", receivedSignalCount.toString())
                diagnostic("SDP بعيد", "وصل Answer")
                remoteDescriptionReady = false
                pc.setRemoteDescription(object : SimpleSdpObserver() {
                    override fun onSetSuccess() {
                        remoteDescriptionReady = true
                        flushRemoteIce(pc)
                    }
                    override fun onSetFailure(error: String) { updateNotification("فشل تثبيت رد WebRTC: $error") }
                }, SessionDescription(SessionDescription.Type.ANSWER, data.optString("sdp")))
            }
            "ice" -> {
                remoteIceCount++
                diagnostic("مرشحو ICE البعيدون", remoteIceCount.toString())
                val mid = data.optString("sdpMid").takeIf { it.isNotBlank() && it != "null" }
                val candidate = IceCandidate(mid, data.optInt("sdpMLineIndex"), data.optString("candidate"))
                if (remoteDescriptionReady) pc.addIceCandidate(candidate) else pendingRemoteIce.add(candidate)
            }
        }
    }

    private fun flushRemoteIce(pc: PeerConnection) {
        while (true) {
            val candidate = pendingRemoteIce.poll() ?: break
            pc.addIceCandidate(candidate)
        }
    }

    private fun observeDataChannel(channel: DataChannel) {
        dataChannel = channel
        channel.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) {}
            override fun onStateChange() {
                val open = channel.state() == DataChannel.State.OPEN
                diagnostic("قناة التحكم", channel.state().name)
                controlChannelOpen = open
                getSharedPreferences("clicknoor_remote_identity", MODE_PRIVATE).edit().putBoolean("remote_control_active", host && open).apply()
                updateNotification(if (open) "قناة التحكم الآمن جاهزة" else "قناة التحكم غير متصلة")
                sendBroadcast(Intent("com.clicknoor.remote.RTC_CHANNEL_STATE").setPackage(packageName).putExtra("open", open))
            }
            override fun onMessage(buffer: DataChannel.Buffer) {
                if (!host || !buffer.binary) return
                val bytes = ByteArray(buffer.data.remaining())
                buffer.data.get(bytes)
                sendBroadcast(Intent(ACTION_REMOTE_GESTURE).setPackage(packageName).putExtra("payload", String(bytes, Charsets.UTF_8)))
            }
        })
    }

    private fun showRemoteVideo(track: VideoTrack) {
        track.setEnabled(true)
        remoteVideoTrack = track
        diagnostic("مسار الفيديو", "تم استلام VideoTrack")
        sendBroadcast(Intent("com.clicknoor.remote.RTC_VIDEO_READY").setPackage(packageName))
        updateNotification("تم استلام بث الشاشة")
    }

    private fun sendData(raw: String): Boolean {
        val channel = dataChannel ?: return false
        if (channel.state() != DataChannel.State.OPEN) return false
        return channel.send(DataChannel.Buffer(ByteBuffer.wrap(raw.toByteArray(Charsets.UTF_8)), true))
    }

    private fun sendSignal(data: JSONObject) {
        sentSignalCount++
        diagnostic("إشارات مرسلة", sentSignalCount.toString())
        diagnostic("آخر إشارة مرسلة", data.optString("kind"))
        val envelope = JSONObject().put("type", "signal").put("sessionId", sessionId).put("data", data)
        startService(Intent(this, RemoteSignalingService::class.java).setAction(RemoteSignalingService.ACTION_SEND)
            .putExtra(RemoteSignalingService.EXTRA_MESSAGE, envelope.toString()))
    }

    private fun notification(text: String): Notification {
        val channelId = "clicknoor_remote_rtc"
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(channelId, "جلسة التحكم عن بُعد", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val stop = PendingIntent.getService(this, 8144, Intent(this, RemoteRtcService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val openTarget = if (host) RemoteControlActivity::class.java else RemoteViewerActivity::class.java
        val openViewer = PendingIntent.getActivity(this, 8146, Intent(this, openTarget), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, channelId).setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("ClickNoor • جلسة WebRTC").setContentText(text).setContentIntent(openViewer).setOngoing(true)
            .addAction(0, "إيقاف الجلسة", stop).build()
    }

    private fun updateNotification(text: String) {
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(8143, notification(text))
    }

    private fun stopSession(notifyRelay: Boolean) {
        if (notifyRelay && sessionId.isNotBlank()) {
            val end = JSONObject().put("type", "end_session").put("sessionId", sessionId)
            startService(Intent(this, RemoteSignalingService::class.java).setAction(RemoteSignalingService.ACTION_SEND)
                .putExtra(RemoteSignalingService.EXTRA_MESSAGE, end.toString()))
        }
        getSharedPreferences("clicknoor_remote_identity", MODE_PRIVATE).edit().putBoolean("remote_control_active", false).apply()
        try { capturer?.stopCapture() } catch (_: Exception) {}
        try { capturer?.dispose() } catch (_: Exception) {}
        try { videoTrack?.dispose() } catch (_: Exception) {}
        try { videoSource?.dispose() } catch (_: Exception) {}
        try { dataChannel?.dispose() } catch (_: Exception) {}
        try { peer?.close(); peer?.dispose() } catch (_: Exception) {}
        try { factory?.dispose() } catch (_: Exception) {}
        try { sharedEgl?.release() } catch (_: Exception) {}
        capturer = null; videoTrack = null; videoSource = null; dataChannel = null; peer = null; factory = null
        remoteVideoTrack = null; sharedEgl = null; remoteVideoWidth = 0; remoteVideoHeight = 0; controlChannelOpen = false
        captureWidth = 0; captureHeight = 0; remoteDescriptionReady = false; pendingRemoteIce.clear()
        diagnostic("الجلسة", "انتهت")
        sendBroadcast(Intent("com.clicknoor.remote.RTC_ENDED").setPackage(packageName))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (peer != null || factory != null) stopSession(false)
        if (receiverRegistered) try { unregisterReceiver(signalingReceiver) } catch (_: Exception) {}
        if (instance === this) instance = null
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}

open class SimpleSdpObserver : SdpObserver {
    override fun onCreateSuccess(description: SessionDescription) {}
    override fun onSetSuccess() {}
    override fun onCreateFailure(error: String) {}
    override fun onSetFailure(error: String) {}
}
