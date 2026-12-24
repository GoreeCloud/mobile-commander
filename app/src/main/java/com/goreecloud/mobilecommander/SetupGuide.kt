package com.goreecloud.mobilecommander

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Three short steps that explain the app. They grant nothing. */
@Composable
internal fun SetupGuide(step: Int, replaying: Boolean, next: () -> Unit, back: () -> Unit, exit: () -> Unit) {
    require(step in 0 until GuidanceProgress.COMPLETE)
    val last = step == GuidanceProgress.COMPLETE - 1
    Page {
        when (step) {
            0 -> StateField(Good, Art.ANSWERED, stringResource(R.string.guide_welcome), stringResource(R.string.guide_welcome_detail), tall = true)
            1 -> StateField(Quiet, Art.RESTING, stringResource(R.string.guide_privacy), stringResource(R.string.guide_privacy_detail), tall = true)
            else -> StateField(NeedsYou, Art.WAITING, stringResource(R.string.guide_places), stringResource(R.string.guide_places_detail), tall = true)
        }
        Body {
            val progress = stringResource(R.string.guide_step, step + 1, GuidanceProgress.COMPLETE)
            Row(Modifier.padding(top = 28.dp, bottom = 24.dp).semantics { contentDescription = progress },
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(GuidanceProgress.COMPLETE) { n ->
                    Box(Modifier.size(width = if (n == step) 32.dp else 8.dp, height = 8.dp).clip(CircleShape)
                        .background(if (n <= step) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant))
                }
            }
            MainButton(stringResource(if (last) R.string.guide_finish else R.string.guide_next), onClick = next)
            if (step > 0) OtherButton(stringResource(R.string.go_back), Modifier.padding(top = 12.dp), back)
            if (replaying) TextButton(exit, Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp)) {
                Text(stringResource(R.string.guide_exit), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}
