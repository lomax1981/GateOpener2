package com.example.gateopener

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent

/**
 * Receives geofence events (home zone and gate zones) and wakes up LocationService
 * on the event — without holding the GPS chip.
 */
class GeofenceTransitionsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError()) return

        val ids = ArrayList(event.triggeringGeofences?.map { it.requestId } ?: emptyList())
        val i = Intent(context, LocationService::class.java)
            .setAction("geofence_event")
            .putExtra("ids", ids)
            .putExtra("exit", event.geofenceTransition == Geofence.GEOFENCE_TRANSITION_EXIT)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(i)
            } else {
                context.startService(i)
            }
        } catch (e: Exception) {
            // The service has already been started or startup is restricted —
            // START_STICKY will restart it, the periodic polling covers the gap
        }
    }
}
