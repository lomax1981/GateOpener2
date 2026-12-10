package com.example.gateopener



import android.Manifest

import android.annotation.SuppressLint

import android.content.Intent

import android.location.Location

import android.net.Uri

import android.os.*

import android.provider.Settings

import android.widget.Toast

import androidx.activity.ComponentActivity

import androidx.activity.compose.rememberLauncherForActivityResult

import androidx.activity.compose.setContent

import androidx.activity.result.contract.ActivityResultContracts

import androidx.compose.foundation.isSystemInDarkTheme

import androidx.compose.foundation.layout.*

import androidx.compose.foundation.lazy.LazyColumn

import androidx.compose.foundation.lazy.items

import androidx.compose.foundation.shape.RoundedCornerShape

import androidx.compose.material.icons.Icons

import androidx.compose.material.icons.rounded.*

import androidx.compose.material3.*

import androidx.compose.runtime.*

import androidx.compose.ui.Alignment

import androidx.compose.ui.Modifier

import androidx.compose.ui.platform.LocalContext

import androidx.compose.ui.platform.LocalLifecycleOwner

import androidx.compose.ui.text.font.FontWeight

import androidx.compose.ui.unit.dp

import androidx.core.content.ContextCompat

import androidx.lifecycle.Lifecycle

import androidx.lifecycle.LifecycleEventObserver

import com.google.android.gms.location.*

import java.util.Locale



class MainActivity : ComponentActivity() {

    override fun onCreate(b: Bundle?) {

        super.onCreate(b)

        setContent {

            val ctx = LocalContext.current; val dark = isSystemInDarkTheme()

            val scheme = if (Build.VERSION.SDK_INT >= 31) { if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx) } else if (dark) darkColorScheme() else lightColorScheme()

            MaterialTheme(colorScheme = scheme) { Surface(Modifier.fillMaxSize()) { GateApp() } }

        }

    }

}



@SuppressLint("BatteryLife")

@OptIn(ExperimentalMaterial3Api::class)

@Composable

