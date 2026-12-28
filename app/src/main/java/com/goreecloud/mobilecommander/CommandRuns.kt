package com.goreecloud.mobilecommander

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors

/**
 * Follows the commands that the owner approved on this phone until they end, and says how they went: on the
 * page if it is open, else in a popup. Used on the main thread. Ending remote access ends the following,
 * not the command.
 */
internal class CommandRuns(private val app: Context, private val approvals: Approvals) {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "command-runs").apply { isDaemon = true } }
    private val running = linkedMapOf<String, ApprovalPage.Running>()
    private var turn = 0

    /** Whether the owner looks at the page right now. Set by that page. */
    var watched: () -> Boolean = { false }
    /** Whether the app is on the screen. Away from it, only the popup can say that a command runs and offer to stop it. */
    private var front = false
    /** A result that nobody has looked at yet. */
    var unseen: ApprovalPage.Ran? = null
        private set

    fun of(token: String?) = running.values.find { ApprovalPopup.token(it) == token }

    fun follow(run: ApprovalPage.Running) {
        val change = run.request.change
        val known = change in running
        running[change] = run
        tell(run)
        if (!known) look(change, turn, 0)
    }

    /** The app came to the screen or left it. */
    fun front(now: Boolean) {
        front = now
        if (now && approvals.page is ApprovalPage.Ran) approvals.popup.ranSeen()
        running.values.toList().forEach(::tell)
    }

    /** Its own page says it already. Android's prompt may still be closing, so the page may not have the focus yet. */
    private fun tell(run: ApprovalPage.Running) =
        if (front && approvals.shows(run)) approvals.popup.quiet(run.request.change) else approvals.popup.runs(run)

    fun seen(): ApprovalPage.Ran? = unseen?.also { unseen = null; approvals.popup.ranSeen() }

    fun clear() {
        turn++
        running.keys.forEach(approvals.popup::quiet)
        running.clear()
        unseen = null
    }

    private fun look(change: String, mine: Int, missed: Int) {
        val hub = RemoteChoices(app).hub ?: return
        val keys = app.remote.keys
        worker.execute {
            val outcome = try { keys.approvals(hub).outcome(change) } catch (_: Exception) { null } // key storage and TLS fail with many types
            main.post {
                val run = running[change]
                if (mine != turn || run == null) return@post
                when {
                    // The computer can be away for a while. After that, nobody can say from here how it went.
                    outcome == null && missed >= MOST_MISSED -> ended(run, CommandOutcome("unknown", null, null, null, "", false))
                    outcome == null -> main.postDelayed({ look(change, mine, missed + 1) }, SLOW_MILLIS)
                    outcome.underWay -> main.postDelayed({ look(change, mine, 0) }, FAST_MILLIS)
                    else -> ended(run, outcome)
                }
            }
        }
    }

    private fun ended(run: ApprovalPage.Running, outcome: CommandOutcome) {
        val change = run.request.change
        running.remove(change)
        approvals.popup.quiet(change)
        val result = ApprovalPage.Ran(run.request, outcome, approvals.waiting > 0)
        val here = (approvals.page as? ApprovalPage.Running)?.request?.change == change
        if (here) approvals.show(result) else unseen = result
        if (!here || !front || !watched()) approvals.popup.ran(result)
    }

    private companion object {
        const val FAST_MILLIS = 1_500L
        const val SLOW_MILLIS = 5_000L
        const val MOST_MISSED = 24
    }
}
