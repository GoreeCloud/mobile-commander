package com.goreecloud.mobilecommander

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.goreecloud.mobilecommander.ChangeRequest.Decision
import com.goreecloud.mobilecommander.DnsRequest.Action
import com.goreecloud.mobilecommander.DnsRequest.Care
import java.time.Instant
import java.util.Date

/** One change to the domain or the website that waits for the owner. The drawings were approved on December 27, 2026. */
@Composable
internal fun WebScreen(page: ApprovalPage.Web, busy: Boolean, back: () -> Unit, decide: (String, Decision) -> Unit) = Page {
    val request = page.request
    val client = visible(request.client)
    val refuse = stringResource(R.string.change_refuse_title)
    var sure by remember { mutableStateOf(false) }
    val ready = page.approvable
    AskField(request.asked, if (ready) webQuestion(request) else stringResource(R.string.merge_not_ready),
        if (ready) webAsk(request, client) else stringResource(R.string.web_not_ready_detail, client))
    Body { WebWhat(request) }
    if (!ready) Body { page.now.problems.forEach { Warned(it) } }
    when (request) {
        is DnsRequest -> Record(request, ready)
        is SiteRequest -> if (ready) Versions(request)
    }
    Body {
        if (page.more > 0) Note(pluralStringResource(R.plurals.change_more, page.more, page.more), Modifier.padding(top = 14.dp))
        Spacer(Modifier.height(20.dp))
        if (ready) {
            val prompt = webPrompt(request)
            val twice = (request as? DnsRequest)?.careful?.isNotEmpty() == true
            if (twice && !sure) MainButton(stringResource(R.string.change_allow_first), Modifier.padding(bottom = 12.dp), !busy) { sure = true }
            else MainButton(stringResource(if (twice) R.string.change_allow_sure else when (request) {
                is SiteRequest -> R.string.web_allow_back
                is DnsRequest -> if (request.action == Action.ADD) R.string.web_allow_add else R.string.web_allow_change
            }), Modifier.padding(bottom = 12.dp), !busy) { decide(prompt, Decision.APPLY) }
        }
        OtherButton(stringResource(R.string.change_refuse), Modifier.padding(bottom = 12.dp)) { if (!busy) decide(refuse, Decision.DISCARD) }
        TextButton(back, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.change_later)) }
    }
}

@Composable
internal fun webQuestion(request: WebRequest) = stringResource(when (request) {
    is SiteRequest -> R.string.web_ask_back
    is DnsRequest -> when (request.action) {
        Action.ADD -> R.string.web_ask_add
        Action.REMOVE -> R.string.web_ask_remove
        Action.CHANGE -> if (request.leads) R.string.web_ask_address else R.string.web_ask_change
    }
})

@Composable
private fun webAsk(request: WebRequest, client: String) = when (request) {
    is SiteRequest -> stringResource(R.string.web_who_back, client)
    is DnsRequest -> when (request.action) {
        Action.ADD -> stringResource(R.string.web_who_add, client, visible(request.domain))
        Action.REMOVE -> stringResource(R.string.web_who_remove, client, visible(request.domain))
        Action.CHANGE -> if (request.leads) stringResource(R.string.web_who_address, client, visible(request.name))
            else stringResource(R.string.web_who_change, client, visible(request.domain))
    }
}

@Composable
private fun webPrompt(request: WebRequest) = when (request) {
    is SiteRequest -> stringResource(R.string.web_prompt_back)
    is DnsRequest -> stringResource(when (request.action) {
        Action.ADD -> R.string.web_prompt_add
        Action.CHANGE -> R.string.web_prompt_change
        Action.REMOVE -> R.string.web_prompt_remove
    }, visible(request.name))
}

