package com.clicknoor.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.PointF
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.max

class ScreenCaptureService : Service() {
    companion object {
        const val ACTION_START = "com.clicknoor.CAPTURE_START"
        const val ACTION_STOP = "com.clicknoor.CAPTURE_STOP"
        const val ACTION_IMAGE_MATCH = "com.clicknoor.IMAGE_MATCH"
        const val ACTION_UPDATE_TEMPLATE = "com.clicknoor.UPDATE_TEMPLATE"
        const val ACTION_UPDATE_TEMPLATE_FILE = "com.clicknoor.UPDATE_TEMPLATE_FILE"
        const val ACTION_CAPTURE_EVENT = "com.clicknoor.CAPTURE_EVENT"
        const val ACTION_CAPTURE_ISSUE = "com.clicknoor.CAPTURE_ISSUE"
        const val ACTION_CAPTURE_ROUTE_SCREENSHOT = "com.clicknoor.CAPTURE_ROUTE_SCREENSHOT"
        const val ACTION_ROUTE_SCREENSHOT_SAVED = "com.clicknoor.ROUTE_SCREENSHOT_SAVED"
        const val ACTION_CAPTURE_STOPPED = "com.clicknoor.CAPTURE_STOPPED"
        const val ACTION_EVENT_IMAGE_SAVED = "com.clicknoor.REC_IMAGE_SAVED"
        const val ACTION_ISSUE_IMAGE_SAVED = "com.clicknoor.ISSUE_IMAGE_SAVED"
        const val EXTRA_IMAGE_FILE = "imageFile"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_DATA = "projectionData"
        const val EXTRA_IMAGE_URI = "imageUri"
        @Volatile var running = false
    }

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var template: Bitmap? = null
    @Volatile private var templateFilePath: String = ""
    private var worker: Handler? = null
    private var thread: HandlerThread? = null
    private var lastScan = 0L
    private var lastBroadcast = 0L
    private var stopping = false
    private var captureWakeLock: PowerManager.WakeLock? = null
    private var legacyIssueScreenshotsCleaned = false
    private val pendingEvents = java.util.concurrent.ConcurrentLinkedQueue<Intent>()
    private val pendingIssues = java.util.concurrent.ConcurrentLinkedQueue<String>()
    private val pendingRouteScreenshots = java.util.concurrent.ConcurrentLinkedQueue<String>()
    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            if (!stopping) stopCapture(notifyLoss = true)
        }
    }
    private val channelId = "clicknoor_screen_capture"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!legacyIssueScreenshotsCleaned) {
            // Remove full-screen diagnostic screenshots left by older builds.
            try { java.io.File(filesDir, "issue_screenshots").deleteRecursively() } catch (_: Exception) {}
            try { java.io.File(cacheDir, "issue_screenshots").deleteRecursively() } catch (_: Exception) {}
            try { java.io.File(cacheDir, "route_screenshots").deleteRecursively() } catch (_: Exception) {}
            legacyIssueScreenshotsCleaned = true
        }
        try {
            when (intent?.action) {
                ACTION_STOP -> stopCapture()
                ACTION_UPDATE_TEMPLATE -> loadTemplate(intent.getStringExtra(EXTRA_IMAGE_URI))
                ACTION_UPDATE_TEMPLATE_FILE -> loadTemplateFile(intent.getStringExtra(EXTRA_IMAGE_FILE))
                ACTION_CAPTURE_EVENT -> pendingEvents.offer(Intent(intent))
                ACTION_CAPTURE_ISSUE -> intent.getStringExtra("issueId")?.takeIf { it.isNotBlank() }?.let { pendingIssues.offer(it) }
                ACTION_CAPTURE_ROUTE_SCREENSHOT -> intent.getStringExtra("requestId")?.takeIf { it.isNotBlank() }?.let { pendingRouteScreenshots.offer(it) }
                ACTION_START -> {
                    val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                    val data = if (Build.VERSION.SDK_INT >= 33) {
                        intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(EXTRA_DATA)
                    }
                    val uri = intent.getStringExtra(EXTRA_IMAGE_URI)
                    if (data != null) startCapture(resultCode, data, uri) else stopCapture()
                }
            }
        } catch (_: Exception) {
            // Permission tokens may expire or Android may reject foreground-service
            // startup. A capture failure must never terminate the automation service.
            stopCapture(notifyLoss = true)
            stopSelfResult(startId)
        }
        return START_NOT_STICKY
    }

    private fun startCapture(resultCode: Int, data: Intent, imageUri: String?) {
        // A MediaProjection grant is session-scoped (and single-use on newer Android).
        // Reuse the active projection instead of consuming the grant again between steps.
        if (running && projection != null && virtualDisplay != null) {
            if (!imageUri.isNullOrBlank()) loadTemplate(imageUri)
            return
        }
        stopping = false
        stopCaptureResources()
        createNotificationChannel()
        val notification = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, channelId)
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle("ClickNoor")
                .setContentText("التعرّف البصري على الهدف يعمل")
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle("ClickNoor")
                .setContentText("التعرّف البصري يعمل")
                .build()
        }
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(41, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(41, notification)
        }

        try {
            if (!imageUri.isNullOrBlank()) loadTemplate(imageUri)
            thread = HandlerThread("ClickNoorCapture").also { it.start() }
            worker = Handler(thread!!.looper)
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, data)
            val activeProjection = projection ?: run {
                stopCapture()
                return
            }
            stopping = false
            activeProjection.registerCallback(projectionCallback, worker)

            val wm = getSystemService(WINDOW_SERVICE) as WindowManager
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            val width = metrics.widthPixels
            val height = metrics.heightPixels
            reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
            reader?.setOnImageAvailableListener({ source -> processFrame(source) }, worker)
            virtualDisplay = activeProjection.createVirtualDisplay(
                "ClickNoorVisualSearch",
                width,
                height,
                metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader?.surface,
                null,
                worker
            )
            // Keep the capture worker schedulable while the phone display is off.
            // This improves continuity but does not prevent Android from revoking
            // MediaProjection or killing the process; release immediately on stop.
            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            captureWakeLock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "ClickNoor:ScreenCapture"
            ).apply {
                setReferenceCounted(false)
                acquire()
            }
            running = true
        } catch (_: Exception) {
            stopCapture()
        }
    }

    private fun loadTemplate(uriText: String?) {
        if (uriText.isNullOrBlank()) return
        try {
            val decoded = contentResolver.openInputStream(Uri.parse(uriText))?.use {
                BitmapFactory.decodeStream(it)
            } ?: return
            val scale = minOf(1f, 180f / max(decoded.width, decoded.height))
            val prepared = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * scale).toInt().coerceAtLeast(1),
                    (decoded.height * scale).toInt().coerceAtLeast(1),
                    true
                ).also { decoded.recycle() }
            } else decoded
            val old = template
            template = prepared
            if (old != null && old !== prepared) old.recycle()
            lastScan = 0L
        } catch (_: Exception) {
            template = null
        }
    }

    private fun processFrame(source: ImageReader) {
        val image: Image = try {
            source.acquireLatestImage() ?: return
        } catch (_: Exception) {
            return
        }
        try {
            val now = SystemClock.elapsedRealtime()
            // Capture every queued click even when visual target scanning is throttled.
            if (pendingEvents.isEmpty() && pendingIssues.isEmpty() && pendingRouteScreenshots.isEmpty() && now - lastScan < 650L) return
            val plane = image.planes[0]
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val paddedWidth = image.width + (rowStride - pixelStride * image.width) / pixelStride
            val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
            padded.copyPixelsFromBuffer(plane.buffer)
            val screen = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
            padded.recycle()

            while (true) {
                val request = pendingEvents.poll() ?: break
                saveEventCrop(screen, request)
            }
            while (true) {
                val issueId = pendingIssues.poll() ?: break
                saveIssueScreenshot(screen, issueId)
            }
            while (true) {
                val requestId = pendingRouteScreenshots.poll() ?: break
                saveRouteScreenshot(screen, requestId)
            }
            val shouldScan = now - lastScan >= 650L
            val match = if (shouldScan) {
                lastScan = now
                template?.let { locate(screen, it) }
            } else null
            screen.recycle()

            if (match != null && now - lastBroadcast > 700L) {
                lastBroadcast = now
                sendBroadcast(
                    Intent(ACTION_IMAGE_MATCH)
                        .setPackage(packageName)
                        .putExtra("x", match.x)
                        .putExtra("y", match.y)
                        .putExtra("templateFile", templateFilePath)
                )
            }
        } catch (_: Exception) {
        } finally {
            image.close()
        }
    }


    private fun loadTemplateFile(path: String?) {
        if (path.isNullOrBlank()) return
        try {
            val decoded = BitmapFactory.decodeFile(path) ?: return
            val scale = minOf(1f, 180f / max(decoded.width, decoded.height))
            val prepared = if (scale < 1f) Bitmap.createScaledBitmap(decoded,
                (decoded.width * scale).toInt().coerceAtLeast(1),
                (decoded.height * scale).toInt().coerceAtLeast(1), true).also { decoded.recycle() } else decoded
            val old = template
            template = prepared
            templateFilePath = path
            if (old != null && old !== prepared) old.recycle()
            lastScan = 0L
        } catch (_: Exception) { template = null; templateFilePath = "" }
    }

    private fun saveIssueScreenshot(screen: Bitmap, issueId: String) {
        // Keep a full-screen (not cropped) diagnostic image in the app cache only.
        // The history screen deletes it immediately after decoding it for display.
        var scaled: Bitmap? = null
        try {
            val scale = minOf(1f, 720f / max(screen.width, screen.height))
            scaled = if (scale < 1f) Bitmap.createScaledBitmap(
                screen,
                (screen.width * scale).toInt().coerceAtLeast(1),
                (screen.height * scale).toInt().coerceAtLeast(1),
                true
            ) else screen
            val directory = java.io.File(cacheDir, "issue_screenshots")
            if (!directory.exists()) directory.mkdirs()
            val file = java.io.File(directory, "$issueId.jpg")
            val outputBitmap = scaled ?: throw java.io.IOException("Screenshot bitmap unavailable")
            java.io.FileOutputStream(file).use { output ->
                if (!outputBitmap.compress(Bitmap.CompressFormat.JPEG, 58, output)) {
                    throw java.io.IOException("JPEG compression failed")
                }
                output.flush()
            }
            sendBroadcast(Intent(ACTION_ISSUE_IMAGE_SAVED).setPackage(packageName)
                .putExtra("issueId", issueId).putExtra("path", file.absolutePath)
                .putExtra("status", "captured_temporary"))
        } catch (_: Exception) {
            sendBroadcast(Intent(ACTION_ISSUE_IMAGE_SAVED).setPackage(packageName)
                .putExtra("issueId", issueId).putExtra("path", "")
                .putExtra("status", "capture_failed"))
        } finally {
            if (scaled != null && scaled !== screen) try { scaled.recycle() } catch (_: Exception) {}
        }
    }

    private fun saveRouteScreenshot(screen: Bitmap, requestId: String) {
        try {
            val directory = java.io.File(cacheDir, "route_screenshots")
            if (!directory.exists()) directory.mkdirs()
            val file = java.io.File(directory, requestId + ".jpg")
            val scale = minOf(1f, 900f / max(screen.width, screen.height))
            val outputBitmap = if (scale < 1f) Bitmap.createScaledBitmap(screen,
                (screen.width * scale).toInt().coerceAtLeast(1),
                (screen.height * scale).toInt().coerceAtLeast(1), true) else screen
            try {
                java.io.FileOutputStream(file).use { output ->
                    if (!outputBitmap.compress(Bitmap.CompressFormat.JPEG, 62, output)) throw java.io.IOException("Screenshot compression failed")
                    output.flush()
                }
            } finally { if (outputBitmap !== screen) outputBitmap.recycle() }
            sendBroadcast(Intent(ACTION_ROUTE_SCREENSHOT_SAVED).setPackage(packageName)
                .putExtra("requestId", requestId).putExtra("path", file.absolutePath).putExtra("status", "captured_temporary"))
        } catch (_: Exception) {
            sendBroadcast(Intent(ACTION_ROUTE_SCREENSHOT_SAVED).setPackage(packageName)
                .putExtra("requestId", requestId).putExtra("path", "").putExtra("status", "capture_failed"))
        }
    }
    private fun saveEventCrop(screen: Bitmap, request: Intent) {
        try {
            val cx = request.getIntExtra("x", 0)
            val cy = request.getIntExtra("y", 0)
            val nodeLeft = request.getIntExtra("left", 0)
            val nodeTop = request.getIntExtra("top", 0)
            val nodeRight = request.getIntExtra("right", 0)
            val nodeBottom = request.getIntExtra("bottom", 0)
            val hasBounds = nodeRight > nodeLeft && nodeBottom > nodeTop
            val padX = if (hasBounds) ((nodeRight - nodeLeft) * 0.18f).toInt().coerceAtLeast(12) else (screen.width * 0.11f).toInt().coerceAtLeast(48)
            val padY = if (hasBounds) ((nodeBottom - nodeTop) * 0.18f).toInt().coerceAtLeast(12) else (screen.height * 0.045f).toInt().coerceAtLeast(32)
            val baseLeft = if (hasBounds) nodeLeft else cx - padX
            val baseTop = if (hasBounds) nodeTop else cy - padY
            val baseRight = if (hasBounds) nodeRight else cx + padX
            val baseBottom = if (hasBounds) nodeBottom else cy + padY
            val left = (baseLeft - padX).coerceIn(0, screen.width - 1)
            val top = (baseTop - padY).coerceIn(0, screen.height - 1)
            val right = (baseRight + padX).coerceIn(left + 1, screen.width)
            val bottom = (baseBottom + padY).coerceIn(top + 1, screen.height)
            // Keep only a tiny per-step reference crop. Never persist full-screen
            // frames or a screen-recording video for route recognition.
            val crop = Bitmap.createBitmap(screen, left, top, right - left, bottom - top)
            val scale = minOf(1f, 144f / max(crop.width, crop.height))
            val compact = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    crop,
                    (crop.width * scale).toInt().coerceAtLeast(1),
                    (crop.height * scale).toInt().coerceAtLeast(1),
                    true
                ).also { crop.recycle() }
            } else crop
            val dir = java.io.File(filesDir, "recorded_targets").apply { mkdirs() }
            val eventId = request.getStringExtra("eventId").orEmpty()
            val safeId = eventId.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { System.currentTimeMillis().toString() }
            val file = java.io.File(dir, "target_${safeId}.jpg")
            try {
                file.outputStream().use { compact.compress(Bitmap.CompressFormat.JPEG, 52, it) }
            } finally {
                compact.recycle()
            }
            sendBroadcast(Intent(ACTION_EVENT_IMAGE_SAVED).setPackage(packageName)
                .putExtra("eventId", eventId)
                .putExtra("path", file.absolutePath)
                .putExtra("label", request.getStringExtra("label").orEmpty())
                .putExtra("className", request.getStringExtra("className").orEmpty())
                .putExtra("x", cx).putExtra("y", cy))
        } catch (_: Exception) { }
    }

    private fun locate(screen: Bitmap, target: Bitmap): PointF? {
        // ORB feature matching handles moved/resized targets. The previous
        // pixel matcher is retained only as a fallback for low-texture icons.
        return VisualMatcher.locate(screen, target) ?: locatePixelFallback(screen, target)
    }

    private fun locatePixelFallback(screen: Bitmap, target: Bitmap): PointF? {
        if (target.width < 12 || target.height < 12 ||
            target.width > screen.width || target.height > screen.height
        ) return null
        val grid = 10
        val scales = floatArrayOf(0.8f, 0.9f, 1f, 1.1f, 1.2f)
        var best = 0f
        var bestX = -1
        var bestY = -1
        for (scale in scales) {
            val w = (target.width * scale).toInt().coerceAtLeast(12)
            val h = (target.height * scale).toInt().coerceAtLeast(12)
            if (w > screen.width || h > screen.height) continue
            val stepX = max(5, w / 8)
            val stepY = max(5, h / 8)
            var y = 0
            while (y <= screen.height - h) {
                var x = 0
                while (x <= screen.width - w) {
                    var diff = 0L
                    var samples = 0
                    var stopEarly = false
                    for (gy in 0 until grid) {
                        val ty = ((gy + 0.5f) * target.height / grid).toInt().coerceIn(0, target.height - 1)
                        val sy = y + ((gy + 0.5f) * h / grid).toInt().coerceIn(0, h - 1)
                        for (gx in 0 until grid) {
                            val tx = ((gx + 0.5f) * target.width / grid).toInt().coerceIn(0, target.width - 1)
                            val sx = x + ((gx + 0.5f) * w / grid).toInt().coerceIn(0, w - 1)
                            val a = target.getPixel(tx, ty)
                            val b = screen.getPixel(sx, sy)
                            diff += kotlin.math.abs(android.graphics.Color.red(a) - android.graphics.Color.red(b)) +
                                kotlin.math.abs(android.graphics.Color.green(a) - android.graphics.Color.green(b)) +
                                kotlin.math.abs(android.graphics.Color.blue(a) - android.graphics.Color.blue(b))
                            samples++
                            if (diff.toDouble() > samples * 765.0 * 0.20) {
                                stopEarly = true
                                break
                            }
                        }
                        if (stopEarly) break
                    }
                    if (!stopEarly && samples > 0) {
                        val score = 1f - diff.toFloat() / (samples * 765f)
                        if (score > best) {
                            best = score
                            bestX = x + w / 2
                            bestY = y + h / 2
                        }
                    }
                    x += stepX
                }
                y += stepY
            }
        }
        return if (best >= 0.88f && bestX >= 0 && bestY >= 0)
            PointF(bestX.toFloat(), bestY.toFloat()) else null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                channelId,
                "ClickNoor screen recognition",
                NotificationManager.IMPORTANCE_LOW
            )
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(channel)
        }
    }

    private fun stopCaptureResources() {
        running = false
        try { virtualDisplay?.release() } catch (_: Exception) {}
        virtualDisplay = null
        try { reader?.close() } catch (_: Exception) {}
        reader = null
        try { captureWakeLock?.takeIf { it.isHeld }?.release() } catch (_: Exception) {}
        captureWakeLock = null
        val oldProjection = projection
        projection = null
        try { oldProjection?.unregisterCallback(projectionCallback) } catch (_: Exception) {}
        try { oldProjection?.stop() } catch (_: Exception) {}
        try { template?.recycle() } catch (_: Exception) {}
        template = null
        templateFilePath = ""
        try { thread?.quitSafely() } catch (_: Exception) {}
        thread = null
        worker = null
    }

    private fun stopCapture(notifyLoss: Boolean = false) {
        if (stopping) return
        stopping = true
        stopCaptureResources()
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        if (notifyLoss) sendBroadcast(Intent(ACTION_CAPTURE_STOPPED).setPackage(packageName))
        stopSelf()
    }

    override fun onDestroy() {
        stopCaptureResources()
        super.onDestroy()
    }
}