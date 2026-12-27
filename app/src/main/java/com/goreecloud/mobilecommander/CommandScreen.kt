package com.goreecloud.mobilecommander

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import com.goreecloud.mobilecommander.ChangeRequest.Decision
import java.util.Date

/** One command that waits for the owner, while it runs, and how it went. The drawings were approved on December 25, 2026. */
@Composable
internal fun CommandScreen(page: ApprovalPage.Command, busy: Boolean, back: () -> Unit, decide: (String, Decision) -> Unit) {
    val request = page.request
    val run = stringResource(R.string.command_prompt)
    val refuse = stringResource(R.string.command_refuse_title)
    var sure by remember { mutableStateOf(false) }
    Page {
        AskField(request.asked, stringResource(R.string.command_ask), stringResource(R.string.command_who, visible(request.client), visible(request.device)), arrows = true)
        Body { Text(visible(request.title), Modifier.padding(top = 18.dp, bottom = 14.dp).semantics { heading() }, style = MaterialTheme.typography.headlineSmall) }
        CommandLine(request)
        Body {
            Spacer(Modifier.height(6.dp))
            Fact(Icons.folder, stringResource(R.string.command_starts_in), visible(request.place))
            Rule()
            Fact(Icons.web, stringResource(R.string.command_can), visible(request.can))
            Rule()
            request.affects?.let {
                Fact(Icons.storage, stringResource(R.string.command_affects), visible(it))
                Rule()
            }
            Fact(Icons.undo, stringResource(R.string.command_undo), visible(request.undo))
            Rule()
            Fact(Icons.say, stringResource(R.string.command_reason, visible(request.client)), visible(request.reason))
            if (request.care) Warned(stringResource(R.string.command_care))
            if (page.more > 0) Note(androidx.compose.ui.res.pluralStringResource(R.plurals.change_more, page.more, page.more), Modifier.padding(top = 14.dp))
            Spacer(Modifier.height(20.dp))
            val no = stringResource(if (request.care) R.string.change_refuse else R.string.popup_deny)
            val yes = stringResource(if (!request.care) R.string.change_allow else if (sure) R.string.change_allow_sure else R.string.change_allow_first)
            val deny = { if (!busy) decide(refuse, Decision.DISCARD) }
            val approve = { if (request.care && !sure) sure = true else decide(run, Decision.APPLY) }
            if (largeText) {
                MainButton(yes, Modifier.padding(bottom = 12.dp), !busy, approve)
                OtherButton(no, onClick = deny)
            } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OtherButton(no, Modifier.weight(1f), deny)
                MainButton(yes, Modifier.weight(1f), !busy, approve)
            }
            TextButton(back, Modifier.padding(top = 8.dp).fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.change_later)) }
        }
    }
}

/** The exact command. Long ones wrap, so nothing can hide beyond the edge of the screen. */
@Composable
internal fun CommandLine(request: CommandRequest) = Band(request.line, MaterialTheme.typography.bodyLarge)

@Composable
private fun Band(text: String, style: androidx.compose.ui.text.TextStyle) = Text(text, Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)
    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).padding(horizontal = 24.dp, vertical = 14.dp),
    style = style.copy(fontFamily = FontFamily.Monospace, lineBreak = LineBreak.Simple), color = MaterialTheme.colorScheme.onSurface)

@Composable
private fun Fact(icon: ImageVector, label: String, value: String) = Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).semantics(mergeDescendants = true) {}) {
    Icon(icon, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.width(14.dp))
    Column(Modifier.weight(1f)) {
        Note(label)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
internal fun RunningScreen(page: ApprovalPage.Running, busy: Boolean, back: () -> Unit, decide: (String, Decision) -> Unit) = Page {
    val stop = stringResource(R.string.command_stop_title)
    val time = DateFormat.getTimeFormat(LocalContext.current).format(Date(page.sinceMillis))
    StateField(Good, Art.WAITING, stringResource(if (page.stopping) R.string.command_stopping else R.string.command_running),
        stringResource(R.string.command_running_since, visible(page.request.title), time),
        action = if (page.stopping) null else stringResource(R.string.command_stop), enabled = !busy) { decide(stop, Decision.DISCARD) }
    CommandLine(page.request)
    Body {
        Note(stringResource(R.string.command_running_leave), Modifier.padding(top = 14.dp))
        OtherButton(stringResource(R.string.change_close), Modifier.padding(top = 20.dp), back)
    }
}

@Composable
internal fun RanScreen(page: ApprovalPage.Ran, back: () -> Unit, next: () -> Unit) = Page {
    val context = LocalContext.current
    val good = page.outcome.worked
    StateField(if (good) Good else NeedsYou, if (good) Art.ANSWERED else Art.FAILED, ranTitle(context, page.outcome), ranDetail(context, page),
        action = if (page.more) stringResource(R.string.change_next) else null, onAction = next)
    val ending = page.outcome.ending.trimEnd('\n')
    Body {
        Group(stringResource(if (ending.isBlank()) R.string.command_said_nothing else R.string.command_said))
        if (page.outcome.cut) Note(stringResource(R.string.command_said_more))
        Spacer(Modifier.height(8.dp))
    }
    if (ending.isNotBlank()) Band(ending.split('\n').joinToString("\n", transform = ::visible), MaterialTheme.typography.bodyMedium)
    Body {
        Note(if (good) stringResource(R.string.command_said_too, visible(page.request.client)) else stringResource(R.string.command_not_again), Modifier.padding(top = 14.dp))
        OtherButton(stringResource(R.string.change_close), Modifier.padding(top = 20.dp), back)
    }
}

internal fun ranTitle(context: Context, outcome: CommandOutcome): String = context.getString(when (outcome.state) {
    "finished" -> if (outcome.worked) R.string.command_worked else R.string.command_failed
    "stopped" -> R.string.command_stopped
    "time_limit" -> R.string.command_time_limit
    "access_ended" -> R.string.command_access_ended
    "unknown" -> R.string.command_unknown
    else -> R.string.command_failed
})

internal fun ranDetail(context: Context, page: ApprovalPage.Ran): String {
    val title = visible(page.request.title)
    val seconds = page.outcome.seconds ?: 0
    fun after(text: Int) = context.resources.getQuantityString(text, seconds, title, seconds)
    return page.outcome.note?.let { "$title. ${visible(it)}" } ?: when {
        page.outcome.worked -> after(R.plurals.command_worked_detail)
        page.outcome.state == "finished" -> context.getString(R.string.command_failed_detail, title, page.outcome.exitCode ?: -1)
        page.outcome.state == "unknown" -> context.getString(R.string.command_unknown_detail, title)
        else -> after(R.plurals.command_ended_detail)
    }
}
