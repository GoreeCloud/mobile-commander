package com.goreecloud.mobilecommander

import android.content.Context
import android.os.BatteryManager
import android.os.Build
import android.os.StatFs
import android.text.format.Formatter
import com.goreecloud.mobilecommander.core.DiagnosticPolicy.Capability

/** Local, read-only collectors; no identifiers, serials, files, or network access. */
internal class LocalDiagnostics(private val context: Context) {
    fun collect(capability: Capability): String = when (capability) {
        Capability.BATTERY_STATUS -> {
            val manager = context.getSystemService(BatteryManager::class.java)
            val level = manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            if (level == null || level !in 0..100) "Battery level unavailable"
            else "$level% · " + if (manager.isCharging) "Charging" else "Not charging"
        }
        Capability.STORAGE_SUMMARY -> {
            val stats = StatFs(context.filesDir.absolutePath)
            val available = Formatter.formatFileSize(context, stats.availableBytes)
            val total = Formatter.formatFileSize(context, stats.totalBytes)
            "$available available of $total (app data volume)"
        }
        Capability.DEVICE_INFO -> "Android ${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT} · ${Build.MANUFACTURER} ${Build.MODEL}"
    }
}
