package com.goreecloud.mobilecommander

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.goreecloud.mobilecommander.ChangeRequest.Decision
import com.goreecloud.mobilecommander.MergeTest.State
import java.util.Date

/** One pull request that waits for the owner, its tests, its files, and one file. The drawings were approved on December 25, 2026. */
@Composable
internal fun MergeScreen(page: ApprovalPage.Merge, busy: Boolean, back: () -> Unit, decide: (String, Decision) -> Unit) {
    // Where the owner is: "" is the request, "tests", "files", "files/3" or, straight from the request, "/3".
    var at by rememberSaveable { mutableStateOf("") }
    var sure by remember { mutableStateOf(false) }
    val opened = remember { mutableStateListOf<MergeFile.Group>() }
    val up = { at = if (at.startsWith("files/")) "files" else "" }
    BackHandler(at.isNotEmpty()) { up() }
    val file = page.files.getOrNull(at.substringAfter('/', "").toIntOrNull() ?: -1)
    key(at) {
        when {
            at == "tests" -> TestsPage(page, up)
            at == "files" -> FilesPage(page, opened, up) { at = "files/${page.files.indexOf(it)}" }
            file != null -> FilePage(file, up)
            else -> Asked(page, busy, sure, { sure = true }, { at = it }, back, decide)
        }
    }
}

@Composable
private fun What(request: MergeRequest) {
    Text(visible(request.title), Modifier.padding(top = 18.dp).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
    Note(stringResource(R.string.merge_where, visible(request.project), request.pull))
}

@Composable
private fun Asked(page: ApprovalPage.Merge, busy: Boolean, sure: Boolean, first: () -> Unit, open: (String) -> Unit, back: () -> Unit, decide: (String, Decision) -> Unit) {
    val request = page.request
    val client = visible(request.client)
    val prompt = stringResource(R.string.merge_prompt, visible(request.name))
    val refuse = stringResource(R.string.merge_refuse_title)
    val ready = page.approvable
    val twice = page.guard || page.unseen
    Page {
        val into = if (request.branch == "main") stringResource(R.string.merge_who, client)
            else stringResource(R.string.merge_who_branch, client, visible(request.branch))
        AskField(request.asked, stringResource(if (ready) R.string.merge_ask else R.string.merge_not_ready),
            if (!ready) stringResource(R.string.merge_not_ready_detail, client)
            else if (request.public) "$into ${stringResource(R.string.merge_public)}" else into)
        Body {
            What(request)
            if (!ready) NotReady(page, client) else {
                request.site?.let { Row(Modifier.padding(top = 14.dp)) {
                    Icon(Icons.web, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.merge_publishes, visible(it.address)), style = MaterialTheme.typography.titleMedium)
                } }
                if (page.guard) Warned(stringResource(R.string.merge_guard))
                if (page.unseen) Warned(stringResource(R.string.merge_unseen))
                Spacer(Modifier.height(8.dp))
                val careful = page.files.withIndex().filter { (_, file) -> file.guard || file.unseen }
                careful.take(MOST_CAREFUL).forEach { (n, file) ->
                    LinkRow(Icons.careful, visible(file.name), stringResource(if (file.unseen) R.string.merge_cannot_show else R.string.merge_look),
                        tint = MaterialTheme.colorScheme.error) { open("/$n") }
                    Rule()
                }
                request.site?.let {
                    LookRow(R.string.merge_see, it.look)
                    Rule()
                }
                LinkRow(Icons.passed, stringResource(R.string.merge_tests), summary(page.tests)) { open("tests") }
                Rule()
                LinkRow(Icons.file, stringResource(R.string.merge_files), pluralStringResource(R.plurals.merge_files_count, page.files.size, page.files.size)) { open("files") }
                Rule()
                Note(stringResource(R.string.merge_exact), Modifier.padding(top = 14.dp))
            }
            if (page.more > 0) Note(pluralStringResource(R.plurals.change_more, page.more, page.more), Modifier.padding(top = 14.dp))
            Spacer(Modifier.height(20.dp))
            if (ready) {
                if (twice && !sure) MainButton(stringResource(R.string.change_allow_first), Modifier.padding(bottom = 12.dp), !busy, first)
                else MainButton(stringResource(if (twice) R.string.change_allow_sure else if (request.site != null) R.string.merge_allow_publish else R.string.merge_allow), Modifier.padding(bottom = 12.dp), !busy) {
                    decide(prompt, Decision.APPLY)
                }
            }
            OtherButton(stringResource(R.string.change_refuse), Modifier.padding(bottom = 12.dp)) { if (!busy) decide(refuse, Decision.DISCARD) }
            TextButton(back, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.change_later)) }
        }
    }
}