fun GateApp() {

    val ctx = LocalContext.current

    var gates by remember { mutableStateOf(GateStorage.getGates(ctx)) }

    var auto by remember { mutableStateOf(GateStorage.isServiceActive(ctx)) }

    var home by remember { mutableStateOf(GateStorage.getHome(ctx)) }

    var showAdd by remember { mutableStateOf(false) }

    var editGate by remember { mutableStateOf<Gate?>(null) }

    var editHome by remember { mutableStateOf(false) }

    var curLoc by remember { mutableStateOf<Location?>(null) }



    // Restart the service when settings change (geofences are built at service start)

    fun restartService() {

        if (!auto) return
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) != 0) { Toast.makeText(ctx, "Нет разрешения на геолокацию — сервис не запущен", Toast.LENGTH_SHORT).show(); return }

        val i = Intent(ctx, LocationService::class.java)

        ctx.stopService(i)

        try { if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i) } catch (e: SecurityException) { }

    }



    fun checkOk(): Boolean {

        val c1 = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CALL_PHONE) == 0

        val c2 = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == 0

        val c3 = Build.VERSION.SDK_INT < 29 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == 0

        val c5 = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

        return c1 && c2 && c3 && c5

    }

    var allOk by remember { mutableStateOf(checkOk()) }

    val bgL = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allOk = checkOk() }

    val baseL = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {

        if (Build.VERSION.SDK_INT >= 29 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION) != 0) bgL.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)

        allOk = checkOk()

    }

    fun askAll() {

        val b = mutableListOf(Manifest.permission.CALL_PHONE, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

        if (Build.VERSION.SDK_INT >= 33) b.add(Manifest.permission.POST_NOTIFICATIONS)

        if (b.any { ContextCompat.checkSelfPermission(ctx, it) != 0 }) { baseL.launch(b.toTypedArray()); return }

        if (Build.VERSION.SDK_INT >= 29 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION) != 0) { bgL.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION); return }

        if (!ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)) { ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))); return }

        allOk = true

    }



    val owner = LocalLifecycleOwner.current

    DisposableEffect(owner) {

        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) allOk = checkOk() }

        owner.lifecycle.addObserver(obs); onDispose { owner.lifecycle.removeObserver(obs) }

    }

    // GPS is requested ONLY while the app is on screen and stopped the moment it

    // goes to the background. Previously this stream kept running after the user

    // left the app (the activity stays alive in memory on MIUI/HyperOS), holding

    // the GPS chip on continuously — the main source of battery drain.

    DisposableEffect(owner) {

        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) != 0)

            return@DisposableEffect onDispose { }

        val cl = LocationServices.getFusedLocationProviderClient(ctx)

        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2000L).build()

        val cb = object : LocationCallback() { override fun onLocationResult(r: LocationResult) { curLoc = r.lastLocation } }

        fun startUpdates() = cl.requestLocationUpdates(req, cb, Looper.getMainLooper())

        val obs = LifecycleEventObserver { _, e ->

            when (e) {

                Lifecycle.Event.ON_RESUME -> startUpdates()

                Lifecycle.Event.ON_PAUSE -> cl.removeLocationUpdates(cb)

                else -> {}

            }

        }

        owner.lifecycle.addObserver(obs)

        if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) startUpdates()

        onDispose { owner.lifecycle.removeObserver(obs); cl.removeLocationUpdates(cb) }

    }



    Scaffold(

        topBar = { CenterAlignedTopAppBar(title = { Text("Шлагбаум", fontWeight = FontWeight.Bold) }) },

        floatingActionButton = { ExtendedFloatingActionButton(onClick = { showAdd = true }, icon = { Icon(Icons.Rounded.AddLocationAlt, null) }, text = { Text("Добавить") }) }

    ) { pad ->

        Column(Modifier.padding(pad).padding(horizontal = 16.dp).fillMaxSize()) {

            if (!allOk) {

                Button(onClick = { askAll() }, modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {

                    Icon(Icons.Rounded.Security, null); Spacer(Modifier.width(8.dp)); Text("Выдать все нужные права")

                }

            }

            ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.elevatedCardColors(containerColor = if (auto) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)) {

                Row(Modifier.padding(16.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {

                    Column(Modifier.weight(1f)) { Text("Автооткрытие по GPS", fontWeight = FontWeight.Bold); Text(if (auto) "Активно в фоне" else "Выключено", style = MaterialTheme.typography.bodySmall) }

                    Switch(checked = auto, onCheckedChange = { auto = it; GateStorage.setServiceActive(ctx, it); if (it) restartService() else runCatching { ctx.stopService(Intent(ctx, LocationService::class.java)) } })

                }

            }

            Spacer(Modifier.height(10.dp))

            // Home zone: while inside, GPS is turned off (energy saving)

            ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {

                Column(Modifier.padding(14.dp)) {

                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {

                        Column(Modifier.weight(1f)) {

                            Text("Домашняя зона", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

                            Text(if (home == null) "Не задана — ночной режим отключён" else "Активна — дома GPS полностью выключен", style = MaterialTheme.typography.bodySmall)

                        }

                        FilledTonalButton(onClick = {

                            val l = curLoc

                            if (l != null) {

                                GateStorage.saveHome(ctx, HomePoint(l.latitude, l.longitude, 40f))

                                home = GateStorage.getHome(ctx)

                                restartService()

                            } else Toast.makeText(ctx, "Нет координат — дайте разрешения и включите GPS", Toast.LENGTH_SHORT).show()

                        }) { Icon(Icons.Rounded.MyLocation, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(if (home == null) "Задать" else "Обновить") }

                        if (home != null) {

                            IconButton(onClick = { editHome = true }) { Icon(Icons.Rounded.Edit, null) }

                            IconButton(onClick = { GateStorage.clearHome(ctx); home = null; restartService() }) { Icon(Icons.Rounded.DeleteOutline, null, tint = MaterialTheme.colorScheme.error) }

                        }

                    }

                    home?.let { h ->

                        Text(String.format(Locale.getDefault(), "%.5f, %.5f • радиус %d м", h.lat, h.lon, h.radiusMeters.toInt()), style = MaterialTheme.typography.bodySmall)

                    }

                }

            }

            Spacer(Modifier.height(10.dp))

            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 80.dp)) {

                items(gates, key = { it.id }) { g ->

                    val dist = curLoc?.distanceTo(Location("").apply { latitude = g.lat; longitude = g.lon })?.toInt()

                    ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {

                        Column(Modifier.padding(14.dp)) {

                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {

                                Column(Modifier.weight(1f)) { Text(g.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold); Text("${g.phone} • ${if (dist != null) "$dist м" else "GPS..."}", color = MaterialTheme.colorScheme.primary) }

                                IconButton(onClick = { editGate = g }) { Icon(Icons.Rounded.Edit, null) }

                                IconButton(onClick = { gates = gates.filterNot { it.id == g.id }; GateStorage.saveGates(ctx, gates); restartService() }) { Icon(Icons.Rounded.DeleteOutline, null, tint = MaterialTheme.colorScheme.error) }

                            }

                            Text("Зона: ${g.radiusMeters.toInt()} м • Задержка: ${g.delaySeconds} с", style = MaterialTheme.typography.bodySmall)

                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {

                                Row(verticalAlignment = Alignment.CenterVertically) { Switch(checked = g.autoOpenEnabled, onCheckedChange = { en -> gates = gates.map { if (it.id == g.id) it.copy(autoOpenEnabled = en) else it }; GateStorage.saveGates(ctx, gates); restartService() }); Spacer(Modifier.width(6.dp)); Text("Авто") }

                                FilledTonalButton(onClick = { CallHelper.makeCall(ctx, g.phone) }) { Icon(Icons.Rounded.Call, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Открыть") }

                            }

                        }

                    }

                }

            }

        }

    }

    if (showAdd) AddDialog(curLoc, null, { showAdd = false }) { ng -> gates = gates + ng; GateStorage.saveGates(ctx, gates); showAdd = false; restartService() }

    editGate?.let { eg -> AddDialog(curLoc, eg, { editGate = null }) { ug -> gates = gates.map { if (it.id == ug.id) ug else it }; GateStorage.saveGates(ctx, gates); editGate = null; restartService() } }

    if (editHome) home?.let { hp -> HomeEditDialog(hp, { editHome = false }) { h -> GateStorage.saveHome(ctx, h); home = GateStorage.getHome(ctx); editHome = false; restartService() } }

}

