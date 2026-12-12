package com.clicknoor.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

class RemoteBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = context.getSharedPreferences("clicknoor_remote_identity", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("remote_listening_enabled", false)) return
        val server = prefs.getString("server_url", null)?.takeIf { it.isNotBlank() } ?: return
        val service = Intent(context, RemoteSignalingService::class.java)
            .setAction(RemoteSignalingService.ACTION_START)
            .putExtra(RemoteSignalingService.EXTRA_SERVER, server)
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(service)
        else context.startService(service)
    }
}
