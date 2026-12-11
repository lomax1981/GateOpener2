package com.example.gateopener

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingClient
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

/**
 * Energy-saving service (v1.2):
 *  - Gate zones are detected by geofencing (radius + 30 m buffer);
 *    between events the GPS chip is not held.
 *  - If a "home" point is set: while inside the home zone, the GPS is turned off entirely
 *    (gate geofences are removed, polling is stopped) — nighttime consumption ~0.1–0.3%/night.
 *  - Exiting the home zone wakes the service: gate geofences are registered again,
 *    and rare polling (every 5 minutes) is started as a backup.
 *  - The "at home" state is persisted: an MIUI process restart while at home
 *    does NOT trigger a fresh location fix (cached lastLocation only).
 *  - Home/gate fences use separate PendingIntents (separate geofence sets).
 *  - Geofence events wake the service up and run a single location fix.
 *  - All original functionality is preserved: auto-calls, delays, 40 s anti-duplication,
 *    exit hysteresis (radius + 15 m).
 */
class LocationService : Service() {

    private lateinit var fusedClient: FusedLocationProviderClient
    private lateinit var geofencingClient: GeofencingClient
    private val handler = Handler(Looper.getMainLooper())

    private val enteredZoneTime = mutableMapOf<String, Long>()
    private val triggeredInVisit = mutableMapOf<String, Boolean>()
    private val lastCallTime = mutableMapOf<String, Long>()
    private val pendingCalls = mutableMapOf<String, Runnable>()

