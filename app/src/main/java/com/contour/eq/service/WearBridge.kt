package com.contour.eq.service

import android.content.Context
import android.util.Log
import com.contour.eq.data.Repository
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService

/**
 * Phone side of the Wear OS tile. Publishes the current status as a Data Layer item
 * and takes on/off / next / previous commands from the watch. Does nothing (quietly)
 * on phones without Google Play services or a paired watch.
 */
object WearBridge {
    private var last: String? = null

    fun push(context: Context, on: Boolean, profile: String, device: String) {
        val sig = "$on|$profile|$device"
        if (sig == last) return
        last = sig
        try {
            val req = PutDataMapRequest.create(PATH_STATUS).apply {
                dataMap.putBoolean("on", on)
                dataMap.putString("profile", profile)
                dataMap.putString("device", device)
                dataMap.putLong("t", System.currentTimeMillis())
            }.asPutDataRequest().setUrgent()
            Wearable.getDataClient(context).putDataItem(req)
                .addOnFailureListener { Log.d("ContourWear", "No watch link: ${it.message}") }
        } catch (e: Throwable) {
            Log.d("ContourWear", "Wear unavailable", e)
        }
    }

    const val PATH_STATUS = "/contour/status"
    const val PATH_TOGGLE = "/contour/toggle"
    const val PATH_NEXT = "/contour/next"
    const val PATH_PREV = "/contour/prev"
}

/** Receives taps from the watch tile. */
class PhoneWearListener : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        val repo = Repository.get(this)
        when (event.path) {
            WearBridge.PATH_TOGGLE -> repo.setEnabled(!repo.state.value.enabled)
            WearBridge.PATH_NEXT -> repo.cycleProfile(1)
            WearBridge.PATH_PREV -> repo.cycleProfile(-1)
            else -> return
        }
        if (!EqService.running) EqService.start(this)
    }
}
