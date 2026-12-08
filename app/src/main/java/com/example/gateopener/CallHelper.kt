package com.example.gateopener

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.core.content.ContextCompat

object CallHelper {
    fun makeCall(context: Context, phone: String) {
        val cleanPhone = phone.replace(Regex("[^+0-9]"), "")
        if (cleanPhone.isEmpty()) return

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
            val intent = Intent(Intent.ACTION_CALL).apply {
                data = Uri.parse("tel:$cleanPhone")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
        } else {
            Toast.makeText(context, "Нет разрешения на звонки", Toast.LENGTH_SHORT).show()
        }
    }
}
