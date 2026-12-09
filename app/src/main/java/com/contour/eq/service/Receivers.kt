package com.contour.eq.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * Catches "a player opened/closed an audio session" from apps that send it directly
 * to us, and forwards it to the running service. (The service also listens itself.)
 */
class SessionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val forward = Intent(context, EqService::class.java)
            .setAction(EqService.ACTION_SESSION)
            .putExtra(EqService.EXTRA_FORWARDED, Intent(intent))
        try {
            if (EqService.running) context.startService(forward)
            else ContextCompat.startForegroundService(context, forward)
        } catch (e: Exception) {
            Log.w("ContourSession", "Could not forward session to service", e)
        }
    }
}

/** Restarts the equalizer after a reboot or app update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            EqService.start(context)
        }
    }
}
