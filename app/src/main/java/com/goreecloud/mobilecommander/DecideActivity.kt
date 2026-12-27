package com.goreecloud.mobilecommander

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.goreecloud.mobilecommander.ChangeRequest.Decision

/**
 * What appears over the app in use after a tap on the popup: the exact change, and Android's own prompt.
 * It decides nothing without that prompt, and closes as soon as there is an answer.
 */
class DecideActivity : ComponentActivity() {
    private var ready: Answerable? = null
    private var asked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) window.setHideOverlayWindows(true)
        ScreenPrivacy(this, getSharedPreferences("screen_privacy_v1", MODE_PRIVATE))
        WindowCompat.enableEdgeToEdge(window)
        window.isNavigationBarContrastEnforced = false
        val request = remote.approvals.popup.claim(intent.getStringExtra(ApprovalPopup.TOKEN))
        ready = request
        if (request == null) return leave(open = true) // the popup was out of date, so show what waits now
        setContent { CommanderTheme {
            if (request is ApprovalPage.Ready) Sheet(request, stringResource(question(request.request.action)))
            else (request.request as? CommandRequest)?.let { CommandSheet(it, running = request is ApprovalPage.Running) }
        } }
    }

    /** Android shows its prompt only for the app in front. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) ask()
    }

    internal fun ask() {
        val request = ready ?: return
        if (asked) return
        asked = true
        val approvals = remote.approvals
        val yes = intent.action == ApprovalPopup.APPROVE
        val once = !yes && request.denyKeys
        val title = getString(when {
            request is ApprovalPage.Ready -> if (yes) prompt(request.request.action) else R.string.change_refuse_title
            yes -> R.string.command_prompt
            else -> if (request is ApprovalPage.Running) R.string.command_stop_title else R.string.command_refuse_title
        })
        approvals.answer(this, request, if (yes) Decision.APPLY else Decision.DISCARD, title,
            if (once) getString(R.string.popup_deny_once) else visible(request.request.name)) { reply ->
            when (reply) {
                is Approvals.Reply.Signed -> approvals.popup.send(request, reply)
                Approvals.Reply.Lost -> approvals.popup.say(getString(R.string.change_key_lost), getString(R.string.change_key_lost_detail), R.drawable.popup_careful)
                Approvals.Reply.Cancelled -> Unit // the popup stays, so nothing is lost
            }
            leave(open = false)
        }
    }

    private fun leave(open: Boolean) {
        if (open) startActivity(Intent(this, MainActivity::class.java).setAction(MainActivity.OPEN_CHANGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }

    private fun prompt(action: ChangeRequest.Action) = when (action) {
        ChangeRequest.Action.EDIT -> R.string.popup_approve_edit
        ChangeRequest.Action.MOVE -> R.string.popup_approve_move
        else -> R.string.popup_approve_new
    }
}

@Composable
private fun Sheet(page: ApprovalPage.Ready, title: String) {
    val request = page.request
    Sheet(title, stringResource(R.string.change_who, visible(request.client), page.device)) {
        Body {
            Text(visible(request.name), Modifier.padding(top = 16.dp).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            Note(visible(listOf(request.grant, request.place).filter(String::isNotEmpty).joinToString("/")).replace("/", " / "))
            request.to?.let {
                Group(stringResource(R.string.change_moves_to))
                Text(visible(it).replace("/", " / "), style = MaterialTheme.typography.bodyLarge)
            }
        }
        (page.content as? ApprovalPage.Content.Text)?.let { Lines(it.difference) }
    }
}

@Composable
private fun CommandSheet(request: CommandRequest, running: Boolean) =
    Sheet(stringResource(if (running) R.string.command_stop_ask else R.string.command_ask),
        stringResource(R.string.command_who, visible(request.client), visible(request.device))) {
        Body {
            Text(visible(request.title), Modifier.padding(top = 16.dp).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            Note(visible(request.place), Modifier.padding(bottom = 12.dp))
        }
        CommandLine(request)
        if (!running) Body { Note(stringResource(R.string.command_sheet_note, visible(request.can), visible(request.undo)), Modifier.padding(top = 12.dp)) }
    }

/** The popup, grown into the page it stands for. Android's prompt covers the lower part. */
@Composable
private fun Sheet(title: String, detail: String, content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)), Alignment.TopCenter) {
        val most = maxHeight * 0.6f
        Surface(Modifier.widthIn(max = 600.dp).fillMaxWidth(), RoundedCornerShape(bottomStart = 36.dp, bottomEnd = 36.dp),
            MaterialTheme.colorScheme.background, shadowElevation = 12.dp) {
            Column(Modifier.heightIn(max = most).verticalScroll(rememberScrollState())) {
                StatusIcons(NeedsYou.ground)
                Row(Modifier.fillMaxWidth().background(NeedsYou.ground).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .statusBarsPadding().padding(start = 24.dp, end = 18.dp, top = 20.dp, bottom = 20.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(title, Modifier.semantics { heading() }, color = NeedsYou.text,
                            style = if (largeText) MaterialTheme.typography.headlineMediumEmphasized else MaterialTheme.typography.displaySmallEmphasized)
                        Text(detail, Modifier.padding(top = 8.dp),
                            color = NeedsYou.soft, style = MaterialTheme.typography.bodyLarge)
                    }
                    if (!largeText) Arrows(Modifier.padding(start = 8.dp, top = 6.dp))
                }
                content()
                Spacer(Modifier.height(22.dp))
            }
        }
    }
}

/** The arrows of the icon: a request on its way to the owner. */
@Composable
internal fun Arrows(modifier: Modifier) = Canvas(modifier.size(108.dp, 48.dp)) {
    val u = size.width / 132f
    listOf(10f to NeedsYou.trail, 50f to NeedsYou.trail, 90f to NeedsYou.arrow).forEach { (x, color) ->
        drawPath(Path().apply { moveTo(x * u, 6 * u); lineTo((x + 22) * u, 28 * u); lineTo(x * u, 50 * u) }, color,
            style = Stroke(12 * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
