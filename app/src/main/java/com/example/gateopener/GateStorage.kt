package com.example.gateopener

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.util.UUID

data class Gate(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val phone: String,
    val lat: Double,
    val lon: Double,
    val radiusMeters: Float = 40f,
    val delaySeconds: Int = 3,
    val autoOpenEnabled: Boolean = true
)

object GateStorage {
    private const val PREFS = "gates_prefs"
    private val gson = Gson()

    fun getGates(c: Context): List<Gate> {
        val json = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("gates_list", null) ?: return emptyList()
        return gson.fromJson(json, object : TypeToken<List<Gate>>() {}.type) ?: emptyList()
    }

    fun saveGates(c: Context, g: List<Gate>) =
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("gates_list", gson.toJson(g)).apply()

    fun isServiceActive(c: Context) =
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("service_active", false)

    fun setServiceActive(c: Context, a: Boolean) =
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("service_active", a).apply()
}
