package com.goreecloud.mobilecommander

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.goreecloud.mobilecommander.core.DiagnosticPolicy.Capability
import java.util.Date

internal fun remoteLabel(capability: Capability) = when (capability) {
    Capability.BATTERY_STATUS -> R.string.remote_battery
    Capability.STORAGE_SUMMARY -> R.string.remote_storage
    Capability.DEVICE_INFO -> R.string.remote_device
    Capability.BACKGROUND_LIMITS -> R.string.background_scope
}

internal fun remoteStatus(phase: RemoteAccess.Phase) = when (phase) {
    RemoteAccess.Phase.OFF -> R.string.remote_off
    RemoteAccess.Phase.CALLING -> R.string.remote_calling
    RemoteAccess.Phase.CONNECTED -> R.string.remote_connected
    RemoteAccess.Phase.NOT_APPROVED -> R.string.remote_not_approved
    RemoteAccess.Phase.UNREACHABLE -> R.string.remote_unreachable
}

private fun ending(end: RemoteAccess.End) = when (end) {
    RemoteAccess.End.TIME_UP -> R.string.remote_ended_time
    RemoteAccess.End.WRONG_HUB -> R.string.remote_ended_wrong_hub
    RemoteAccess.End.FAILED, RemoteAccess.End.REFUSED -> R.string.remote_ended_failed
    RemoteAccess.End.NONE, RemoteAccess.End.OWNER -> null
}

@Composable
internal fun RemoteAccessSection() {
    val context = LocalContext.current
    val choices = remember { RemoteChoices(context) }
    var hub by remember { mutableStateOf(choices.hub) }
    Text(stringResource(R.string.remote_heading), style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.semantics { heading() })
    val paired = hub
    if (paired == null) Pairing { hub = choices.hub }
    else Paired(paired, choices) { hub = null }
}

@Composable
private fun Pairing(done: () -> Unit) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<Int?>(null) }
    Text(stringResource(R.string.remote_intro), style = MaterialTheme.typography.bodyMedium)
    OutlinedTextField(value = text, onValueChange = { text = it.take(4_096); problem = null },
        label = { Text(stringResource(R.string.remote_code)) }, maxLines = 4, isError = problem != null,
        supportingText = problem?.let { { Text(stringResource(it)) } }, modifier = Modifier.fillMaxWidth())
    Button(onClick = {
        val hub = RemoteHub.parse(text)
        when {
            hub == null -> problem = R.string.remote_code_wrong
            RemoteAccess.pair(context, hub) -> done()
            else -> problem = R.string.remote_key_failed
        }
    }, enabled = text.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.remote_pair)) }
}

@Composable
private fun Paired(hub: RemoteHub, choices: RemoteChoices, unpaired: () -> Unit) {
    val context = LocalContext.current
    val phase = RemoteAccess.phase
    val on = phase != RemoteAccess.Phase.OFF
    var allowed by remember { mutableStateOf(choices.allowed) }
    var unlimited by remember { mutableStateOf(choices.unlimited) }
    var hidden by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    val code = remember(hub) { RemoteAccess.code() }
    val turnOn = {
        hidden = !RemoteAccessService.canNotify(context)
        if (!hidden) RemoteAccess.start(context)
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { turnOn() }

    Text(stringResource(R.string.remote_paired, hub.address), style = MaterialTheme.typography.bodyMedium)
    if (code != null) {
        Text(stringResource(R.string.remote_check_code), style = MaterialTheme.typography.labelLarge)
        Text(code, style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.remote_check_detail), style = MaterialTheme.typography.bodyMedium)
    }
    Text(stringResource(R.string.remote_allowed), style = MaterialTheme.typography.titleMedium)
    Capability.values().forEach { capability ->
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
            .toggleable(value = capability in allowed, enabled = !on, role = Role.Checkbox) { checked ->
                allowed = if (checked) allowed + capability else allowed - capability
                choices.allowed = allowed
            }, verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = capability in allowed, onCheckedChange = null, enabled = !on)
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.remote_may_read, stringResource(remoteLabel(capability))),
                style = MaterialTheme.typography.bodyLarge)
        }
    }
    Text(stringResource(R.string.remote_how_long), style = MaterialTheme.typography.titleMedium)
    Column(Modifier.fillMaxWidth().selectableGroup()) {
        listOf(false to R.string.remote_one_hour, true to R.string.remote_no_limit).forEach { (value, label) ->
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                .selectable(selected = unlimited == value, enabled = !on, role = Role.RadioButton) {
                    unlimited = value
                    choices.unlimited = value
                }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = unlimited == value, onClick = null, enabled = !on)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
    val status = ending(RemoteAccess.end)?.takeUnless { on } ?: remoteStatus(phase)
    Text(stringResource(status), style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    RemoteAccess.lastRead?.let {
        Text(stringResource(R.string.remote_last_read, stringResource(remoteLabel(it.capability)),
            DateFormat.getTimeFormat(context).format(Date(it.atMillis))), style = MaterialTheme.typography.bodyMedium)
    }
    if (on) {
        Button(onClick = { RemoteAccess.stop() }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.remote_turn_off))
        }
        return
    }
    Button(onClick = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        else turnOn()
    }, enabled = allowed.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.remote_turn_on))
    }
    if (hidden) {
        Text(stringResource(R.string.remote_needs_notification), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = {
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.remote_open_notifications)) }
    }
    if (confirming) {
        Text(stringResource(R.string.remote_unpair_detail), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = { RemoteAccess.unpair(context); unpaired() }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.remote_unpair_confirm))
        }
        TextButton(onClick = { confirming = false }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.remote_keep))
        }
    } else TextButton(onClick = { confirming = true }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.remote_unpair))
    }
}