@Composable
private fun NotReady(page: ApprovalPage.Merge, client: String) {
    // What GitHub says now, or what the request says if GitHub no longer names the test.
    val tests = (page.now.tests + page.tests.filter { old -> page.now.tests.none { it.name == old.name } }).sortedBy { it.good }
    val bad = tests.filterNot { it.good }
    // Each reason about a test is already said by its row.
    page.now.problems.filter { reason -> bad.none { visible(it.name) in reason } }.forEach { Warned(it) }
    Spacer(Modifier.height(8.dp))
    tests.forEachIndexed { n, test ->
        if (n > 0) Rule()
        TestRow(page.request, test, timed = false)
    }
    Rule()
    Note(stringResource(R.string.merge_not_ready_next, client), Modifier.padding(top = 14.dp))
}

@Composable
internal fun Warned(text: String) = Row(Modifier.padding(top = 14.dp)) {
    Icon(Icons.careful, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.error)
    Spacer(Modifier.width(12.dp))
    Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
}

@Composable
private fun summary(tests: List<MergeTest>): String {
    val passed = tests.count { it.state == State.PASSED }
    return if (passed == tests.size) pluralStringResource(R.plurals.merge_all_passed, passed, passed)
    else pluralStringResource(R.plurals.merge_some_passed, passed, passed, tests.size - passed)
}

@Composable
private fun TestsPage(page: ApprovalPage.Merge, up: () -> Unit) = Page {
    val tests = page.tests.sortedBy { !it.required }
    val needed = tests.count { it.required }
    val about = pluralStringResource(R.plurals.merge_needed, needed, needed)
    PageTitle(summary(tests), if (needed < tests.size) "$about ${stringResource(R.string.merge_others)}" else about, up)
    Body {
        tests.forEachIndexed { n, test ->
            if (n > 0) Rule()
            TestRow(page.request, test, timed = true)
        }
        Rule()
        Note(stringResource(R.string.merge_tests_exact), Modifier.padding(top = 14.dp))
    }
}

@Composable
private fun TestRow(request: MergeRequest, test: MergeTest, timed: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val (icon, tint, word) = when (test.state) {
        State.PASSED -> Triple(Icons.passed, scheme.primary, R.string.merge_passed)
        State.SKIPPED -> Triple(Icons.skipped, if (test.good) scheme.onSurfaceVariant else scheme.error, R.string.merge_skipped)
        State.MISSING -> Triple(Icons.skipped, scheme.error, R.string.merge_missing)
        State.RUNNING -> Triple(Icons.running, scheme.onSurfaceVariant, R.string.merge_running)
        State.FAILED -> Triple(Icons.failed, scheme.error, R.string.merge_failed)
    }
    val seconds = test.seconds
    val state = if (!timed || test.state != State.PASSED || seconds == null) stringResource(word)
        else if (seconds < 60) stringResource(R.string.merge_seconds, seconds) else stringResource(R.string.merge_minutes, (seconds + 30) / 60)
    val about = about(request, test.name)?.let { stringResource(it) }
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(24.dp), tint = tint)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text(visible(test.name), style = MaterialTheme.typography.bodyLarge)
            if (about != null) Note(about)
            if (largeText) Text(state, style = MaterialTheme.typography.bodyLarge, color = if (test.good) scheme.onSurfaceVariant else tint)
        }
        if (!largeText) Text(state, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge, color = if (test.good) scheme.onSurfaceVariant else tint)
    }
}

