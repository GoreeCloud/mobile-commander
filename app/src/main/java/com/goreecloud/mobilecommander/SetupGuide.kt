package com.goreecloud.mobilecommander

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

@Composable
internal fun SetupGuide(step: Int, replaying: Boolean, next: () -> Unit,
                        back: () -> Unit, exit: () -> Unit) {
    require(step in 0 until GuidanceProgress.COMPLETE)
    val title = when (step) {
        0 -> R.string.guide_welcome
        1 -> R.string.guide_privacy
        else -> R.string.guide_first_action
    }
    val detail = when (step) {
        0 -> R.string.guide_welcome_detail
        1 -> R.string.guide_privacy_detail
        else -> R.string.guide_first_action_detail
    }
    Text(stringResource(R.string.guide_step, step + 1, GuidanceProgress.COMPLETE),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary)
    LinearProgressIndicator(progress = { (step + 1f) / GuidanceProgress.COMPLETE },
        modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(20.dp))
    Text(stringResource(title), style = MaterialTheme.typography.headlineLarge)
    Text(stringResource(detail), style = MaterialTheme.typography.bodyLarge)
    Spacer(Modifier.height(12.dp))
    Button(onClick = next, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(if (step == GuidanceProgress.COMPLETE - 1)
            R.string.guide_finish else R.string.guide_next))
    }
    if (step > 0) {
        OutlinedButton(onClick = back, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.guide_back))
        }
    }
    if (replaying) {
        TextButton(onClick = exit, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.guide_exit))
        }
    }
}

@Composable
internal fun DiagnosticTip(approved: Boolean, hasSelection: Boolean, hasResults: Boolean,
                           dismiss: () -> Unit) {
    val message = when {
        hasResults -> R.string.tip_results
        approved -> R.string.tip_read
        hasSelection -> R.string.tip_approve
        else -> R.string.tip_select
    }
    Text(stringResource(R.string.tip_heading), style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary)
    Text(stringResource(message), style = MaterialTheme.typography.bodyMedium)
    TextButton(onClick = dismiss) { Text(stringResource(R.string.tip_dismiss)) }
}
