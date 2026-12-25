package com.goreecloud.mobilecommander

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.goreecloud.mobilecommander.core.DiagnosticPolicy.Capability
import java.util.Date

internal fun remoteLabel(capability: Capability) = when (capability) {
    Capability.BATTERY_STATUS -> R.string.detail_battery
    Capability.STORAGE_SUMMARY -> R.string.detail_storage
    Capability.DEVICE_INFO -> R.string.detail_device
    Capability.BACKGROUND_LIMITS -> R.string.detail_background
}

internal fun detailIcon(capability: Capability) = when (capability) {
    Capability.BATTERY_STATUS -> Icons.battery
    Capability.STORAGE_SUMMARY -> Icons.storage
    Capability.DEVICE_INFO -> Icons.device
    Capability.BACKGROUND_LIMITS -> Icons.limits
}

/** One short line for the notification. */
internal fun remoteStatus(phase: RemoteAccess.Phase) = when (phase) {
    RemoteAccess.Phase.OFF -> R.string.remote_off_detail
    RemoteAccess.Phase.CALLING -> R.string.remote_calling
    RemoteAccess.Phase.CONNECTED -> R.string.remote_connected_line
    RemoteAccess.Phase.NOT_APPROVED -> R.string.remote_waiting_line
    RemoteAccess.Phase.UNREACHABLE -> R.string.remote_unreachable
    RemoteAccess.Phase.BLOCKED -> R.string.remote_blocked
}

private fun ending(end: RemoteAccess.End) = when (end) {
    RemoteAccess.End.TIME_UP -> R.string.remote_ended_time
    RemoteAccess.End.WRONG_HUB -> R.string.remote_ended_wrong_hub
    RemoteAccess.End.FAILED, RemoteAccess.End.REFUSED -> R.string.remote_ended_failed
    RemoteAccess.End.NONE, RemoteAccess.End.OWNER -> null
}

@Composable
internal fun AccessScreen(open: (Place) -> Unit) {
    val context = LocalContext.current
    val choices = remember { RemoteChoices(context) }
    var paired by remember { mutableStateOf(choices.hub != null) }
    if (paired) Paired(choices, open) else Pairing { paired = true }
}

@Composable
private fun Pairing(done: () -> Unit) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<Int?>(null) }
    val field = stringResource(R.string.pair_code_field)
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    Page {
        StateField(Quiet, Art.RESTING, stringResource(R.string.pair_title), stringResource(R.string.pair_detail))
        Body {
            Group(stringResource(R.string.pair_code))
            OutlinedTextField(text, { text = it.take(4_096); problem = null },
                placeholder = { Text("mc1|…", fontFamily = FontFamily.Monospace) },
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                shape = MaterialTheme.shapes.medium, colors = fieldColors(), minLines = 3, maxLines = 4, isError = problem != null,
                supportingText = { Text(stringResource(problem ?: R.string.pair_code_help)) },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp).semantics { contentDescription = field })
            MainButton(stringResource(if (text.isBlank()) R.string.pair_paste else R.string.pair_now), Modifier.padding(top = 12.dp)) {
                focus.clearFocus()
                keyboard?.hide() // or it would stay over the floating bar once the field is gone
                // Android tells the owner whenever an app reads the clipboard. It happens only on this tap.
                if (text.isBlank()) text = context.getSystemService(ClipboardManager::class.java)
                    ?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty().take(4_096)
                val hub = RemoteHub.parse(text)
                when {
                    hub == null -> problem = R.string.pair_wrong
                    context.remote.pair(hub) -> done()
                    else -> problem = R.string.pair_key_failed
                }
            }
        }
    }
}