/** GitHub only knows the short names, so this app explains those of its own project. */
private fun about(request: MergeRequest, test: String) = if (request.project != "mobile-commander") null else when (test) {
    "android" -> R.string.merge_test_android
    "core-policy" -> R.string.merge_test_core
    "emulator (30)" -> R.string.merge_test_android_11
    "emulator (36)" -> R.string.merge_test_android_16
    else -> null
}

@Composable
private fun lines(added: Int, removed: Int) =
    pluralStringResource(R.plurals.merge_added, added, added) + ", " + pluralStringResource(R.plurals.merge_removed, removed, removed)

@Composable
private fun FilesPage(page: ApprovalPage.Merge, opened: MutableList<MergeFile.Group>, up: () -> Unit, open: (MergeFile) -> Unit) = Page {
    val files = page.files
    PageTitle(pluralStringResource(R.plurals.merge_files_count, files.size, files.size), lines(files.sumOf { it.added }, files.sumOf { it.removed }), up)
    Body {
        MergeFile.Group.entries.forEach { group ->
            val some = files.filter { it.group == group }
            if (some.isEmpty()) return@forEach
            Group("${stringResource(when (group) {
                MergeFile.Group.GUARD -> R.string.merge_group_guard
                MergeFile.Group.CODE -> R.string.merge_group_code
                MergeFile.Group.TESTS -> R.string.merge_tests
                MergeFile.Group.NOTES -> R.string.merge_group_notes
            })}, ${pluralStringResource(R.plurals.merge_files_count, some.size, some.size)}")
            // What needs care is never folded away.
            val folds = group != MergeFile.Group.GUARD && some.size > MOST_ROWS + 1 && group !in opened
            val first = if (folds) some.sortedBy { !it.unseen }.let { it.take(maxOf(MOST_ROWS, it.count(MergeFile::unseen))) } else some
            first.forEachIndexed { n, file ->
                if (n > 0) Rule()
                FileRow(file) { open(file) }
            }
            val left = some.size - first.size
            if (left > 0) {
                Rule()
                TextButton({ opened += group }, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(0.dp)) {
                    Text(pluralStringResource(R.plurals.merge_show_more, left, left))
                }
            }
        }
    }
}

@Composable
private fun FileRow(file: MergeFile, open: () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = open), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(visible(file.name), style = MaterialTheme.typography.bodyLarge)
            val place = visible(file.place.substringBefore('/'))
            if (file.unseen) Text(stringResource(R.string.merge_cannot_show), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            else if (place.isNotEmpty()) Note(place)
        }
        val mono = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
        val (added, removed) = lineColors()
        Text("+${file.added}", Modifier.padding(start = 12.dp), style = mono, color = added)
        Text(if (file.removed > 0) "−${file.removed}" else "", Modifier.padding(start = 12.dp).widthIn(min = 28.dp), style = mono, color = removed, textAlign = TextAlign.End)
    }

@Composable
private fun FilePage(file: MergeFile, up: () -> Unit) = Page {
    PageTitle(visible(file.name), lines(file.added, file.removed), up)
    Body {
        if (file.place.isNotEmpty()) Note(visible(file.place).replace("/", " / "))
        if (file.was != null) Note(stringResource(R.string.merge_was, visible(file.was).replace("/", " / ")), Modifier.padding(top = 4.dp))
        if (file.kind == "removed") Warned(stringResource(R.string.change_removes_file))
        if (file.guard) Warned(stringResource(R.string.merge_guard_file))
        if (file.unseen) Warned(stringResource(R.string.merge_unseen_file))
    }
    file.lines?.let {
        Lines(it)
        Body { Note(stringResource(R.string.merge_wrap), Modifier.padding(top = 14.dp)) }
    }
}

// ---- What became of it ----

