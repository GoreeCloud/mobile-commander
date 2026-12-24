package com.goreecloud.mobilecommander

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.text.format.DateFormat
import androidx.core.app.ServiceCompat
import com.goreecloud.mobilecommander.AgentReadiness.Fact
import com.goreecloud.mobilecommander.core.DiagnosticPolicy.Capability
import java.util.Date
import kotlin.concurrent.thread

/**
 * Runs only while the owner has remote access on. It never starts by itself, is never
 * restarted by Android, and opens no port: the phone calls the hub.
 */
internal class RemoteAccessService : Service(), RemoteAccess.Runtime {
    private val main = Handler(Looper.getMainLooper())
    private var grant: RemoteGrant? = null
    private var hub: HubConnection? = null
    private var worker: Thread? = null
    private var wrongHub = false
    private var watching = false

    /** Android says here when it blocks this app's network, for example by a setting the owner made. */
    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onBlockedStatusChanged(network: Network, blocked: Boolean) = blocked(blocked)
    }
    override var attempt: AgentLifecycle.Attempt? = null
        private set

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            remote.stop()
            stopSelf()
        } else if (worker == null) begin()
        return START_NOT_STICKY
    }

    private fun begin() {
        try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
            // Android requires this of every requested start, even one the owner has already stopped.
            ServiceCompat.startForeground(this, NOTIFICATION, notification(), type)
            attempt = remote.pending
            if (attempt == null) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
                return
            }
            remote.took(this)
            val choices = RemoteChoices(this)
            val connection = remote.keys.connect(checkNotNull(choices.hub)).also { hub = it }
            val allowed = RemoteGrant(choices.allowed, limit(choices.unlimited),
                SystemClock::elapsedRealtime).also { grant = it }
            val diagnostics = LocalDiagnostics(this)
            val agent = RemoteAgent(connection, allowed, diagnostics::collect,
                report = { state -> main.post { show(state) } },
                answered = { capability -> main.post { note(RemoteAccess.LastRead(capability, System.currentTimeMillis())) } },
                pause = { millis -> try { Thread.sleep(millis) } catch (_: InterruptedException) { } },
                approvalKey = { remote.approvals.offer() },
                approver = { yes -> main.post { if (grant?.active() == true) remote.approvals.confirmed(yes) } },
                changes = { count -> main.post { waiting(count) } })
            getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(network, main)
            watching = true
            worker = thread(name = "remote-access", isDaemon = true) { agent.run() }
        } catch (_: Exception) { // key storage and Android's start rules fail with many types; none may leave it running
            remote.stop(RemoteAccess.End.FAILED)
            stopSelf()
            return
        }
        check()
    }

    private val check = Runnable { check() }

    /** Looks again every few seconds: time limit, notification, worker and the lifecycle rules. */
    private fun check() {
        main.removeCallbacks(check)
        when {
            grant?.active() != true -> remote.stop(RemoteAccess.End.TIME_UP)
            wrongHub -> remote.stop(RemoteAccess.End.WRONG_HUB)
            remote.stillWanted() -> { main.postDelayed(check, CHECK_MILLIS); return }
        }
        stopSelf()
    }

    override fun health() = AgentLifecycle.Health(
        notificationPublished = fact(canNotify(this)),
        localStopAvailable = Fact.YES,
        peerStillTrusted = fact(!wrongHub),
        // Being offline is normal for a phone and is shown as such. A dead worker is not.
        transportHealthy = fact(worker?.isAlive == true))

    private fun fact(value: Boolean) = if (value) Fact.YES else Fact.NO

    private fun show(state: RemoteAgent.State) {
        if (grant?.active() != true) return
        if (state == RemoteAgent.State.WRONG_HUB) { wrongHub = true; check(); return }
        val next = when (state) {
            RemoteAgent.State.CONNECTED -> RemoteAccess.Phase.CONNECTED
            RemoteAgent.State.NOT_APPROVED -> RemoteAccess.Phase.NOT_APPROVED
            RemoteAgent.State.UNREACHABLE -> RemoteAccess.Phase.UNREACHABLE
            else -> RemoteAccess.Phase.CALLING
        }
        if (next == remote.phase) return
        remote.phase = next
        refresh()
    }

    private fun blocked(now: Boolean) {
        if (grant?.active() != true || remote.blocked == now) return
        remote.blocked = now
        // The worker may be waiting up to a minute before its next try. Now it can succeed, so try at once.
        if (!now) worker?.interrupt()
        refresh()
    }

    override fun choose(allowed: Set<Capability>) { grant?.allow(allowed) }

    override fun stayOn(unlimited: Boolean) {
        grant?.limit(limit(unlimited))
        check()
    }

    private fun note(read: RemoteAccess.LastRead) {
        if (grant?.active() != true) return
        remote.lastRead = read
        refresh()
    }

    /** Tells the owner that something waits, never what: notifications can show on a locked screen. */
    private fun waiting(count: Int) {
        if (grant?.active() != true) return
        val more = count > remote.approvals.waiting
        remote.approvals.told(count)
        if (count == 0) manager(this).cancel(CHANGES) else if (more) manager(this).notify(CHANGES, changeNotification(count))
    }

    private fun refresh() { if (canNotify(this)) manager(this).notify(NOTIFICATION, notification()) }

    override fun finish() {
        main.removeCallbacks(check)
        if (watching) getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(network)
        watching = false
        remote.blocked = false
        manager(this).cancel(CHANGES)
        grant?.stop()
        worker?.interrupt()
        // Closing a socket is network work, which Android forbids on the main thread.
        hub?.let { open -> thread(name = "remote-access-close", isDaemon = true) { open.close() } }
        hub = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (remote.runtime === this) remote.runtime = null
    }

    override fun onDestroy() {
        if (remote.runtime === this) remote.stop(RemoteAccess.End.FAILED)
        super.onDestroy()
    }

    private fun changeNotification(count: Int): Notification {
        manager(this).createNotificationChannel(NotificationChannel(CHANGES_CHANNEL, getString(R.string.approvals),
            NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java).setAction(MainActivity.OPEN_CHANGE)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANGES_CHANNEL)
            .setSmallIcon(R.drawable.commander_notification)
            .setContentTitle(resources.getQuantityString(R.plurals.change_waits, count, count))
            .setContentText(getString(R.string.change_waits_line))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .build()
    }

    private fun notification(): Notification {
        makeChannel(this)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, RemoteAccessService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE)
        val text = remote.lastRead?.let { getString(R.string.remote_last_read,
            getString(remoteLabel(it.capability)), DateFormat.getTimeFormat(this).format(Date(it.atMillis))) }
            ?: getString(remoteStatus(remote.shown))
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.commander_notification)
            .setContentTitle(getString(R.string.remote_on))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .addAction(Notification.Action.Builder(null, getString(R.string.remote_turn_off), stop).build())
            .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE) }
            .build()
    }

    internal companion object {
        private const val STOP = "com.goreecloud.mobilecommander.STOP_REMOTE_ACCESS"
        private const val CHANNEL = "remote_access"
        private const val NOTIFICATION = 1
        private const val CHANGES_CHANNEL = "changes"
        private const val CHANGES = 2
        private const val CHECK_MILLIS = 5_000L
        const val LIMIT_MILLIS = 60 * 60_000L
        private fun limit(unlimited: Boolean) = LIMIT_MILLIS.takeUnless { unlimited }

        private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)

        private fun makeChannel(context: Context) = manager(context).createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.remote_heading), NotificationManager.IMPORTANCE_LOW))

        /** Remote access never runs without a notification the owner can see and stop. */
        fun canNotify(context: Context): Boolean {
            makeChannel(context)
            val manager = manager(context)
            return manager.areNotificationsEnabled() &&
                manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        }
    }
}
