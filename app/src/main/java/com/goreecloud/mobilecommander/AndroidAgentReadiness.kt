package com.goreecloud.mobilecommander

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import com.goreecloud.mobilecommander.AgentReadiness.DeviceFacts
import com.goreecloud.mobilecommander.AgentReadiness.Fact

/** Explicit local snapshot only: no settings changes, permission prompts or network. */
internal class AndroidAgentReadiness(private val context: Context) {
    fun read(): DeviceFacts = DeviceFacts(
        notificationsEnabled = fact { context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() },
        backgroundRestricted = fact { context.getSystemService(ActivityManager::class.java)?.isBackgroundRestricted },
        batterySaver = fact { context.getSystemService(PowerManager::class.java)?.isPowerSaveMode },
        batteryOptimizationExempt = fact {
            context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName)
        },
        lowPowerStandby = fact {
            if (Build.VERSION.SDK_INT >= 33) context.getSystemService(PowerManager::class.java)?.isLowPowerStandbyEnabled
            else null // Not observable through this API on Android 11/12.
        }
    )

    private fun fact(read: () -> Boolean?): Fact = try {
        when (read()) {
            true -> Fact.YES
            false -> Fact.NO
            null -> Fact.UNKNOWN
        }
    } catch (_: RuntimeException) { Fact.UNKNOWN }
}
