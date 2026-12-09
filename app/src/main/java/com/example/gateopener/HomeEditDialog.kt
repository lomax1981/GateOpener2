package com.example.gateopener

import android.annotation.SuppressLint
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.google.android.gms.location.LocationServices

@SuppressLint("MissingPermission")
@Composable
fun HomeEditDialog(home: HomePoint, onDismiss: () -> Unit, onSave: (HomePoint) -> Unit) {
    val ctx = LocalContext.current
    var lat by remember { mutableStateOf(home.lat.toString()) }
    var lon by remember { mutableStateOf(home.lon.toString()) }
    var rad by remember { mutableStateOf(home.radiusMeters.toInt().toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Домашняя зона") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Точка, внутри которой фоновый режим полностью выключается. " +
                        "Координаты можно обновить по текущему местоположению или ввести вручную, радиус — изменить.",
                    style = MaterialTheme.typography.bodySmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(lat, { lat = it }, label = { Text("Широта") }, modifier = Modifier.weight(1f), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(lon, { lon = it }, label = { Text("Долгота") }, modifier = Modifier.weight(1f), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                OutlinedTextField(rad, { rad = it }, label = { Text("Радиус (м)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                FilledTonalButton(onClick = {
                    LocationServices.getFusedLocationProviderClient(ctx).lastLocation.addOnSuccessListener { l ->
                        if (l != null) { lat = l.latitude.toString(); lon = l.longitude.toString() }
                        else Toast.makeText(ctx, "Включите GPS", Toast.LENGTH_SHORT).show()
                    }
                }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.MyLocation, null); Spacer(Modifier.width(8.dp)); Text("Моя текущая позиция")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val la = lat.trim().replace(',', '.').toDoubleOrNull()
                val lo = lon.trim().replace(',', '.').toDoubleOrNull()
                val r = rad.trim().replace(',', '.').toFloatOrNull()
                if (la == null || lo == null || la < -90.0 || la > 90.0 || lo < -180.0 || lo > 180.0 || r == null || r < 20f || r > 5000f) {
                    Toast.makeText(ctx, "Проверьте значения: координаты и радиус 20–5000 м", Toast.LENGTH_SHORT).show()
                } else {
                    onSave(HomePoint(la, lo, r))
                }
            }) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}
