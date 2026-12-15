package com.goreecloud.mobilecommander

import android.app.ActivityManager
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
            val capacity = LocalCapacity.validated(stats.availableBytes, stats.totalBytes)
            if (capacity == null) context.getString(R.string.capacity_unavailable)
            else context.getString(R.string.storage_capacity,
                format(capacity.available), format(capacity.total), format(capacity.unavailable))
        }
        Capability.DEVICE_INFO -> deviceSummary()
    }

    private fun format(bytes: Long) = Formatter.formatFileSize(context, bytes)

    private fun deviceSummary(): String {
        val unknown = context.getString(R.string.capacity_unavailable)
        val version = safeFileLabel(Build.VERSION.RELEASE) ?: unknown
        val manufacturer = safeFileLabel(Build.MANUFACTURER) ?: unknown
        val model = safeFileLabel(Build.MODEL) ?: unknown
        val memory = try {
            context.getSystemService(ActivityManager::class.java)?.let { manager ->
                val info = ActivityManager.MemoryInfo()
                manager.getMemoryInfo(info)
                LocalCapacity.validated(info.availMem, info.totalMem)
            }
        } catch (_: RuntimeException) { null }
        val processors = Runtime.getRuntime().availableProcessors().takeIf { it > 0 }
        return buildString {
            append(context.getString(R.string.device_platform, version, Build.VERSION.SDK_INT, manufacturer, model))
            appendLine()
            append(if (memory == null) context.getString(R.string.memory_unavailable)
                else context.getString(R.string.memory_capacity, format(memory.available), format(memory.total)))
            appendLine()
            append(if (processors == null) context.getString(R.string.processors_unavailable)
                else context.getString(R.string.processors_available, processors))
        }
    }
}