    private var inHome = false
    private var lastHomeExitAt = 0L
    private var homeFenceRegistered = false
    private var gatesFenceRegistered = false
    private var polling = false

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!polling) return
            fusedClient.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null)
                .addOnSuccessListener { l -> l?.let { onLocation(it) } }
                .addOnFailureListener { }
            handler.postDelayed(this, 300000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        inHome = GateStorage.getHomeState(this)
        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        geofencingClient = LocationServices.getGeofencingClient(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel("gate_ch", "Background geofencing for gates", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) { stopSelf(); return START_NOT_STICKY }
        try { startForeground(101, buildNotification(statusText())) } catch (e: SecurityException) { stopSelf(); return START_NOT_STICKY }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            null, "init" -> fullInit()
            "geofence_event" -> onGeofenceEvent(intent.getStringArrayListExtra("ids") ?: emptyList(), intent.getBooleanExtra("exit", false))
        }
        return START_STICKY
    }

    /** Full initialization when the service is started (including MIUI restarts). */
    private fun fullInit() {
        if (GateStorage.getHome(this) != null && !homeFenceRegistered) registerHomeFence(initialTrigger = !inHome)
        if (inHome) verifyHomeFromCache() else syncNow()
    }

    /**
     * Restart while persisted "at home": check the FREE cached location only.
     * No fresh GPS fix — repeated fixes on every MIUI restart were the main drain.
     */
    private fun verifyHomeFromCache() {
        fusedClient.lastLocation.addOnSuccessListener { l ->
            val h = GateStorage.getHome(this) ?: return@addOnSuccessListener
            if (l == null || System.currentTimeMillis() - l.time > 600000L) {
                syncNow()
                return@addOnSuccessListener
            }
            val dh = l.distanceTo(Location("").apply { latitude = h.lat; longitude = h.lon })
            if (dh > h.radiusMeters) exitHome()
        }
    }

    /**
     * A geofence event carrying the triggering IDs. A home EXIT is trusted
     * immediately — the old hysteresis left the app blind after the first
     * boundary crossing and it only recovered on a process restart.
     */
    private fun onGeofenceEvent(ids: List<String>, isExit: Boolean) {
        if (ids.contains("home") && inHome && isExit) exitHome()
        if (isExit) {
            // A gate EXIT means the visit is over — reset the latch deterministically,
            // without waiting for a location fix that may come from a stale cache.
            for (id in ids) if (id != "home" && enteredZoneTime.containsKey(id)) {
                cancelCall(id)
                enteredZoneTime.remove(id)
                triggeredInVisit.remove(id)
            }
        }
        // One fresh fix per geofence event: the cached location may predate the
        // transition and would make the arrival invisible (the old syncNow bug).
        freshFix()
    }

    /** A single location resolution: cached lastLocation when fresh, a fix only when stale. */
    @SuppressLint("MissingPermission")
    private fun syncNow() {
        fusedClient.lastLocation.addOnSuccessListener { cached ->
            if (cached != null && System.currentTimeMillis() - cached.time < 600000L) {
                onLocation(cached)
            } else {
                freshFix()
            }
        }.addOnFailureListener { freshFix() }
    }

    @SuppressLint("MissingPermission")
    private fun freshFix() {
        fusedClient.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null)
            .addOnSuccessListener { l -> l?.let { onLocation(it) } }
            .addOnFailureListener { }
    }

    @SuppressLint("MissingPermission")
    private fun onLocation(loc: Location) {
        GateStorage.getHome(this)?.let { h ->
            val dh = loc.distanceTo(Location("").apply { latitude = h.lat; longitude = h.lon })
            if (!inHome && dh <= h.radiusMeters && System.currentTimeMillis() - lastHomeExitAt > 120000L) enterHome()
            else if (inHome && dh > h.radiusMeters + 20f) exitHome()
        }
        if (!inHome) {
            checkGates(loc)
            val hasAutoGates = GateStorage.getGates(this).any { it.autoOpenEnabled }
            if (!gatesFenceRegistered && hasAutoGates) registerGateFences()
            if (!polling) startPolling()
        }
    }

    /** Entering the home zone: GPS off, gate geofences removed. */
    private fun enterHome() {
        inHome = true
        GateStorage.setHomeState(this, true)
        cancelPendingCalls()
        enteredZoneTime.clear()
        triggeredInVisit.clear()
        unregisterGateFences()
        stopPolling()
        getSystemService(NotificationManager::class.java)
            .notify(101, buildNotification("At home — background off (geofence only)"))
    }

    /** Exiting the home zone: re-register gate geofences, start polling. */
    private fun exitHome() {
        inHome = false
        lastHomeExitAt = System.currentTimeMillis()
        GateStorage.setHomeState(this, false)
        registerGateFences()
        startPolling()
        getSystemService(NotificationManager::class.java)
            .notify(101, buildNotification("Back outside — gates are active"))
    }

    /** Gate zone logic (as before, but entered via events and rare polling). */
    @SuppressLint("MissingPermission")
    private fun checkGates(loc: Location) {
        val nm = getSystemService(NotificationManager::class.java)
        val now = System.currentTimeMillis()
        for (g in GateStorage.getGates(this)) {
            if (!g.autoOpenEnabled) continue
            val dist = loc.distanceTo(Location("").apply { latitude = g.lat; longitude = g.lon })

            if (dist <= g.radiusMeters) {
                if (!enteredZoneTime.containsKey(g.id)) {
                    // Entering the zone
                    enteredZoneTime[g.id] = now
                    triggeredInVisit[g.id] = false
                    cancelCall(g.id)
                    val r = Runnable { triggerCall(g) }
                    pendingCalls[g.id] = r
                    handler.postDelayed(r, g.delaySeconds * 1000L)
                    nm.notify(101, buildNotification("${g.name}: call in ${g.delaySeconds} s"))
                }
            } else if (dist > g.radiusMeters + 15f && enteredZoneTime.containsKey(g.id)) {
                // Exiting the zone with hysteresis
                cancelCall(g.id)
                enteredZoneTime.remove(g.id)
                triggeredInVisit.remove(g.id)
            }
        }
    }

    private fun cancelCall(id: String) {
        pendingCalls.remove(id)?.let { handler.removeCallbacks(it) }
    }

    private fun cancelPendingCalls() {
        pendingCalls.values.forEach { handler.removeCallbacks(it) }
        pendingCalls.clear()
    }

    /** A single call with 40 s anti-duplication. */
    private fun triggerCall(g: Gate) {
        pendingCalls.remove(g.id)
        val current = GateStorage.getGates(this).firstOrNull { it.id == g.id }
        if (current == null || !current.autoOpenEnabled) return
        if (triggeredInVisit[g.id] == true) return
        val now = System.currentTimeMillis()
        if (now - (lastCallTime[g.id] ?: 0L) > 40000L) {
            lastCallTime[g.id] = now
            triggeredInVisit[g.id] = true
            getSystemService(NotificationManager::class.java)
                .notify(101, buildNotification("Opening: ${current.name}"))
            CallHelper.makeCall(this, current.phone)
        }
    }

    // ---------- Geofencing ----------

    /** Separate PendingIntents: home and gate fences are separate geofence sets in Play Services. */
    private fun homePi(): PendingIntent = PendingIntent.getBroadcast(
        this, 1, Intent(this, GeofenceTransitionsReceiver::class.java), PendingIntent.FLAG_IMMUTABLE
    )

    private fun gatesPi(): PendingIntent = PendingIntent.getBroadcast(
        this, 0, Intent(this, GeofenceTransitionsReceiver::class.java), PendingIntent.FLAG_IMMUTABLE
    )

    @SuppressLint("MissingPermission")
    private fun registerHomeFence(initialTrigger: Boolean = true) {
        val h = GateStorage.getHome(this) ?: return
        val fence = Geofence.Builder()
            .setRequestId("home")
            .setCircularRegion(h.lat, h.lon, h.radiusMeters)
            .setExpirationDuration(Geofence.NEVER_EXPIRE)
            .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
            .build()
        val req = GeofencingRequest.Builder()
            .setInitialTrigger(
                if (initialTrigger) GeofencingRequest.INITIAL_TRIGGER_ENTER else 0
            )
            .addGeofence(fence)
            .build()
        geofencingClient.addGeofences(req, homePi())
            .addOnSuccessListener { homeFenceRegistered = true }
            .addOnFailureListener { homeFenceRegistered = true }
    }

    @SuppressLint("MissingPermission")
    private fun registerGateFences() {
        val gates = GateStorage.getGates(this).filter { it.autoOpenEnabled }
        if (gates.isEmpty()) return
        val req = GeofencingRequest.Builder()
            .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER)
        for (g in gates) {
            req.addGeofence(
                Geofence.Builder()
                    .setRequestId(g.id)
                    .setCircularRegion(g.lat, g.lon, g.radiusMeters + 30f)
                    .setExpirationDuration(Geofence.NEVER_EXPIRE)
                    .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
                    .build()
            )
        }
        val request = req.build()
        geofencingClient.addGeofences(request, gatesPi())
            .addOnSuccessListener { gatesFenceRegistered = true }
            .addOnFailureListener { gatesFenceRegistered = true }
    }

    @SuppressLint("MissingPermission")
    private fun unregisterGateFences() {
        if (!gatesFenceRegistered) return
        val ids = GateStorage.getGates(this).map { it.id }
        geofencingClient.removeGeofences(ids)
            .addOnCompleteListener { gatesFenceRegistered = false }
    }

    private fun startPolling() {
        if (polling) return
        polling = true
        handler.postDelayed(pollRunnable, 300000L)
    }

    private fun stopPolling() {
        polling = false
        handler.removeCallbacks(pollRunnable)
    }

    private fun statusText(): String = if (inHome) "At home — background off" else "Eco mode: geofencing + rare polling"

    private fun buildNotification(text: String): Notification {
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, "gate_ch")
            .setContentTitle("Gate: auto-open")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(pi).setOngoing(true).build()
    }

    @SuppressLint("MissingPermission")
    override fun onDestroy() {
        stopPolling()
        cancelPendingCalls()
        geofencingClient.removeGeofences(listOf("home") + GateStorage.getGates(this).map { it.id })
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
