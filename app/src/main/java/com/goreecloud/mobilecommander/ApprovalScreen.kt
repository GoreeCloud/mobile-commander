package com.goreecloud.mobilecommander

import android.app.Activity
import android.os.Build
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.goreecloud.mobilecommander.ChangeRequest.Action
import com.goreecloud.mobilecommander.ChangeRequest.Decision
import java.time.Instant
import java.util.Date

/** Setting up, comparing codes and ending the right to decide changes. */
@Composable
internal fun ApprovalSetupScreen(back: () -> Unit) {
    val approvals = LocalContext.current.remote.approvals
    var noLock by remember { mutableStateOf(false) }
    Page {
        PageTitle(stringResource(R.string.approvals), stringResource(R.string.approvals_detail), back)
        Body {
            if (approvals.setup == Approvals.Setup.OFF) {
                Note(stringResource(R.string.approvals_how), Modifier.padding(top = 8.dp, bottom = 16.dp))
                if (noLock) Text(stringResource(R.string.approvals_no_lock), Modifier.padding(bottom = 16.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
                MainButton(stringResource(R.string.approvals_start)) { noLock = !approvals.begin() }
            } else {
                Group(stringResource(R.string.approvals_code))
                CheckCode(approvals.code().orEmpty())
                Note(stringResource(if (approvals.setup == Approvals.Setup.CONFIRMED) R.string.approvals_confirmed
                    else R.string.approvals_offered), Modifier.padding(top = 12.dp, bottom = 20.dp).semantics { liveRegion = LiveRegionMode.Polite })
                if (approvals.setup == Approvals.Setup.CONFIRMED) {
                    val activity = LocalActivity.current
                    val title = stringResource(R.string.approvals_quick)
                    val once = stringResource(R.string.popup_deny_once)
                    Rule()
                    SwitchRow(Icons.approve, title, approvals.vouched != null) { on ->
                        if (!on) approvals.endDeny() else activity?.let { approvals.beginDeny(it, title, once) {} }
                    }
                    Note(stringResource(R.string.approvals_quick_detail), Modifier.padding(bottom = 20.dp))
                }
                OtherButton(stringResource(R.string.approvals_end)) { approvals.end() }
            }
        }
    }
}

/** One waiting change: what would happen, and the owner's answer. */
@Composable
internal fun ChangeScreen(back: () -> Unit) {
    val approvals = LocalContext.current.remote.approvals
    // Another app must not be able to draw over what is being approved.
    val activity = LocalActivity.current
    DisposableEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) activity?.window?.setHideOverlayWindows(true)
        approvals.runs.watched = { activity?.hasWindowFocus() == true }
        approvals.open()
        onDispose {
            approvals.runs.watched = { false }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) activity?.window?.setHideOverlayWindows(false)
            approvals.close(redrawn = activity?.isChangingConfigurations == true)
        }
    }
    val again = stringResource(R.string.change_again)
    when (val page = approvals.page) {
        is ApprovalPage.Ready -> key(page) { Request(page, approvals.busy, back) { title, decision ->
            activity?.let { approvals.decide(it, title, page, decision) }
        } }
        is ApprovalPage.Merge -> key(page) { MergeScreen(page, approvals.busy, back) { title, decision ->
            activity?.let { approvals.decide(it, title, page, decision) }
        } }
        is ApprovalPage.Command -> key(page) { CommandScreen(page, approvals.busy, back) { title, decision ->
            activity?.let { approvals.decide(it, title, page, decision) }
        } }
        is ApprovalPage.Running -> RunningScreen(page, approvals.busy, back) { title, decision ->
            activity?.let { approvals.decide(it, title, page, decision) }
        }
        is ApprovalPage.Ran -> RanScreen(page, back) { approvals.load() }
        is ApprovalPage.Moved -> MovedScreen(page, approvals.busy, back) { title, decision ->
            activity?.let { approvals.decide(it, title, page, decision) }
        }
        is ApprovalPage.Web -> key(page) { WebScreen(page, approvals.busy, back) { title, decision ->
            activity?.let { approvals.decide(it, title, page, decision) }
        } }
        is ApprovalPage.WebDone -> WebDoneScreen(page, back) { approvals.load() }
        is ApprovalPage.Merged -> MergedScreen(page, back) { approvals.load() }
        is ApprovalPage.NotMerged -> NotMergedScreen(page, back) { approvals.load() }
        ApprovalPage.Loading -> Message(Good, Art.WAITING, stringResource(R.string.change_loading), stringResource(R.string.change_loading_detail), back)
        ApprovalPage.Empty -> Message(Good, Art.ANSWERED, stringResource(R.string.change_none), stringResource(R.string.change_none_detail), back)
        is ApprovalPage.Unreachable -> Message(NeedsYou, Art.LOST, stringResource(R.string.change_unreachable),
            stringResource(if (page.computer) R.string.change_unreachable_computer else R.string.change_unreachable_hub), back, again) { approvals.load() }
        is ApprovalPage.Unsafe -> Message(NeedsYou, Art.BLOCKED, stringResource(R.string.change_unsafe),
            stringResource(if (page.altered) R.string.change_unsafe_altered else R.string.change_unsafe_unknown), back)
        is ApprovalPage.Refused -> Message(NeedsYou, Art.LOST, stringResource(R.string.change_refused), page.reason, back, again) { approvals.load() }
        is ApprovalPage.Unsure -> Message(NeedsYou, Art.LOST, stringResource(R.string.change_unsure),
            stringResource(R.string.change_unsure_detail, visible(page.name)), back, again) { approvals.load() }
        ApprovalPage.KeyLost -> Message(NeedsYou, Art.BLOCKED, stringResource(R.string.change_key_lost), stringResource(R.string.change_key_lost_detail), back)
        is ApprovalPage.Done -> {
            val allowed = page.decision == Decision.APPLY
            Message(Good, if (allowed) Art.ANSWERED else Art.REFUSED,
                stringResource(if (allowed) R.string.change_done else R.string.change_not_done),
                stringResource(if (allowed) R.string.change_done_detail else when (page.kind) {
                    ApprovalPage.Kind.CHANGE -> R.string.change_not_done_detail
                    ApprovalPage.Kind.MERGE -> R.string.merge_not_done_detail
                    ApprovalPage.Kind.COMMAND -> R.string.command_not_done_detail
                }, visible(page.name)), back,
                if (page.more) stringResource(R.string.change_next) else null) { approvals.load() }
        }
    }
}