@Composable
internal fun MergedScreen(page: ApprovalPage.Merged, back: () -> Unit, next: () -> Unit) = Page {
    val context = LocalContext.current
    StateField(if (page.asTested == false) NeedsYou else Good, Art.ANSWERED, stringResource(R.string.merge_merged), stringResource(when (page.asTested) {
        true -> if (page.request.site != null) R.string.merge_as_tested_site else R.string.merge_as_tested
        false -> R.string.merge_not_as_tested
        null -> R.string.merge_unknown_as_tested
    }), action = if (page.more) stringResource(R.string.change_next) else null, onAction = next)
    Body {
        Spacer(Modifier.height(12.dp))
        Fact(R.string.merge_project, visible(page.request.project))
        Rule()
        Fact(R.string.merge_pull, "${page.request.pull}")
        Rule()
        Fact(R.string.merge_merged, DateFormat.getTimeFormat(context).format(Date(page.atMillis)))
        OtherButton(stringResource(R.string.change_close), Modifier.padding(top = 20.dp), back)
    }
}

@Composable
internal fun Fact(label: Int, value: String) {
    val about = @Composable { Text(stringResource(label), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    val box = Modifier.fillMaxWidth().padding(vertical = 12.dp).semantics(mergeDescendants = true) {}
    // Large text leaves no room for both on one line.
    if (largeText) Column(box) {
        about()
        Text(value, style = MaterialTheme.typography.bodyLarge)
    } else Row(box) {
        about()
        Text(value, Modifier.weight(1f).padding(start = 16.dp), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.End)
    }
}

/** It changed before the owner could say yes. Nothing but removing it is left. */
@Composable
internal fun MovedScreen(page: ApprovalPage.Moved, busy: Boolean, back: () -> Unit, decide: (String, Decision) -> Unit) = Page {
    val merge = page.request as? MergeRequest
    val refuse = stringResource(if (merge != null) R.string.merge_refuse_title else R.string.change_refuse_title)
    StateField(NeedsYou, Art.LOST, stringResource(R.string.merge_changed), stringResource(if (merge != null) R.string.merge_moved_detail else R.string.web_moved_detail))
    Body {
        if (merge != null) What(merge)
        (page.request as? WebRequest)?.let { WebWhat(it) }
        Text(stringResource(if (merge != null) R.string.merge_moved_next else R.string.web_moved_next, visible(page.request.client)), Modifier.padding(top = 14.dp, bottom = 20.dp), style = MaterialTheme.typography.bodyLarge)
        MainButton(stringResource(R.string.merge_moved_remove), Modifier.padding(bottom = 12.dp), !busy) { decide(refuse, Decision.DISCARD) }
        OtherButton(stringResource(R.string.change_close), onClick = back)
    }
}

/** The owner said yes, but the computer that merges did not do it, or does not know. */
@Composable
internal fun NotMergedScreen(page: ApprovalPage.NotMerged, back: () -> Unit, again: () -> Unit) = Page {
    StateField(NeedsYou, Art.LOST, stringResource(when {
        page.unsure -> if (page.web != null) R.string.web_unsure else R.string.merge_unsure
        page.changed -> R.string.merge_changed
        else -> if (page.web != null) R.string.web_nothing else R.string.merge_nothing
    }), if (page.changed && page.web != null) stringResource(R.string.web_changed_detail) else page.reason)
    Body {
        if (page.changed) Text(page.web?.let { stringResource(if (it is SiteRequest) R.string.web_only_seen_site else R.string.web_only_seen, visible(it.client)) }
            ?: stringResource(R.string.merge_only_seen), Modifier.padding(top = 20.dp), style = MaterialTheme.typography.bodyLarge)
        MainButton(stringResource(R.string.merge_waits_now), Modifier.padding(top = 20.dp, bottom = 12.dp), onClick = again)
        OtherButton(stringResource(R.string.change_close), onClick = back)
    }
}

private const val MOST_ROWS = 5
private const val MOST_CAREFUL = 4
