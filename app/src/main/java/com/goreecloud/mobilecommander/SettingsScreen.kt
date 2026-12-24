package com.goreecloud.mobilecommander

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** [openProject] and [openSecurity] return whether Android could open something. */
@Composable
internal fun SettingsScreen(privacy: ScreenPrivacy, version: String, notificationsAllowed: Boolean, open: (Place) -> Unit,
                            replaySetup: () -> Unit, openProject: () -> Boolean, openSecurity: () -> Boolean) {
    val context = LocalContext.current
    val paired = remember { RemoteChoices(context).hub != null }
    var webUnavailable by rememberSaveable { mutableStateOf(false) }
    Page {
        PageTitle(stringResource(R.string.place_settings))
        Body {
            Group(stringResource(R.string.settings_privacy), top = 12)
            LinkRow(Icons.screenshot, stringResource(R.string.screenshots), stringResource(privacy.mode.short)) { open(Place.SCREENSHOTS) }
            Rule()
            LinkRow(Icons.bell, stringResource(R.string.notifications), stringResource(
                if (notificationsAllowed) R.string.notifications_allowed else R.string.notifications_off), leaves = true) {
                context.startActivity(notificationSettings(context))
            }
            Rule()
            LinkRow(Icons.hub, stringResource(R.string.hub_title), stringResource(if (paired) R.string.hub_paired else R.string.hub_none)) {
                open(if (paired) Place.HUB else Place.ACCESS)
            }
            Group(stringResource(R.string.settings_help), top = 20)
            LinkRow(Icons.guide, stringResource(R.string.help_guide), onClick = replaySetup)
            Rule()
            LinkRow(Icons.problem, stringResource(R.string.report_title)) { open(Place.REPORT) }
            Rule()
            LinkRow(Icons.shield, stringResource(R.string.help_security), leaves = true) { webUnavailable = !openSecurity() }
            Rule()
            LinkRow(Icons.web, stringResource(R.string.help_project), leaves = true) { webUnavailable = !openProject() }
            if (webUnavailable) Note(stringResource(R.string.help_no_browser),
                Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
            Note(stringResource(R.string.about_version, version), Modifier.padding(top = 14.dp))
            Note(stringResource(R.string.about_limits), Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
internal fun ScreenshotsScreen(privacy: ScreenPrivacy, back: () -> Unit) = Page {
    PageTitle(stringResource(R.string.screenshots), stringResource(R.string.screenshots_page_detail), back)
    Body {
        Column(Modifier.fillMaxWidth().selectableGroup()) {
            ScreenshotMode.entries.forEachIndexed { n, choice ->
                if (n > 0) Rule()
                ChoiceRow(stringResource(choice.label), stringResource(choice.detail), privacy.mode == choice) { privacy.choose(choice) }
            }
        }
        if (privacy.canHideRecents && privacy.mode == ScreenshotMode.ALWAYS) {
            Rule()
            SwitchRow(Icons.device, stringResource(R.string.screenshots_hide_recents), privacy.hiddenFromRecents, privacy::hideFromRecents)
        }
    }
}

/** [share] returns whether Android accepted the request; no result says that a report was delivered. */
@Composable
internal fun ReportScreen(environment: String, share: (String) -> Boolean, back: () -> Unit) {
    var summary by rememberSaveable { mutableStateOf("") }
    var details by rememberSaveable { mutableStateOf("") }
    var steps by rememberSaveable { mutableStateOf("") }
    var includeVersions by rememberSaveable { mutableStateOf(false) }
    var outcome by rememberSaveable { mutableStateOf<Int?>(null) }
    val text = ProblemReport(summary, details, steps, environment.takeIf { includeVersions }).text()
    Page {
        PageTitle(stringResource(R.string.report_title), stringResource(R.string.report_detail), back)
        Body {
            Entry(summary, R.string.report_summary, 1) { summary = it.take(ProblemReport.SUMMARY_LIMIT); outcome = null }
            Entry(details, R.string.report_what, 3) { details = it.take(ProblemReport.BODY_LIMIT); outcome = null }
            Entry(steps, R.string.report_steps, 2) { steps = it.take(ProblemReport.BODY_LIMIT); outcome = null }
            SwitchRow(Icons.device, stringResource(R.string.report_versions), includeVersions) { includeVersions = it; outcome = null }
            if (text != null) {
                Rule()
                Text(stringResource(R.string.report_preview), Modifier.padding(top = 14.dp, bottom = 6.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleMedium)
                Note(text)
            }
            MainButton(stringResource(R.string.report_share), Modifier.padding(top = 16.dp), text != null) {
                text?.let { outcome = if (share(it)) R.string.report_opened else R.string.report_unavailable }
            }
            Note(stringResource(outcome ?: if (text == null) R.string.report_incomplete else R.string.report_ready),
                Modifier.padding(top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite })
        }
    }
}

@Composable
private fun Entry(value: String, label: Int, lines: Int, change: (String) -> Unit) =
    OutlinedTextField(value, change, Modifier.fillMaxWidth().padding(bottom = 12.dp), label = { Text(stringResource(label)) },
        shape = MaterialTheme.shapes.medium, colors = fieldColors(), singleLine = lines == 1, minLines = lines)
