package com.goreecloud.mobilecommander

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.text.format.DateFormat
import androidx.core.app.ServiceCompat
import com.goreecloud.mobilecommander.AgentReadiness.Fact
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
    override var attempt: AgentLifecycle.Attempt? = null
        private set

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            RemoteAccess.stop()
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
            attempt = RemoteAccess.pending
            if (attempt == null) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
                return
            }
            RemoteAccess.took(this)
            val choices = RemoteChoices(this)
            val connection = RemoteAccess.keys.connect(checkNotNull(choices.hub)).also { hub = it }
            val allowed = RemoteGrant(choices.allowed, LIMIT_MILLIS.takeUnless { choices.unlimited },
                SystemClock::elapsedRealtime).also { grant = it }
            val diagnostics = LocalDiagnostics(this)
            val agent = RemoteAgent(connection, allowed, diagnostics::collect,
                report = { state -> main.post { show(state) } },
                answered = { capability -> main.post { note(RemoteAccess.LastRead(capability, System.currentTimeMillis())) } },
                pause = { millis -> try { Thread.sleep(millis) } catch (_: InterruptedException) { } })
            worker = thread(name = "remote-access", isDaemon = true) { agent.run() }
        } catch (_: Exception) { // key storage and Android's start rules fail with many types; none may leave it running
            RemoteAccess.stop(RemoteAccess.End.FAILED)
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
            grant?.active() != true -> RemoteAccess.stop(RemoteAccess.End.TIME_UP)
            wrongHub -> RemoteAccess.stop(RemoteAccess.End.WRONG_HUB)
            RemoteAccess.stillWanted() -> { main.postDelayed(check, CHECK_MILLIS); return }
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
        if (next == RemoteAccess.phase) return
        RemoteAccess.phase = next
        refresh()
    }

    private fun note(read: RemoteAccess.LastRead) {
        if (grant?.active() != true) return
        RemoteAccess.lastRead = read
        refresh()
    }

    private fun refresh() { if (canNotify(this)) RemoteAccess.notifications(this).notify(NOTIFICATION, notification()) }

    override fun finish() {
        main.removeCallbacks(check)
        grant?.stop()
        worker?.interrupt()
        // Closing a socket is network work, which Android forbids on the main thread.
        hub?.let { open -> thread(name = "remote-access-close", isDaemon = true) { open.close() } }
        hub = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (RemoteAccess.runtime === this) RemoteAccess.runtime = null
    }

    override fun onDestroy() {
        if (RemoteAccess.runtime === this) RemoteAccess.stop(RemoteAccess.End.FAILED)
        super.onDestroy()
    }

    private fun notification(): Notification {
        makeChannel(this)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, RemoteAccessService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE)
        val text = RemoteAccess.lastRead?.let { getString(R.string.remote_last_read,
            getString(remoteLabel(it.capability)), DateFormat.getTimeFormat(this).format(Date(it.atMillis))) }
            ?: getString(remoteStatus(RemoteAccess.phase))
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.commander_launcher_monochrome)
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
        private const val CHECK_MILLIS = 5_000L
        const val LIMIT_MILLIS = 60 * 60_000L

        private fun makeChannel(context: Context) = RemoteAccess.notifications(context).createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.remote_heading), NotificationManager.IMPORTANCE_LOW))

        /** Remote access never runs without a notification the owner can see and stop. */
        fun canNotify(context: Context): Boolean {
            makeChannel(context)
            val manager = RemoteAccess.notifications(context)
            return manager.areNotificationsEnabled() &&
                manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        }
    }
}