@Composable
private fun Message(colors: StateColors, art: Art, title: String, detail: String, back: () -> Unit, action: String? = null, onAction: () -> Unit = {}) = Page {
    StateField(colors, art, title, detail, action = action, onAction = onAction)
    Body { OtherButton(stringResource(R.string.change_close), Modifier.padding(top = 20.dp), back) }
}

internal fun question(action: Action) = when (action) {
    Action.EDIT -> R.string.change_ask_edit
    Action.CREATE -> R.string.change_ask_create
    Action.CREATE_FOLDER -> R.string.change_ask_folder
    Action.MOVE -> R.string.change_ask_move
    Action.REMOVE -> R.string.change_ask_remove
}

/** The colored top of a page with something to decide: when it was asked, the question, and who asks. */
@Composable
internal fun AskField(asked: Instant, title: String, detail: String, arrows: Boolean = false) {
    val context = LocalContext.current
    val time = DateFormat.getTimeFormat(context).format(Date.from(asked))
    StatusIcons(NeedsYou.ground)
    Column(Modifier.fillMaxWidth().background(NeedsYou.ground).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
        .statusBarsPadding().padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 20.dp)) {
        Text(if (DateUtils.isToday(asked.toEpochMilli())) stringResource(R.string.change_asked_today, time)
            else stringResource(R.string.change_asked_at, DateFormat.getMediumDateFormat(context).format(Date.from(asked)), time),
            color = NeedsYou.text, style = MaterialTheme.typography.titleMedium)
        Row(Modifier.padding(top = 8.dp)) {
            Text(title, Modifier.weight(1f).semantics { heading() }, color = NeedsYou.text, style = MaterialTheme.typography.displaySmallEmphasized)
            if (arrows && !largeText) Arrows(Modifier.padding(start = 8.dp))
        }
        Text(detail, Modifier.padding(top = 6.dp), color = NeedsYou.soft, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Request(page: ApprovalPage.Ready, busy: Boolean, back: () -> Unit, decide: (String, Decision) -> Unit) {
    val request = page.request
    val context = LocalContext.current
    var sure by remember { mutableStateOf(false) }
    val title = stringResource(question(request.action))
    val refuse = stringResource(R.string.change_refuse_title)
    Page {
        AskField(request.asked, title, stringResource(R.string.change_who, visible(request.client), page.device))
        Body {
            Text(visible(request.name), Modifier.padding(top = 18.dp).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            Note(visible(listOf(request.grant, request.place).filter(String::isNotEmpty).joinToString("/")).replace("/", " / "))
            request.to?.let {
                Group(stringResource(R.string.change_moves_to))
                Text(visible(it).replace("/", " / "), style = MaterialTheme.typography.bodyLarge)
            }
            if (request.program) Warning(stringResource(R.string.change_program))
            if (request.action == Action.REMOVE) Warning(stringResource(if (request.folder) R.string.change_removes_folder else R.string.change_removes_file))
        }
        when (val content = page.content) {
            is ApprovalPage.Content.Text -> Lines(content.difference)
            is ApprovalPage.Content.NotText -> Body { Warning(content.before?.let { stringResource(R.string.change_not_text_edit, Formatter.formatFileSize(context, it.toLong()), Formatter.formatFileSize(context, content.after.toLong())) }
                ?: stringResource(R.string.change_not_text_new, Formatter.formatFileSize(context, content.after.toLong()))) }
            ApprovalPage.Content.TooLarge -> Body { Warning(stringResource(R.string.change_too_large)) }
            ApprovalPage.Content.None -> Unit
        }
        Body {
            Note(stringResource(when (page.content) {
                is ApprovalPage.Content.Text -> R.string.change_checked
                else -> R.string.change_undo
            }), Modifier.padding(top = 14.dp, bottom = 16.dp))
            if (page.more > 0) Note(pluralStringResource(R.plurals.change_more, page.more, page.more), Modifier.padding(bottom = 16.dp))
            val twice = request.askTwice || page.content is ApprovalPage.Content.NotText
            if (page.content !is ApprovalPage.Content.TooLarge) {
                if (twice && !sure) MainButton(stringResource(R.string.change_allow_first), Modifier.padding(bottom = 12.dp), !busy) { sure = true }
                else MainButton(stringResource(if (twice) R.string.change_allow_sure else R.string.change_allow), Modifier.padding(bottom = 12.dp), !busy) {
                    decide(title, Decision.APPLY)
                }
            }
            OtherButton(stringResource(R.string.change_refuse), Modifier.padding(bottom = 12.dp)) { if (!busy) decide(refuse, Decision.DISCARD) }
            TextButton(back, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.change_later)) }
        }
    }
}

@Composable
private fun Warning(text: String) = Text(text, Modifier.padding(top = 14.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)

/** Added and removed. The signs beside them say the same. */
@Composable
internal fun lineColors() = if (isSystemInDarkTheme()) Color(0xFF9BD9B9) to Color(0xFFFFB4A3) else Color(0xFF175A3D) to Color(0xFFA3331C)

/** Long lines wrap, so nothing can hide beyond the edge of the screen. Signs say the same as the colors. [glued] keeps the sign
 * beside a long value that has no blank to break at. */
@Composable
internal fun Lines(difference: Difference, top: Int = 14, glued: Boolean = false) {
    val dark = isSystemInDarkTheme()
    val (plus, minus) = lineColors()
    val type = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
    val noBreak = stringResource(R.string.change_no_line_break)
    Column(Modifier.fillMaxWidth().padding(top = top.dp)) {
        difference.lines.forEach { line ->
            val (sign, ground, color) = when (line.kind) {
                Difference.Kind.ADDED -> Triple("+ ", if (dark) Color(0xFF12332A) else Color(0xFFD9EFE3), plus)
                Difference.Kind.REMOVED -> Triple("- ", if (dark) Color(0xFF3B1D17) else Color(0xFFF9E1DB), minus)
                else -> Triple("  ", Color.Transparent, MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val said = ApprovalPopup.said(LocalContext.current, line, if (glued) sign.replace(' ', '\u00a0') else sign)
            Column(Modifier.fillMaxWidth().background(ground).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .padding(horizontal = 24.dp, vertical = 3.dp)) {
                Text(said, style = if (line.kind == Difference.Kind.SKIPPED) MaterialTheme.typography.bodySmall else type, color = color)
                if (line.open) Text(noBreak, style = MaterialTheme.typography.bodySmall, color = color)
            }
        }
    }
}
