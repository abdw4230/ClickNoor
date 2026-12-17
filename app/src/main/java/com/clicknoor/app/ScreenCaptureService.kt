package com.clicknoor.app

import android.app.Service
import android.content.Intent
import android.os.IBinder

/**
 * Compatibility stub retained for older route data and broadcasts.
 * Screen capture is intentionally disabled: this service never starts,
 * never requests MediaProjection, and never creates or stores images.
 */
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

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        running = false
        stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }
}
