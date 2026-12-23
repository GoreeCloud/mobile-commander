package com.goreecloud.mobilecommander

import android.content.SharedPreferences
import android.view.Window
import android.view.WindowManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.edit

/**
 * The owner's choice to let Android capture this app. Off until chosen, and off if the stored
 * value cannot be read. It never grants or extends diagnostic or file access.
 */
internal class ScreenPrivacy(private val window: Window, private val preferences: SharedPreferences) {
    var screenshotsAllowed by mutableStateOf(preferences.all[KEY] as? Boolean ?: false)
        private set

    init { apply() }

    fun allowScreenshots(allowed: Boolean) {
        screenshotsAllowed = allowed
        apply()
        preferences.edit { putBoolean(KEY, allowed) }
    }

    private fun apply() {
        if (screenshotsAllowed) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    private companion object { const val KEY = "allow_screenshots" }
}

@Composable
internal fun ScreenPrivacySection(privacy: ScreenPrivacy) {
    Text(stringResource(R.string.screen_privacy_heading), style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.semantics { heading() })
    Text(stringResource(R.string.screen_privacy_detail), style = MaterialTheme.typography.bodyMedium)
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
        .toggleable(value = privacy.screenshotsAllowed, role = Role.Switch, onValueChange = privacy::allowScreenshots),
        verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.screen_privacy_allow), modifier = Modifier.weight(1f))
        Switch(checked = privacy.screenshotsAllowed, onCheckedChange = null)
    }
}
