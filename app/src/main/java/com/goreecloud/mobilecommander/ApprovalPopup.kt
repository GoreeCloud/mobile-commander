package com.goreecloud.mobilecommander

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.View
import android.widget.RemoteViews
import com.goreecloud.mobilecommander.ChangeRequest.Action
import com.goreecloud.mobilecommander.ChangeRequest.Decision
import java.util.concurrent.Executors

/**
 * The popup with Deny and Approve. It shows details only while the phone is unlocked, and only after
 * [ApprovalDesk] has checked them. Its buttons carry the checksum of the exact text on it, so a popup
 * that is out of date can decide nothing. Used on the main thread.
 */
internal class ApprovalPopup(private val app: Context, private val approvals: Approvals) {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "approval-popup").apply { isDaemon = true } }
    private val manager get() = app.getSystemService(NotificationManager::class.java)
    private var shown: ApprovalPage.Ready? = null
    /** A merge is too much for a popup, so it only says that something waits. This keeps two of them apart. */
    private var other = "waiting"
    private var count = 0
    private var turn = 0
    private var sending = false
    /** The requests that already came up by themselves, with details and without. Later drawings stay quiet. */
    private var raised = ""
    private var raisedPlain = ""

    /** Locking hides the details at once, and unlocking brings them back. Another text size changes what fits. */
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // Turning the phone changes nothing here, and must not bring back a popup that was swiped away.
            if (intent.action != Intent.ACTION_CONFIGURATION_CHANGED || app.resources.configuration.fontScale != textSize) draw()
        }
    }
    private var listening = false
    private var textSize = 1f

    fun listen(on: Boolean) {
        if (on == listening) return
        listening = on
        // Only Android itself can send these four, so the receiver needs no flag.
        if (on) app.registerReceiver(screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_CONFIGURATION_CHANGED)
        }) else app.unregisterReceiver(screen)
    }

    /** The hub says how many changes wait. Everything else is fetched and checked before anything is shown. */
    fun told(now: Int) {
        count = now
        if (now == 0) return clear()
        load()
    }

    fun clear() {
        turn++
        count = 0
        shown = null
        manager.cancel(CHANGE)
    }

    private fun load() {
        val mine = ++turn
        val hub = RemoteChoices(app).hub ?: return
        val keys = app.remote.keys
        worker.execute {
            val page = try { ApprovalDesk.load(keys.approvals(hub)) } catch (_: Exception) { null } // key storage and TLS fail with many types
            main.post {
                if (mine == turn) {
                    shown = page as? ApprovalPage.Ready
                    other = (page as? Answerable)?.request?.change ?: "waiting"
                    if (page is ApprovalPage.Empty) clear() else draw()
                }
            }
        }
    }

    private fun unlocked() = !app.getSystemService(KeyguardManager::class.java).isKeyguardLocked &&
        app.getSystemService(PowerManager::class.java).isInteractive

    private fun draw() {
        if (count == 0 || sending) return
        textSize = app.resources.configuration.fontScale
        val ready = shown?.takeIf { unlocked() }
        val now = shown?.let(::token) ?: other
        val quiet = if (ready != null) raised == now else raised == now || raisedPlain == now
        if (ready != null) raised = now else raisedPlain = now
        manager.createNotificationChannel(NotificationChannel(CHANNEL, app.getString(R.string.approvals), NotificationManager.IMPORTANCE_HIGH))
        manager.notify(CHANGE, (if (ready == null) plain() else details(ready, now)).setOnlyAlertOnce(quiet).build())
    }

    // ---- The two notifications about a waiting change ----

    private fun base() = Notification.Builder(app, CHANNEL).setSmallIcon(R.drawable.commander_notification)
        .setColor(app.getColor(R.color.commander_launcher_background)).setCategory(Notification.CATEGORY_STATUS)
        .setLocalOnly(true) // a watch or car would show the names somewhere this phone cannot protect

    private fun look() = PendingIntent.getActivity(app, 2, Intent(app, MainActivity::class.java).setAction(MainActivity.OPEN_CHANGE)
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)

    /** Says that something waits, never what: this one can show on a locked screen. */
    private fun plain() = base().setContentTitle(app.getString(R.string.popup_waits)).setContentIntent(look()).setAutoCancel(true)
        .setVisibility(Notification.VISIBILITY_PUBLIC)
        .setContentText(app.getString(if (unlocked()) R.string.change_waits_line else R.string.popup_unlock))

    private fun details(ready: ApprovalPage.Ready, token: String): Notification.Builder {
        val request = ready.request
        val size = app.resources.configuration
        val large = size.fontScale > LARGE
        val fits = fits(ready, size.fontScale, size.screenWidthDp)
        val title = title(request)
        val text = app.getString(R.string.popup_where, visible(request.name), ready.device)
        val note = base().setContentTitle(title).setContentText(text).setContentIntent(look())
            .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(plain().build())
        if (ready.more > 0) note.setSubText(app.getString(R.string.popup_one_of, ready.more + 1))
        note.addAction(button(R.string.popup_deny, if (approvals.deniesAtOnce(ready)) PendingIntent.getService(app, 3,
            Intent(app, RemoteAccessService::class.java).setAction(DENY).setIdentifier(token).putExtra(TOKEN, token), PendingIntent.FLAG_IMMUTABLE) else sheet(4, DENY, token)))
        note.addAction(if (fits) button(R.string.change_allow, sheet(5, APPROVE, token)) else button(R.string.popup_look, look()))
        if (!fits) note.setColor(app.getColor(R.color.popup_careful))
        val content = ready.content
        val open = RemoteViews(app.packageName, R.layout.popup_open)
        val body = when {
            !fits -> careful(ready)
            request.to != null -> app.getString(R.string.popup_moves, visible(request.to))
            content is ApprovalPage.Content.Text -> app.getString(R.string.popup_checked)
            else -> app.getString(R.string.change_undo)
        }
        if (fits && content is ApprovalPage.Content.Text) content.difference.lines.forEach { open.addView(R.id.popup_lines, row(it)) }
        open.setTextViewText(R.id.popup_title, title)
        open.setTextViewText(R.id.popup_text, text)
        open.setTextViewText(R.id.popup_note, body)
        if (large) {
            for (id in listOf(R.id.popup_title, R.id.popup_text)) open.setInt(id, "setMaxLines", 1)
            // The lines themselves matter more than the sentence about them.
            if (fits && content is ApprovalPage.Content.Text) open.setViewVisibility(R.id.popup_note, View.GONE)
        }
        note.setStyle(Notification.DecoratedCustomViewStyle()).setCustomBigContentView(open)
        // Before Android 12 the small form also has to be given, or it stays empty.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) note.setCustomContentView(RemoteViews(app.packageName, R.layout.popup_small).apply {
            setTextViewText(R.id.popup_title, title)
            setTextViewText(R.id.popup_text, text)
        })
        return note
    }

    private fun button(label: Int, action: PendingIntent) = Notification.Action.Builder(null as Icon?, app.getString(label), action)
        .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setAuthenticationRequired(true) }.build()

    /** The identifier keeps the buttons of two requests apart. Without it Android would point an old popup at the next request. */
    private fun sheet(id: Int, action: String, token: String) = PendingIntent.getActivity(app, id,
        Intent(app, DecideActivity::class.java).setAction(action).setIdentifier(token).putExtra(TOKEN, token)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK), PendingIntent.FLAG_IMMUTABLE)

    private fun row(line: Difference.Line): RemoteViews {
        val (layout, sign) = when (line.kind) {
            Difference.Kind.ADDED -> R.layout.popup_line_added to "+ "
            Difference.Kind.REMOVED -> R.layout.popup_line_removed to "- "
            else -> R.layout.popup_line_same to "  "
        }
        return RemoteViews(app.packageName, layout).apply { setTextViewText(R.id.popup_line, said(app, line, sign)) }
    }

    private fun title(request: ChangeRequest) = app.getString(when (request.action) {
        Action.EDIT -> R.string.popup_edit
        Action.CREATE -> R.string.popup_create
        Action.CREATE_FOLDER -> R.string.popup_folder
        Action.MOVE -> if (request.folder) R.string.popup_move_folder else R.string.popup_move
        Action.REMOVE -> if (request.folder) R.string.popup_remove_folder else R.string.popup_remove
    }, visible(request.client).take(40))

    private fun careful(ready: ApprovalPage.Ready) = app.getString(when {
        ready.request.action == Action.REMOVE -> R.string.popup_careful_remove
        ready.request.program -> R.string.popup_careful_program
        ready.content is ApprovalPage.Content.NotText -> R.string.popup_careful_not_text
        else -> R.string.popup_careful_long
    })

    // ---- The answers ----

    /** The request on the popup, if [token] still names it and the phone is unlocked. */
    fun claim(token: String?): ApprovalPage.Ready? = shown?.takeIf { !sending && token(it) == token && unlocked() }

    /** Deny, without opening anything. */
    fun deny(token: String?) {
        val ready = claim(token) ?: return draw()
        approvals.answer(null, ready, Decision.DISCARD, "", null) { reply ->
            // The key can be gone, for example when the screen lock was removed. Then Deny asks for the fingerprint again.
            if (reply is Approvals.Reply.Signed) send(ready, reply) else { approvals.endDeny(); raised = ""; draw() }
        }
    }

    /** The owner answered this one inside the app, so its popup goes without waiting for the hub to say so. */
    fun answered(change: String) {
        if (sending || (shown?.request?.change ?: other) != change) return
        shown = null
        other = "waiting"
        manager.cancel(CHANGE)
        if (--count > 0) load()
    }

    fun send(ready: ApprovalPage.Ready, reply: Approvals.Reply.Signed) {
        if (sending || shown !== ready) return
        val hub = RemoteChoices(app).hub ?: return
        val keys = app.remote.keys
        sending = true
        manager.cancel(CHANGE)
        worker.execute {
            val refused = try {
                keys.approvals(hub).decide(ready.request.change, reply.decision, reply.until, hex(reply.signature), reply.deny)
                null
            } catch (e: ApprovalHub.Refused) { app.getString(R.string.change_refused) to e.reason
            } catch (_: Exception) { // whatever went wrong, nobody can say from here whether it arrived
                app.getString(R.string.change_unsure) to app.getString(R.string.popup_unsure, visible(ready.request.name)) }
            main.post {
                approvals.remember(when {
                    refused == null -> if (reply.decision == Decision.APPLY) Approvals.Outcome.APPROVED else Approvals.Outcome.TURNED_DOWN
                    refused.first == app.getString(R.string.change_refused) -> Approvals.Outcome.REFUSED
                    else -> Approvals.Outcome.UNSURE
                }, ready.request.name)
                sending = false
                if (refused == null) {
                    done(ready, reply.decision)
                    if (shown === ready) { shown = null; count-- }
                } else say(refused.first, refused.second, R.drawable.popup_careful)
                if (count > 0) load() else manager.cancel(CHANGE)
            }
        }
    }

    private fun done(ready: ApprovalPage.Ready, decision: Decision) {
        val name = visible(ready.request.name)
        if (decision == Decision.APPLY) say(app.getString(R.string.change_done),
            if (ready.request.action == Action.EDIT) app.getString(R.string.popup_done_edit, name, ready.device) else app.getString(R.string.change_done_detail, name),
            R.drawable.popup_done)
        else say(app.getString(R.string.popup_denied), app.getString(R.string.popup_denied_detail, name), R.drawable.popup_denied)
    }

    /** A short popup that goes away by itself. */
    fun say(title: String, text: String, icon: Int) {
        manager.createNotificationChannel(NotificationChannel(CHANNEL, app.getString(R.string.approvals), NotificationManager.IMPORTANCE_HIGH))
        manager.notify(RESULT, base().setSmallIcon(icon).setContentTitle(title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(look()).setAutoCancel(true).setTimeoutAfter(RESULT_MILLIS).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(base().setSmallIcon(icon).setContentTitle(title).build()).build())
    }

    companion object {
        const val APPROVE = "com.goreecloud.mobilecommander.APPROVE"
        const val DENY = "com.goreecloud.mobilecommander.DENY"
        const val TOKEN = "request"
        const val CHANNEL = "changes"
        const val CHANGE = 2
        const val RESULT = 3
        private const val RESULT_MILLIS = 8_000L
        private const val MOST_ROWS = 7
        private const val LARGE = 1.15f

        fun token(ready: ApprovalPage.Ready) = sha256(ready.request.statement.toByteArray())

        /**
         * Only what can be seen completely in the open popup may be approved from it. Android gives an open popup about
         * 250 dp beside its header and buttons, and cuts off the buttons first. The numbers below are in dp.
         */
        fun fits(ready: ApprovalPage.Ready, fontScale: Float, screenWidth: Int): Boolean {
            val scale = fontScale.coerceAtLeast(1f)
            val inRow = ((screenWidth - 128) / (7.8f * scale)).toInt()
            val note = if (scale > LARGE) 0f else 36 * scale + 8
            val rows = ((242 - 39 * scale - note) / (17 * scale)).toInt().coerceAtMost(MOST_ROWS)
            return inRow > 0 && fits(ready, inRow, rows)
        }

        private fun fits(ready: ApprovalPage.Ready, inRow: Int, rows: Int): Boolean = !ready.request.askTwice && when (val content = ready.content) {
            ApprovalPage.Content.None -> true
            is ApprovalPage.Content.Text -> content.difference.lines.isNotEmpty() && content.difference.lines.none { it.open } &&
                content.difference.lines.sumOf { (visible(it.text).length + 1) / inRow + 1 } <= rows
            else -> false
        }

        fun said(context: Context, line: Difference.Line, sign: String) =
            if (line.kind == Difference.Kind.SKIPPED) context.resources.getQuantityString(R.plurals.change_same_lines, line.text.toInt(), line.text.toInt())
            else sign + visible(line.text)
    }
}
