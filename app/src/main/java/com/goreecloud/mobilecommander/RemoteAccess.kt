package com.goreecloud.mobilecommander

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import com.goreecloud.mobilecommander.AgentPlatformPort.RuntimeObservation
import com.goreecloud.mobilecommander.AgentReadiness.Fact
import com.goreecloud.mobilecommander.AgentReadiness.Requirement
import com.goreecloud.mobilecommander.core.DiagnosticPolicy.Capability

/** The owner's saved choices. The phone's private key is not here; Android's key storage holds it. */
internal class RemoteChoices(context: Context) {
    private val preferences: SharedPreferences =
        context.applicationContext.getSharedPreferences("remote_access_v1", Context.MODE_PRIVATE)

    var hub: RemoteHub?
        get() = (preferences.all["hub"] as? String)?.let(RemoteHub::parse)
        set(value) = preferences.edit { if (value == null) remove("hub") else putString("hub", value.code) }
    /** Nothing is allowed until the owner ticks it. */
    var allowed: Set<Capability>
        get() = (preferences.all["allowed"] as? Set<*>).orEmpty()
            .mapNotNullTo(mutableSetOf()) { name -> Capability.values().find { it.name == name } }
        set(value) = preferences.edit { putStringSet("allowed", value.mapTo(mutableSetOf()) { it.name }) }
    var unlimited: Boolean
        get() = preferences.all["unlimited"] == true
        set(value) = preferences.edit { putBoolean("unlimited", value) }

    fun forget() = preferences.edit { clear() }
}

/**
 * Remote access as the owner sees it: off until turned on in the app, always shown as a
 * notification while on, and over at once when stopped. Used on the main thread only.
 */
internal object RemoteAccess {
    enum class Phase { OFF, CALLING, CONNECTED, NOT_APPROVED, UNREACHABLE }
    enum class End { NONE, OWNER, TIME_UP, WRONG_HUB, FAILED, REFUSED }
    class LastRead(val capability: Capability, val atMillis: Long)

    /** Set by a running service. Null means no service, no thread and no connection. */
    interface Runtime {
        val attempt: AgentLifecycle.Attempt?
        fun health(): AgentLifecycle.Health
        fun finish()
    }

    var phase by mutableStateOf(Phase.OFF)
        internal set
    var end by mutableStateOf(End.NONE)
        internal set
    var lastRead by mutableStateOf<LastRead?>(null)
        internal set
    var keys: RemoteKeys = AndroidRemoteKeys()
        private set
    internal var runtime: Runtime? = null
    internal var pending: AgentLifecycle.Attempt? = null
        private set
    private var app: Context? = null

    private val platform = object : AgentPlatformPort {
        override fun observeRuntime(): RuntimeObservation = runtime?.let {
            RuntimeObservation.Present(it.attempt, it.health())
        } ?: if (pending == null) RuntimeObservation.Absent else RuntimeObservation.Unknown

        override fun observeAdmission(): AgentPlatformPort.AdmissionEvidence {
            val context = checkNotNull(app)
            fun fact(value: Boolean) = if (value) Fact.YES else Fact.NO
            return AgentPlatformPort.AdmissionEvidence(AndroidAgentReadiness(context).read(), mapOf(
                Requirement.OWNER_INITIATED to Fact.YES, // start() is called only by the switch in the app
                Requirement.SERVICE_TYPE_QUALIFIED to Fact.YES, // declared in the manifest
                Requirement.NOTIFICATION_PATH_QUALIFIED to fact(RemoteAccessService.canNotify(context)),
                Requirement.LOCAL_STOP_VERIFIED to Fact.YES, // the app and the notification both stop it
                Requirement.TRUSTED_PEER_ENROLLED to fact(RemoteChoices(context).hub != null && keys.publicKey() != null),
                // Only what is known before the first call: something to connect with.
                Requirement.TRANSPORT_QUALIFIED to fact(RemoteChoices(context).allowed.isNotEmpty())))
        }

        override fun dispatchStart(attempt: AgentLifecycle.Attempt) {
            pending = attempt
            checkNotNull(app).startForegroundService(Intent(app, RemoteAccessService::class.java))
        }

        override fun quiesceOwnedRuntime() {
            // A requested service that has not begun yet finds no attempt and ends itself before
            // connecting. Android treats stopping it any earlier as a crash.
            val starting = pending != null && runtime == null
            pending = null
            runtime?.finish()
            if (!starting) app?.let { it.stopService(Intent(it, RemoteAccessService::class.java)) }
        }
    }

    // Time spent asleep is not counted here: nothing can run or answer while the phone sleeps.
    // The owner's time limit does count it, see RemoteGrant.
    private var boundary = newBoundary()
    private fun newBoundary() = lazy { AgentServiceBoundary(SystemClock::uptimeMillis, platform) }

    /** For tests: a new process, with different key storage. */
    internal fun startOver(keys: RemoteKeys) {
        this.keys = keys
        runtime = null
        pending = null
        boundary = newBoundary()
    }

    fun start(context: Context): Boolean {
        app = context.applicationContext
        end = End.NONE
        lastRead = null
        boundary.value.poll()
        val started = boundary.value.ownerStart() == AgentServiceBoundary.StartResult.DISPATCH_REQUESTED
        phase = if (started) Phase.CALLING else Phase.OFF
        if (!started) end = End.REFUSED
        return started
    }

    fun stop(why: End = End.OWNER) {
        if (runtime == null && pending == null) return
        end = why
        boundary.value.ownerStop()
        boundary.value.poll()
        phase = Phase.OFF
    }

    /** Called by the service. False means it must not keep running. */
    fun stillWanted(): Boolean {
        boundary.value.poll()
        if (boundary.value.currentStatus().currentLifecycleLease) return true
        if (end == End.NONE) end = End.FAILED
        phase = Phase.OFF
        return false
    }

    internal fun took(service: Runtime) { runtime = service; pending = null }

    fun pair(context: Context, hub: RemoteHub): Boolean = try {
        stop()
        keys.create()
        RemoteChoices(context).apply { forget(); this.hub = hub }
        end = End.NONE
        true
    } catch (_: Exception) { false } // Android's key storage reports faults with many exception types

    fun unpair(context: Context) {
        stop()
        RemoteChoices(context).forget()
        try { keys.delete() } catch (_: Exception) { } // without the saved hub the key has no use
        end = End.NONE
        lastRead = null
    }

    fun code(): String? = try { keys.publicKey()?.let(::checkCode) } catch (_: Exception) { null }

    internal fun notifications(context: Context) = context.getSystemService(NotificationManager::class.java)
}
