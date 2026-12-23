package com.goreecloud.mobilecommander

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * Support area. [share], [openProject] and [openSecurity] return whether Android could open something;
 * no result says that a report was delivered.
 */
@Composable
internal fun SupportSection(version: String, environment: String, tipsDismissed: Boolean,
                            replaySetup: () -> Unit, replayTips: () -> Unit,
                            share: (String) -> Boolean, openProject: () -> Boolean, openSecurity: () -> Boolean) {
    var reporting by rememberSaveable { mutableStateOf(false) }
    var webUnavailable by rememberSaveable { mutableStateOf(false) }
    Text(stringResource(R.string.guide_support), style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.semantics { heading() })
    Text(stringResource(R.string.support_version, version), style = MaterialTheme.typography.bodyMedium)
    TextButton(onClick = replaySetup) { Text(stringResource(R.string.guide_replay)) }
    if (tipsDismissed) TextButton(onClick = replayTips) { Text(stringResource(R.string.tip_replay)) }
    TextButton(onClick = { webUnavailable = !openProject() }) {
        Text(stringResource(R.string.support_project))
    }
    Text(stringResource(R.string.support_security_detail), style = MaterialTheme.typography.bodyMedium)
    TextButton(onClick = { webUnavailable = !openSecurity() }) {
        Text(stringResource(R.string.support_security))
    }
    if (webUnavailable) Text(stringResource(R.string.support_project_unavailable),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    if (reporting) ProblemReportForm(environment, share) { reporting = false }
    else TextButton(onClick = { reporting = true }) { Text(stringResource(R.string.report_open)) }
}

@Composable
private fun ProblemReportForm(environment: String, share: (String) -> Boolean, close: () -> Unit) {
    var summary by rememberSaveable { mutableStateOf("") }
    var details by rememberSaveable { mutableStateOf("") }
    var steps by rememberSaveable { mutableStateOf("") }
    var includeVersions by rememberSaveable { mutableStateOf(false) }
    var outcome by rememberSaveable { mutableStateOf<Int?>(null) }
    val text = ProblemReport(summary, details, steps, environment.takeIf { includeVersions }).text()

    Text(stringResource(R.string.report_heading), style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { heading() })
    Text(stringResource(R.string.report_boundary), style = MaterialTheme.typography.bodyMedium)
    OutlinedTextField(summary, { summary = it.take(ProblemReport.SUMMARY_LIMIT); outcome = null },
        label = { Text(stringResource(R.string.report_summary)) }, singleLine = true,
        modifier = Modifier.fillMaxWidth())
    OutlinedTextField(details, { details = it.take(ProblemReport.BODY_LIMIT); outcome = null },
        label = { Text(stringResource(R.string.report_details)) }, minLines = 3,
        modifier = Modifier.fillMaxWidth())
    OutlinedTextField(steps, { steps = it.take(ProblemReport.BODY_LIMIT); outcome = null },
        label = { Text(stringResource(R.string.report_steps)) }, minLines = 2,
        modifier = Modifier.fillMaxWidth())
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
        .toggleable(value = includeVersions, role = Role.Checkbox) { includeVersions = it; outcome = null },
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = includeVersions, onCheckedChange = null)
        Spacer(Modifier.width(12.dp))
        Text(stringResource(R.string.report_versions), style = MaterialTheme.typography.bodyLarge)
    }
    if (text == null) Text(stringResource(R.string.report_incomplete), style = MaterialTheme.typography.bodyMedium)
    else {
        Text(stringResource(R.string.report_preview), style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
    Button(onClick = {
        text?.let { outcome = if (share(it)) R.string.report_opened else R.string.report_unavailable }
    }, enabled = text != null, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.report_share)) }
    outcome?.let { Text(stringResource(it), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
    OutlinedButton(onClick = close, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.report_discard)) }
}
