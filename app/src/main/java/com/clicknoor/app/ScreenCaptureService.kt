package com.clicknoor.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Opt-in OCR for text drawn into images, banners and decorative UI.
 * Frames are processed in memory only and are never written to shared storage.
 */
class ScreenCaptureService : Service() {
    companion object {
        const val ACTION_START = "com.clicknoor.OCR_START"
        const val ACTION_STOP = "com.clicknoor.OCR_STOP"
        const val ACTION_CAPTURE_STOPPED = "com.clicknoor.OCR_STOPPED"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_DATA = "projectionData"
        private const val CHANNEL_ID = "clicknoor_ocr"
        private const val NOTIFICATION_ID = 9102
        @Volatile var running = false
    }

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var tess: TessBaseAPI? = null
    private var worker: HandlerThread? = null
    private var workerHandler: Handler? = null
    private val processing = AtomicBoolean(false)
    private var lastOcrAt = 0L
    private var screenWidth = 0
    private var screenHeight = 0
    private var density = 1

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stopCapture()
            stopSelf()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCapture()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (intent?.action != ACTION_START) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val data = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_DATA)
        }
        if (data == null || resultCode != android.app.Activity.RESULT_OK) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        try {
            createNotificationChannel()
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            startCapture(resultCode, data)
        } catch (e: Exception) {
            getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).edit()
                .putBoolean("ocr_enabled", false)
                .putString("ocr_status", "تعذر بدء OCR: " + (e.message ?: ""))
                .apply()
            stopCapture()
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "قراءة الكلمات داخل الشاشة", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setContentTitle("ClickNoor — قراءة النصوص داخل الصور")
            .setContentText("تحليل الشاشة مؤقتًا للعثور على الكلمات. لا يتم حفظ الصور.")
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()

    private fun startCapture(resultCode: Int, data: Intent) {
        if (running) stopCapture()
        val manager = getSystemService(MediaProjectionManager::class.java)
        val mp = manager.getMediaProjection(resultCode, data)
        projection = mp
        mp.registerCallback(projectionCallback, Handler(mainLooper))
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        screenWidth = metrics.widthPixels.coerceAtLeast(1)
        screenHeight = metrics.heightPixels.coerceAtLeast(1)
        density = metrics.densityDpi
        worker = HandlerThread("ClickNoor-OCR").also { it.start() }
        workerHandler = Handler(worker!!.looper)
        imageReader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2)
        imageReader!!.setOnImageAvailableListener({ reader ->
            val now = SystemClock.elapsedRealtime()
            if (now - lastOcrAt < 1000L || !processing.compareAndSet(false, true)) {
                try { reader.acquireLatestImage()?.close() } catch (_: Exception) {}
                return@setOnImageAvailableListener
            }
            val image = try { reader.acquireLatestImage() } catch (_: Exception) { null }
            if (image == null) {
                processing.set(false)
                return@setOnImageAvailableListener
            }
            lastOcrAt = now
            workerHandler?.post {
                try {
                    val bitmap = imageToBitmap(image)
                    image.close()
                    if (bitmap != null) {
                        try {
                            val engine = tess
                            if (engine != null) {
                                engine.setImage(bitmap)
                                val text = engine.getUTF8Text().orEmpty().take(12000)
                                getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).edit()
                                    .putString("ocr_last_text", text)
                                    .putLong("ocr_last_at", SystemClock.elapsedRealtime())
                                    .putBoolean("ocr_enabled", true)
                                    .putString("ocr_status", if (text.isBlank()) "يتم فحص الشاشة؛ لم يظهر نص مقروء بعد" else "قارئ النصوص يعمل")
                                    .apply()
                            }
                        } finally { bitmap.recycle() }
                    }
                } catch (e: Exception) {
                    getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).edit()
                        .putString("ocr_status", "تعذر تحليل هذه اللقطة: " + (e.message ?: ""))
                        .apply()
                } finally {
                    processing.set(false)
                }
            } ?: run {
                image.close()
                processing.set(false)
            }
        }, workerHandler)
        virtualDisplay = mp.createVirtualDisplay(
            "ClickNoor-OCR", screenWidth, screenHeight, density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader!!.surface, null, workerHandler
        )
        running = true
        getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).edit()
            .putBoolean("ocr_enabled", true)
            .putString("ocr_status", "جارٍ تجهيز محرك قراءة العربية والإنجليزية")
            .apply()
        workerHandler?.post { initializeOcr() }
    }

    private fun imageToBitmap(image: Image): Bitmap? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer
        buffer.rewind()
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * image.width
        val paddedWidth = image.width + rowPadding / pixelStride
        val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(buffer)
        val cropped = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        padded.recycle()
        val maxWidth = 1500
        if (cropped.width <= maxWidth) return cropped
        val scaledHeight = (cropped.height * (maxWidth.toFloat() / cropped.width)).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(cropped, maxWidth, scaledHeight, true)
        cropped.recycle()
        return scaled
    }

    private fun initializeOcr() {
        try {
            val base = File(filesDir, "tesseract")
            val dataDir = File(base, "tessdata")
            if (!dataDir.exists()) dataDir.mkdirs()
            val languages = listOf("ara", "eng")
            for (language in languages) {
                val trained = File(dataDir, "$language.traineddata")
                if (!trained.exists() || trained.length() < 100_000L) {
                    downloadModel(language, trained)
                }
            }
            val api = TessBaseAPI()
            if (!api.init(base.absolutePath, "ara+eng")) {
                api.recycle()
                throw IllegalStateException("تعذر تهيئة محرك العربية والإنجليزية")
            }
            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
            api.setVariable("preserve_interword_spaces", "1")
            tess?.recycle()
            tess = api
            getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).edit()
                .putString("ocr_status", "قارئ العربية والإنجليزية جاهز")
                .apply()
        } catch (e: Exception) {
            getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).edit()
                .putBoolean("ocr_enabled", false)
                .putString("ocr_status", "فشل تجهيز OCR: " + (e.message ?: ""))
                .apply()
        }
    }

    private fun downloadModel(language: String, destination: File) {
        val url = URL("https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/main/$language.traineddata")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 45000
            instanceFollowRedirects = true
            useCaches = false
        }
        val temporary = File(destination.parentFile, destination.name + ".download")
        try {
            connection.connect()
            if (connection.responseCode !in 200..299) throw IllegalStateException("تنزيل بيانات $language فشل: HTTP " + connection.responseCode)
            connection.inputStream.use { input ->
                FileOutputStream(temporary).use { output -> input.copyTo(output) }
            }
            if (temporary.length() < 100_000L) throw IllegalStateException("ملف لغة $language غير مكتمل")
            if (destination.exists()) destination.delete()
            if (!temporary.renameTo(destination)) throw IllegalStateException("تعذر حفظ بيانات لغة $language")
        } finally {
            connection.disconnect()
            if (temporary.exists()) temporary.delete()
        }
    }

    private fun stopCapture() {
        running = false
        try { virtualDisplay?.release() } catch (_: Exception) {}
        virtualDisplay = null
        try { imageReader?.setOnImageAvailableListener(null, null) } catch (_: Exception) {}
        try { imageReader?.close() } catch (_: Exception) {}
        imageReader = null
        try { projection?.unregisterCallback(projectionCallback) } catch (_: Exception) {}
        try { projection?.stop() } catch (_: Exception) {}
        projection = null
        try { tess?.recycle() } catch (_: Exception) {}
        tess = null
        try { worker?.quitSafely() } catch (_: Exception) {}
        worker = null
        workerHandler = null
        getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).edit()
            .putBoolean("ocr_enabled", false)
            .putString("ocr_status", "قارئ OCR متوقف")
            .apply()
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true)
        sendBroadcast(Intent(ACTION_CAPTURE_STOPPED).setPackage(packageName))
    }

    override fun onDestroy() {
        stopCapture()
        super.onDestroy()
    }
}