/** Names what it is about, the same way on every page. */
@Composable
internal fun WebWhat(request: WebRequest) {
    Text(visible(request.name), Modifier.padding(top = 18.dp).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
    Note(when (request) {
        is SiteRequest -> stringResource(R.string.web_where_site, visible(request.site))
        is DnsRequest -> stringResource(R.string.web_where_record, stringResource(when (request.type) {
            "A", "AAAA" -> R.string.web_type_address
            "ALIAS", "CNAME" -> R.string.web_type_alias
            "MX" -> R.string.web_type_mail
            "SRV" -> R.string.web_type_service
            "CAA" -> R.string.web_type_certificates
            else -> R.string.web_type_text
        }), request.type)
    })
}

@Composable
private fun Record(request: DnsRequest, ready: Boolean) {
    val before = request.before
    val after = request.after
    // How long others remember it is part of the band only if it changes.
    val times = before != null && after != null && before.ttl != after.ttl
    before?.let { Value(if (after == null) R.string.web_goes else R.string.web_now, it, times, Difference.Kind.REMOVED) }
    after?.let { Value(R.string.web_new, it, times, Difference.Kind.ADDED) }
    if (ready) Body {
        // Mail says more than the two that often come with it.
        val careful = request.careful.filterNot { it == Care.REMOVE && request.careful.size > 1 || it == Care.MAIN && Care.MAIL in request.careful }
        careful.forEach { Warned(stringResource(when (it) {
            Care.REMOVE -> R.string.web_care_remove
            Care.MAIL -> if (request.action == Action.REMOVE && request.type == "MX") R.string.web_care_mail_remove else R.string.web_care_mail
            Care.MAIN -> R.string.web_care_main
            Care.MANY -> R.string.web_care_many
            Care.CERTIFICATES -> R.string.web_care_certificates
            Care.LISTED -> R.string.web_care_listed
        })) }
        Spacer(Modifier.height(16.dp))
        Rule()
        fun minutes(setting: DnsRequest.Setting?) = ((setting?.ttl ?: 0) + 59) / 60
        val notes = listOfNotNull(
            if (before != null && after != null) minutes(before).let { pluralStringResource(R.plurals.web_takes, it, it) } else null,
            if (before == null) minutes(after).let { pluralStringResource(R.plurals.web_keeps, it, it) } else null,
            if (request.type == "TXT" && after != null) stringResource(R.string.web_text) else null,
            pluralStringResource(R.plurals.web_saved, request.records, request.records))
        Note(notes.joinToString(" "), Modifier.padding(top = 14.dp))
    }
}

@Composable
private fun Value(label: Int, setting: DnsRequest.Setting, times: Boolean, kind: Difference.Kind) {
    Body { Note(stringResource(label), Modifier.padding(top = 16.dp)) }
    val value = setting.priority?.let { stringResource(R.string.web_priority, setting.value, it) } ?: setting.value
    val lines = listOfNotNull(value, if (times) pluralStringResource(R.plurals.web_remembered, setting.ttl, setting.ttl) else null)
    Lines(Difference(lines.map { Difference.Line(kind, it) }, 0, 0), top = 6, glued = true)
}

@Composable
private fun Versions(request: SiteRequest) = Body {
    Version(R.string.web_live, request.live)
    Rule()
    Version(R.string.web_back_to, request.back)
    Rule()
    LookRow(R.string.web_look, request.look)
    Rule()
    Note(stringResource(R.string.web_back_note), Modifier.padding(top = 14.dp))
}

@Composable
private fun Version(label: Int, version: SiteRequest.Version) = Column(Modifier.fillMaxWidth().padding(vertical = 12.dp).semantics(mergeDescendants = true) {}) {
    Note(stringResource(label))
    Text(webTime(LocalContext.current, version.made), Modifier.padding(top = 2.dp), style = MaterialTheme.typography.titleMedium)
    val about = version.title.ifBlank { version.commit?.take(7).orEmpty() }
    if (about.isNotEmpty()) Text(visible(about), style = MaterialTheme.typography.bodyLarge)
}

/** Opens the finished version in the browser. The address was checked when the request was read. */
@Composable
internal fun LookRow(label: Int, address: String) {
    val context = LocalContext.current
    var failed by remember { mutableStateOf(false) }
    LinkRow(Icons.web, stringResource(label), if (failed) stringResource(R.string.web_no_browser) else null, leaves = true) {
        failed = !open(context, address)
    }
}

private fun open(context: Context, address: String) = WebRequest.isLook(address) && try {
    context.startActivity(Intent(Intent.ACTION_VIEW, address.toUri()))
    true
} catch (_: ActivityNotFoundException) { false }

private fun webTime(context: Context, at: Instant): String = DateUtils.formatDateTime(context, at.toEpochMilli(),
    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)

// ---- What became of it ----

@Composable
internal fun WebDoneScreen(page: ApprovalPage.WebDone, back: () -> Unit, next: () -> Unit) = Page {
    val context = LocalContext.current
    val request = page.request
    val name = visible(request.name)
    val time = { millis: Long -> DateFormat.getTimeFormat(context).format(Date(millis)) }
    val title = stringResource(when (request) {
        is SiteRequest -> R.string.web_done_back
        is DnsRequest -> when (request.action) {
            Action.ADD -> R.string.web_done_add
            Action.CHANGE -> R.string.web_done_change
            Action.REMOVE -> R.string.web_done_remove
        }
    })
    val detail = when (page.checked) {
        false -> stringResource(R.string.web_done_other)
        null -> stringResource(if (request is SiteRequest) R.string.web_done_later_site else R.string.web_done_later)
        true -> when (request) {
            is SiteRequest -> stringResource(R.string.web_done_back_detail, name, webTime(context, request.back.made))
            is DnsRequest -> stringResource(when (request.action) {
                Action.ADD -> R.string.web_done_add_detail
                Action.REMOVE -> R.string.web_done_remove_detail
                Action.CHANGE -> if (request.leads) R.string.web_done_address_detail else R.string.web_done_change_detail
            }, name)
        }
    }
    StateField(if (page.checked == true) Good else NeedsYou, Art.ANSWERED, title, detail,
        action = if (page.more) stringResource(R.string.change_next) else null, onAction = next)
    Body {
        Spacer(Modifier.height(12.dp))
        when (request) {
            is SiteRequest -> {
                Fact(R.string.web_fact_site, visible(request.site))
                Rule()
                Fact(R.string.web_fact_version, webTime(context, request.back.made))
            }
            is DnsRequest -> {
                Fact(R.string.web_fact_name, name)
                request.after?.let {
                    Rule()
                    Fact(if (request.address) R.string.web_fact_address else R.string.web_fact_value, visible(it.value))
                }
                request.before?.let {
                    Rule()
                    Fact(R.string.web_fact_by, time(page.atMillis + it.ttl * 1000L))
                }
            }
        }
        Rule()
        Fact(R.string.web_fact_changed, time(page.atMillis))
        OtherButton(stringResource(R.string.change_close), Modifier.padding(top = 20.dp), back)
    }
}
