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
        Capability.BACKGROUND_LIMITS -> backgroundSummary()
    }

    private fun format(bytes: Long) = Formatter.formatFileSize(context, bytes)

    /** Each line is one Android setting right now, not a promise that anything can keep running. */
    private fun backgroundSummary(): String =
        AgentReadiness.observe(AndroidAgentReadiness(context).read()).joinToString("\n") {
            context.getString(R.string.background_line,
                context.getString(backgroundLabel(it.indicator)), context.getString(factLabel(it.fact)))
        }

    private fun backgroundLabel(indicator: AgentReadiness.Indicator) = when (indicator) {
        AgentReadiness.Indicator.NOTIFICATIONS_ENABLED -> R.string.background_notifications
        AgentReadiness.Indicator.BACKGROUND_RESTRICTED -> R.string.background_restricted
        AgentReadiness.Indicator.BATTERY_SAVER -> R.string.background_saver
        AgentReadiness.Indicator.BATTERY_OPTIMIZATION_EXEMPT -> R.string.background_unrestricted_battery
        AgentReadiness.Indicator.LOW_POWER_STANDBY -> R.string.background_standby
    }

    private fun factLabel(fact: AgentReadiness.Fact) = when (fact) {
        AgentReadiness.Fact.YES -> R.string.fact_yes
        AgentReadiness.Fact.NO -> R.string.fact_no
        AgentReadiness.Fact.UNKNOWN -> R.string.fact_unknown
    }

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
