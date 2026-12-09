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

data class HomePoint(
    val lat: Double,
    val lon: Double,
    val radiusMeters: Float = 40f
)

object GateStorage {
    private const val PREFS = "gates_prefs"
    private const val HOME_KEY = "home_point"
    private val gson = Gson()

    fun getGates(c: Context): List<Gate> {
        val json = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("gates_list", null) ?: return emptyList()
        return gson.fromJson(json, object : TypeToken<List<Gate>>() {}.type)
    }

    fun saveGates(c: Context, g: List<Gate>) =
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("gates_list", gson.toJson(g)).apply()

    fun isServiceActive(c: Context): Boolean =
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("service_active", false)

    fun setServiceActive(c: Context, a: Boolean) =
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("service_active", a).apply()

    fun getHome(c: Context): HomePoint? {
        val json = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(HOME_KEY, null) ?: return null
        return try {
            gson.fromJson(json, HomePoint::class.java)
        } catch (e: Exception) {
            null
        }
    }

    fun saveHome(c: Context, h: HomePoint) =
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(HOME_KEY, gson.toJson(h)).apply()

    fun clearHome(c: Context) =
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(HOME_KEY).putBoolean("home_state", false).apply()

    /** Persisted "currently at home" flag — survives MIUI process restarts. */
    fun getHomeState(c: Context): Boolean =
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("home_state", false)

    fun setHomeState(c: Context, v: Boolean) =
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("home_state", v).apply()
}
