package com.goreecloud.mobilecommander

import android.app.ActivityManager
import android.content.Context
import android.os.BatteryManager
import android.os.Build
import android.os.StatFs
import android.text.format.Formatter
import com.goreecloud.mobilecommander.core.DiagnosticPolicy.Capability

/** One reading as plain values. Null means Android did not give a usable answer. */
internal sealed interface Reading {
    class Battery(val level: Int?, val charging: Boolean) : Reading
    class Storage(val capacity: LocalCapacity?) : Reading
    class Device(val version: String?, val api: Int, val maker: String?, val model: String?,
                 val memory: LocalCapacity?, val processors: Int?) : Reading
    class Background(val observations: List<AgentReadiness.Observation>) : Reading
    data object Failed : Reading
}

internal fun backgroundLabel(indicator: AgentReadiness.Indicator) = when (indicator) {
    AgentReadiness.Indicator.NOTIFICATIONS_ENABLED -> R.string.background_notifications
    AgentReadiness.Indicator.BACKGROUND_RESTRICTED -> R.string.background_restricted
    AgentReadiness.Indicator.BATTERY_SAVER -> R.string.background_saver
    AgentReadiness.Indicator.BATTERY_OPTIMIZATION_EXEMPT -> R.string.background_unrestricted_battery
    AgentReadiness.Indicator.LOW_POWER_STANDBY -> R.string.background_standby
}

internal fun factLabel(fact: AgentReadiness.Fact) = when (fact) {
    AgentReadiness.Fact.YES -> R.string.fact_yes
    AgentReadiness.Fact.NO -> R.string.fact_no
    AgentReadiness.Fact.UNKNOWN -> R.string.fact_unknown
}

/** Local, read-only collectors; no identifiers, serials, files, or network access. */
internal class LocalDiagnostics(private val context: Context) {
    fun measure(capability: Capability): Reading = when (capability) {
        Capability.BATTERY_STATUS -> {
            val manager = context.getSystemService(BatteryManager::class.java)
            Reading.Battery(manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 },
                manager?.isCharging == true)
        }
        Capability.STORAGE_SUMMARY -> {
            val stats = StatFs(context.filesDir.absolutePath)
            Reading.Storage(LocalCapacity.validated(stats.availableBytes, stats.totalBytes))
        }
        Capability.DEVICE_INFO -> Reading.Device(safeFileLabel(Build.VERSION.RELEASE), Build.VERSION.SDK_INT,
            safeFileLabel(Build.MANUFACTURER), safeFileLabel(Build.MODEL), memory(),
            Runtime.getRuntime().availableProcessors().takeIf { it > 0 })
        // Each line is one Android setting right now, not a promise that anything can keep running.
        Capability.BACKGROUND_LIMITS -> Reading.Background(AgentReadiness.observe(AndroidAgentReadiness(context).read()))
    }

    /** The same reading as text, for the owner's hub. */
    fun collect(capability: Capability): String = when (val reading = measure(capability)) {
        is Reading.Battery -> if (reading.level == null) "Battery level unavailable"
            else "${reading.level}% · " + if (reading.charging) "Charging" else "Not charging"
        is Reading.Storage -> reading.capacity?.let { context.getString(R.string.storage_capacity,
            format(it.available), format(it.total), format(it.unavailable)) } ?: context.getString(R.string.capacity_unavailable)
        is Reading.Device -> describe(reading)
        is Reading.Background -> reading.observations.joinToString("\n") {
            context.getString(R.string.background_line,
                context.getString(backgroundLabel(it.indicator)), context.getString(factLabel(it.fact)))
        }
        Reading.Failed -> context.getString(R.string.capacity_unavailable)
    }

    private fun describe(device: Reading.Device): String {
        val unknown = context.getString(R.string.capacity_unavailable)
        return listOf(
            context.getString(R.string.device_platform, device.version ?: unknown, device.api, device.maker ?: unknown, device.model ?: unknown),
            device.memory?.let { context.getString(R.string.memory_capacity, format(it.available), format(it.total)) }
                ?: context.getString(R.string.memory_unavailable),
            device.processors?.let { context.getString(R.string.processors_available, it) }
                ?: context.getString(R.string.processors_unavailable)).joinToString("\n")
    }

    private fun memory(): LocalCapacity? = try {
        context.getSystemService(ActivityManager::class.java)?.let { manager ->
            val info = ActivityManager.MemoryInfo()
            manager.getMemoryInfo(info)
            LocalCapacity.validated(info.availMem, info.totalMem)
        }
    } catch (_: RuntimeException) { null }

    private fun format(bytes: Long) = Formatter.formatFileSize(context, bytes)
}
