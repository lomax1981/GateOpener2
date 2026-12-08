package com.example.gateopener

import android.Manifest
import android.annotation.SuppressLint
import android.app.*
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.*
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.*

class LocationService : Service() {
    private lateinit var fusedClient: FusedLocationProviderClient
    private lateinit var fusedCallback: LocationCallback
    private var currentMode = -1 // 0 = далеко (эконом), 1 = средне, 2 = рядом (высокая точность)

    private val enteredZoneTime = mutableMapOf<String, Long>()
    private val triggeredInVisit = mutableMapOf<String, Boolean>()
    private val lastCallTime = mutableMapOf<String, Long>()

    override fun onCreate() {
        super.onCreate()
        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel("gate_ch", "Фоновый GPS шлагбаумов", NotificationManager.IMPORTANCE_LOW)
            )
        }
        fusedCallback = object : LocationCallback() {
            override fun onLocationResult(r: LocationResult) { r.lastLocation?.let { checkGates(it) } }
        }
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        val n = buildNotification("Энергосберегающий режим активен")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(101, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(101, n)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            applyPowerMode(0)
        } else stopSelf()
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun applyPowerMode(newMode: Int) {
        if (currentMode == newMode) return
        currentMode = newMode
        fusedClient.removeLocationUpdates(fusedCallback)

        val req = when (newMode) {
            2 -> LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2000L)
                .setMinUpdateIntervalMillis(1500L)
                .setWaitForAccurateLocation(false)
                .build()
            1 -> LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 10000L)
                .setMinUpdateDistanceMeters(15f)
                .build()
            else -> LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 45000L)
                .setMinUpdateDistanceMeters(100f)
                .build()
        }
        fusedClient.requestLocationUpdates(req, fusedCallback, Looper.getMainLooper())
    }

    private fun buildNotification(text: String): Notification {
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, "gate_ch")
            .setContentTitle("Шлагбаум: Авто-GPS")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(pi).setOngoing(true).build()
    }

    private fun checkGates(loc: Location) {
        val now = System.currentTimeMillis()
        val nm = getSystemService(NotificationManager::class.java)
        var minDistance = Float.MAX_VALUE

        for (g in GateStorage.getGates(this)) {
            if (!g.autoOpenEnabled) continue
            val dist = loc.distanceTo(Location("").apply { latitude = g.lat; longitude = g.lon })
            if (dist < minDistance) minDistance = dist

            if (dist <= g.radiusMeters) {
                val enterTime = enteredZoneTime.getOrPut(g.id) { now }
                val alreadyCalled = triggeredInVisit[g.id] ?: false
                val delayMs = g.delaySeconds * 1000L
                val elapsed = now - enterTime

                if (!alreadyCalled) {
                    if (elapsed >= delayMs && (now - (lastCallTime[g.id] ?: 0L) > 40000L)) {
                        triggeredInVisit[g.id] = true
                        lastCallTime[g.id] = now
                        nm.notify(101, buildNotification("Открываю: ${g.name}"))
                        CallHelper.makeCall(this, g.phone)
                    } else if (elapsed < delayMs) {
                        val left = ((delayMs - elapsed) / 1000L) + 1
                        nm.notify(101, buildNotification("${g.name}: звонок через ${left}с..."))
                    }
                }
            } else if (dist > g.radiusMeters + 15f) {
                if (enteredZoneTime.containsKey(g.id)) {
                    enteredZoneTime.remove(g.id)
                    triggeredInVisit[g.id] = false
                }
            }
        }

        // Автоматическое переключение режима энергопотребления в зависимости от дистанции
        val targetMode = when {
            minDistance <= 300f -> 2
            minDistance <= 1500f -> 1
            else -> 0
        }
        applyPowerMode(targetMode)
    }

    override fun onDestroy() {
        fusedClient.removeLocationUpdates(fusedCallback)
        super.onDestroy()
    }

    override fun onBind(i: Intent?): IBinder? = null
}
