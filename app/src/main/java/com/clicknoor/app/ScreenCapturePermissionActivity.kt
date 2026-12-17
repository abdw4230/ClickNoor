package com.clicknoor.app

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.net.Uri

/**
 * Requests Android's one-session screen-capture consent, then resumes the
 * exact AI action that was waiting for visual capture. Denial never blocks
 * route recording or playback; those continue with their saved coordinates.
 */
class ScreenCapturePermissionActivity : Activity() {
    companion object {
        private const val REQUEST_CAPTURE = 8417
    }

    private var resumed = false
    private var captureStartRequested = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // If the current route already owns a live projection session, reuse it.
        // Android consent is per session, not per automation step.
        if (ScreenCaptureService.running) {
            captureStartRequested = true
            getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).edit()
                .putBoolean("screen_capture_first_prompt_done", true)
                .putBoolean("screen_capture_granted_once", true)
                .putBoolean("visualCaptureDeclined", false)
                .apply()
            requestBatteryExemptionOnce()
            resumePendingAction()
            return
        }
        try {
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_CAPTURE)
        } catch (_: Exception) {
            markVisualCaptureUnavailable()
            resumePendingAction()
        }
    }

    @Deprecated("Deprecated by Android; retained for API 24+ compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_CAPTURE) return

        if (resultCode == RESULT_OK && data != null) {
            getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).edit()
                .putBoolean("screen_capture_first_prompt_done", true)
                .putBoolean("visualCaptureDeclined", false)
                .apply()
            try {
                val serviceIntent = Intent(this, ScreenCaptureService::class.java)
                    .setAction(ScreenCaptureService.ACTION_START)
                    .putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
                    .putExtra(ScreenCaptureService.EXTRA_DATA, data)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(serviceIntent)
                } else {
                    startService(serviceIntent)
                }
                captureStartRequested = true
                waitForCaptureReady(0)
                return
            } catch (_: Exception) {
                // Projection startup can be rejected by Android; keep ClickNoor alive
                // and report that the screen-capture session did not start.
                markVisualCaptureUnavailable()
            }
        } else {
            markVisualCaptureUnavailable()
        }
        resumePendingAction()
    }

    private fun waitForCaptureReady(attempt: Int) {
        if (ScreenCaptureService.running) {
            getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE).edit()
                .putBoolean("screen_capture_first_prompt_done", true)
            .putBoolean("screen_capture_granted_once", true)
                .putBoolean("visualCaptureDeclined", false)
                .apply()
            requestBatteryExemptionOnce()
            resumePendingAction()
            return
        }
        if (attempt >= 20) {
            captureStartRequested = false
            markVisualCaptureUnavailable()
            android.widget.Toast.makeText(
                this,
                "تعذر تشغيل بث الشاشة. لم يتم بدء المسار حتى لا تعمل خطوات المرجع دون رصد.",
                android.widget.Toast.LENGTH_LONG
            ).show()
            resumePendingAction()
            return
        }
        Handler(Looper.getMainLooper()).postDelayed({ waitForCaptureReady(attempt + 1) }, 250L)
    }

    /**
     * Ask once whether Android may exempt ClickNoor from Doze battery limits.
     * This is optional and user-controlled; foreground services and projection
     * still remain subject to Android/OEM process and MediaProjection limits.
     */
    private fun requestBatteryExemptionOnce() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val prefs = getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE)
        if (prefs.getBoolean("battery_exemption_prompt_attempted", false)) return
        val power = getSystemService(POWER_SERVICE) as android.os.PowerManager
        if (power.isIgnoringBatteryOptimizations(packageName)) {
            prefs.edit().putBoolean("battery_exemption_prompt_attempted", true).apply()
            return
        }
        prefs.edit().putBoolean("battery_exemption_prompt_attempted", true).apply()
        try {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                    .setData(Uri.parse("package:$packageName"))
            )
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                // The app continues with normal Android background limits.
            }
        }
    }

    private fun markVisualCaptureUnavailable() {
        getSharedPreferences("clicknoor_ai_learning", MODE_PRIVATE)
            .edit()
            .putBoolean("screen_capture_first_prompt_done", true)
            .putBoolean("visualCaptureDeclined", true)
            .apply()
    }

    private fun resumePendingAction() {
        if (resumed) return
        resumed = true
        val action = intent.getStringExtra("resumeAction").orEmpty()
        if (action.isNotBlank()) {
            if (!captureStartRequested) {
                android.widget.Toast.makeText(
                    this,
                    "لم يتم تشغيل بث الشاشة. لم ننفذ الخطوات المعتمدة على المرجع حتى لا نضغط في مكان قديم. امنح الإذن ثم أعد تشغيل المسار.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
                finishAndRemoveTask()
                return
            }
            val resumedIntent = Intent(action).setPackage(packageName)
            intent.extras?.let { resumedIntent.putExtras(it) }
            resumedIntent.putExtra("visualCapturePermissionGranted", true)
            Handler(Looper.getMainLooper()).postDelayed({ sendBroadcast(resumedIntent) }, 500L)
        }
        finishAndRemoveTask()
    }
}