@Composable
private fun Paired(choices: RemoteChoices, open: (Place) -> Unit) {
    val context = LocalContext.current
    val remote = context.remote
    var allowed by remember { mutableStateOf(choices.allowed) }
    var hidden by remember { mutableStateOf(false) }
    val turnOn = {
        hidden = !RemoteAccessService.canNotify(context)
        if (!hidden) remote.start()
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { turnOn() }
    val phase = remote.shown
    val turnOff = stringResource(R.string.remote_turn_off_short)
    val approvals = remote.approvals
    val deciding = approvals.setup != Approvals.Setup.OFF

    Page {
        when {
            phase == RemoteAccess.Phase.OFF && hidden -> StateField(NeedsYou, Art.LOST, stringResource(R.string.remote_notify_title),
                stringResource(R.string.remote_notify_detail), action = stringResource(R.string.remote_notify_open)) {
                hidden = false
                context.startActivity(notificationSettings(context))
            }
            phase == RemoteAccess.Phase.OFF -> {
                val end = ending(remote.end)
                StateField(if (end == null || remote.end == RemoteAccess.End.TIME_UP) Quiet else NeedsYou, Art.RESTING,
                    stringResource(R.string.remote_off),
                    stringResource(end ?: if (allowed.isEmpty() && !deciding) R.string.remote_off_choose else R.string.remote_off_detail),
                    action = stringResource(R.string.remote_turn_on), enabled = allowed.isNotEmpty() || deciding) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                        ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else turnOn()
                }
            }
            phase == RemoteAccess.Phase.CONNECTED && approvals.waiting > 0 -> StateField(NeedsYou, Art.WAITING,
                pluralStringResource(R.plurals.change_waits, approvals.waiting, approvals.waiting), stringResource(R.string.change_waits_detail),
                action = stringResource(R.string.change_look)) { open(Place.CHANGE) }
            phase == RemoteAccess.Phase.CONNECTED -> {
                val count = stringArrayResource(R.array.remote_can_read)[allowed.size]
                val last = remote.lastRead?.let {
                    " " + stringResource(R.string.remote_last_was, stringResource(remoteLabel(it.capability)).lowercase(),
                        DateFormat.getTimeFormat(context).format(Date(it.atMillis)))
                }.orEmpty()
                StateField(Good, Art.ANSWERED, stringResource(R.string.remote_connected), count + last, action = turnOff) { remote.stop() }
            }
            phase == RemoteAccess.Phase.CALLING -> StateField(Good, Art.WAITING, stringResource(R.string.remote_calling),
                stringResource(R.string.remote_calling_detail), action = turnOff) { remote.stop() }
            phase == RemoteAccess.Phase.NOT_APPROVED -> StateField(NeedsYou, Art.WAITING, stringResource(R.string.remote_compare),
                stringResource(R.string.remote_compare_detail))
            phase == RemoteAccess.Phase.BLOCKED -> StateField(NeedsYou, Art.BLOCKED, stringResource(R.string.remote_blocked),
                stringResource(R.string.remote_blocked_detail), action = stringResource(R.string.remote_blocked_open)) {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
            }
            else -> StateField(NeedsYou, Art.LOST, stringResource(R.string.remote_unreachable),
                stringResource(R.string.remote_unreachable_detail), action = turnOff) { remote.stop() }
        }
        Body {
            when (phase) {
                RemoteAccess.Phase.NOT_APPROVED -> {
                    Group(stringResource(R.string.remote_check_code))
                    CheckCode(remote.code().orEmpty())
                    Note(stringResource(R.string.remote_compare_note), Modifier.padding(top = 12.dp, bottom = 16.dp))
                    OtherButton(stringResource(R.string.remote_stop_waiting)) { remote.stop() }
                }
                RemoteAccess.Phase.BLOCKED -> {
                    Group(stringResource(R.string.blocked_fix))
                    Column {
                        listOf(R.string.blocked_step_1, R.string.blocked_step_2, R.string.blocked_step_3).forEachIndexed { n, step ->
                            if (n > 0) Rule()
                            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("${n + 1}", Modifier.widthIn(min = 24.dp), style = MaterialTheme.typography.titleLargeEmphasized,
                                    color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center)
                                Spacer(Modifier.width(16.dp))
                                Text(strong(stringResource(step)), Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                    Note(stringResource(R.string.blocked_names), Modifier.padding(top = 4.dp, bottom = 16.dp))
                    OtherButton(stringResource(R.string.remote_turn_off)) { remote.stop() }
                }
                else -> {
                    approvals.last?.let {
                        Text(stringResource(when (it.outcome) {
                            Approvals.Outcome.APPROVED -> R.string.last_approved
                            Approvals.Outcome.TURNED_DOWN -> R.string.last_turned_down
                            Approvals.Outcome.UNSURE -> R.string.last_unsure
                            Approvals.Outcome.REFUSED -> R.string.last_refused
                        }, visible(it.name), DateFormat.getTimeFormat(context).format(Date(it.atMillis))),
                            Modifier.padding(top = 18.dp), style = MaterialTheme.typography.bodyLarge)
                    }
                    Group(stringResource(R.string.remote_allowed))
                    Capability.values().forEachIndexed { n, capability ->
                        if (n > 0) Rule()
                        SwitchRow(detailIcon(capability), stringResource(remoteLabel(capability)), capability in allowed) { on ->
                            allowed = if (on) allowed + capability else allowed - capability
                            remote.choose(allowed)
                        }
                    }
                    Rule()
                    LinkRow(Icons.timer, stringResource(R.string.stays_on),
                        stringResource(if (choices.unlimited) R.string.stays_on_always else R.string.stays_on_hour)) { open(Place.STAYS_ON) }
                    Rule()
                    LinkRow(Icons.approve, stringResource(R.string.approvals), stringResource(when (approvals.setup) {
                        Approvals.Setup.OFF -> R.string.approvals_off
                        Approvals.Setup.OFFERED -> R.string.approvals_compare
                        Approvals.Setup.CONFIRMED -> R.string.approvals_on
                    })) { open(Place.APPROVALS) }
                    if (phase == RemoteAccess.Phase.CONNECTED && approvals.waiting > 0)
                        OtherButton(stringResource(R.string.remote_turn_off), Modifier.padding(top = 16.dp)) { remote.stop() }
                }
            }
        }
    }
}

/** Large, in groups of five, because the owner compares it by eye. */
@Composable
internal fun CheckCode(code: String) = Text(code.split('-').chunked(2).joinToString("\n") { it.joinToString("  ") },
    style = MaterialTheme.typography.headlineLarge.copy(fontFamily = FontFamily.Monospace, lineHeight = 44.sp, letterSpacing = 1.sp))

@Composable
internal fun StaysOnScreen(back: () -> Unit) {
    val context = LocalContext.current
    var always by remember { mutableStateOf(RemoteChoices(context).unlimited) }
    Page {
        PageTitle(stringResource(R.string.stays_on), stringResource(R.string.stays_on_detail), back)
        Body {
            Column(Modifier.fillMaxWidth().selectableGroup()) {
                listOf(Triple(false, R.string.stays_on_hour, R.string.stays_on_hour_detail),
                    Triple(true, R.string.stays_on_always, R.string.stays_on_always_detail)).forEachIndexed { n, (value, label, detail) ->
                    if (n > 0) Rule()
                    ChoiceRow(stringResource(label), stringResource(detail), always == value) {
                        always = value
                        context.remote.stayOn(value)
                    }
                }
            }
        }
    }
}

@Composable
internal fun HubScreen(back: () -> Unit) {
    val context = LocalContext.current
    val hub = remember { RemoteChoices(context).hub }
    var confirming by remember { mutableStateOf(false) }
    Page {
        PageTitle(stringResource(R.string.hub_title), hub?.let { stringResource(R.string.hub_at, it.address) }, back)
        Body {
            Group(stringResource(R.string.remote_check_code))
            CheckCode(context.remote.code().orEmpty())
            Note(stringResource(R.string.hub_code_detail), Modifier.padding(top = 12.dp, bottom = 20.dp))
            if (confirming) {
                Note(stringResource(R.string.hub_unpair_detail), Modifier.padding(bottom = 16.dp))
                MainButton(stringResource(R.string.hub_unpair_confirm), Modifier.padding(bottom = 12.dp)) { context.remote.unpair(); back() }
                OtherButton(stringResource(R.string.hub_keep)) { confirming = false }
            } else OtherButton(stringResource(R.string.hub_unpair)) { confirming = true }
        }
    }
}

internal fun notificationSettings(context: Context): Intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

/** Text between bars is a name to look for, so it stands out. */
private fun strong(text: String) = buildAnnotatedString {
    text.split('|').forEachIndexed { n, part ->
        if (n % 2 == 0) append(part) else withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(part) }
    }
}
