package com.goreecloud.mobilecommander

import com.goreecloud.mobilecommander.AgentLifecycle.Attempt
import com.goreecloud.mobilecommander.AgentLifecycle.Health
import com.goreecloud.mobilecommander.AgentLifecycle.Phase
import com.goreecloud.mobilecommander.AgentReadiness.DeviceFacts
import com.goreecloud.mobilecommander.AgentReadiness.Fact
import com.goreecloud.mobilecommander.AgentReadiness.Requirement

/**
 * Trusted, process-local platform seam. Implementations must be bounded, synchronous,
 * non-reentrant, and return newly measured observations. No network/IPC input may
 * construct these observations. Absence means no instance, pending launch, work,
 * or transport remains; a stop API return alone is never absence.
 * quiesceOwnedRuntime must cancel pending launches/work, close transport and stop
 * ONLY this application's agent; it must be idempotent and tolerate retries.
 * Dispatch return is NOT a runtime confirmation. Never auto-restart.
 */
internal interface AgentPlatformPort {
    data class AdmissionEvidence(val facts: DeviceFacts, val requirements: Map<Requirement, Fact>)
    sealed class RuntimeObservation {
        object Absent : RuntimeObservation()
        object Unknown : RuntimeObservation()
        class Present(val attempt: Attempt?, val health: Health) : RuntimeObservation()
    }
    fun observeRuntime(): RuntimeObservation
    fun observeAdmission(): AdmissionEvidence
    fun dispatchStart(attempt: Attempt)
    fun quiesceOwnedRuntime()
}

/**
 * Serialized service orchestration; no Android service, socket, grant or action executor.
 * The owner thread is established at construction, and no callbacks may reenter a
 * transition. A trusted native adapter must poll before work and schedule observation
 * ticks; this component alone cannot ensure Android scheduling or physical shutdown.
 */
internal class AgentServiceBoundary(
    elapsedMillis: () -> Long,
    private val platform: AgentPlatformPort
) {
    enum class StartResult { DISPATCH_REQUESTED, DENIED, DISPATCH_FAILED }
    data class Status(val lifecycle: AgentLifecycle.Snapshot, val cleanupRequired: Boolean,
        val absenceVerified: Boolean, val stopDispatchFailed: Boolean) {
        // Necessary only; a separate authenticated scoped grant is always required.
        val currentLifecycleLease: Boolean get() = lifecycle.leaseCurrent && !cleanupRequired
    }
    private val owner = Thread.currentThread()
    private val lifecycle = AgentLifecycle(elapsedMillis)
    private var busy = false
    private var ticket: Attempt? = null
    private var cleanupRequired = false
    private var absenceVerified = false
    private var stopDispatchFailed = false

    fun poll(): Status = serialized { reconcile(); status() }

    /** This entry point is for an explicit, local owner action only. */
    fun ownerStart(): StartResult = serialized {
        reconcile()
        if (cleanupRequired || !absenceVerified || lifecycle.snapshot().phase != Phase.IDLE) {
            return@serialized StartResult.DENIED
        }
        val first = admission() ?: return@serialized StartResult.DENIED
        val request = lifecycle.requestStart(first.facts, first.requirements)
            ?: return@serialized StartResult.DENIED
        val second = admission()
        if (second == null || !lifecycle.claimStart(request, second.facts, second.requirements)) {
            lifecycle.stop()
            return@serialized StartResult.DENIED
        }
        ticket = request
        absenceVerified = false
        try {
            platform.dispatchStart(request)
            // A slow native dispatch must not leave an expired attempt unattended.
            if (status().cleanupRequired) StartResult.DISPATCH_FAILED
            else StartResult.DISPATCH_REQUESTED
        } catch (_: RuntimeException) {
            // A failed platform call can still have dispatched work. Never assume absence.
            lifecycle.reportFailure(request)
            cleanupRequired = true
            quiesce()
            StartResult.DISPATCH_FAILED
        }
    }

    /** Stop revokes the lease before any platform interaction, even if stop fails. */
    fun ownerStop(): Status = serialized {
        lifecycle.stop()
        cleanupRequired = true
        absenceVerified = false
        quiesce()
        status()
    }

    /** Does not refresh a lease; any work boundary must call poll first. */
    fun currentStatus(): Status = serialized {
        val current = lifecycle.snapshot()
        if (current.stopRequired) {
            cleanupRequired = true
            quiesce()
        }
        status()
    }

    private fun reconcile() {
        val before = lifecycle.snapshot()
        val observed = try { platform.observeRuntime() }
        catch (_: RuntimeException) { AgentPlatformPort.RuntimeObservation.Unknown }
        when (observed) {
            AgentPlatformPort.RuntimeObservation.Absent -> {
                // The port's absence contract includes cancellation of pending starts.
                absenceVerified = true
                ticket?.let { lifecycle.reportStopped(it, Fact.YES) }
                ticket = null
                lifecycle.confirmInitialAbsence(Fact.YES)
                cleanupRequired = false
                stopDispatchFailed = false
            }
            AgentPlatformPort.RuntimeObservation.Unknown -> {
                absenceVerified = false
                // During an outstanding start, unknown is not running proof. Permit
                // the bounded confirmation window; all other uncertainty is fail-closed.
                if (before.phase != Phase.STARTING || cleanupRequired) invalidate()
            }
            is AgentPlatformPort.RuntimeObservation.Present -> {
                absenceVerified = false
                val active = ticket
                if (active == null || observed.attempt !== active || cleanupRequired) {
                    invalidate()
                } else when (before.phase) {
                    Phase.STARTING -> lifecycle.reportStarted(active, observed.health)
                    Phase.RUNNING -> lifecycle.heartbeat(active, observed.health)
                    else -> invalidate()
                }
            }
        }
        if (lifecycle.snapshot().stopRequired) cleanupRequired = true
        if (cleanupRequired) quiesce()
    }

    private fun invalidate() {
        ticket?.let { lifecycle.reportFailure(it) }
        cleanupRequired = true
    }
    private fun admission(): AgentPlatformPort.AdmissionEvidence? = try {
        platform.observeAdmission().let { it.copy(requirements = it.requirements.toMap()) }
    } catch (_: RuntimeException) { null }

    private fun quiesce() {
        try {
            platform.quiesceOwnedRuntime()
            stopDispatchFailed = false
        } catch (_: RuntimeException) { stopDispatchFailed = true }
    }
    private fun status(): Status {
        val state = lifecycle.snapshot()
        // Snapshot may itself advance time. Preserve the stop obligation even when
        // an adapter call consumed the last millisecond of a window.
        if (state.stopRequired && !cleanupRequired) {
            cleanupRequired = true
            quiesce()
        }
        return Status(state, cleanupRequired, absenceVerified, stopDispatchFailed)
    }
    private inline fun <T> serialized(action: () -> T): T {
        check(Thread.currentThread() === owner) { "agent owner thread required" }
        check(!busy) { "reentrant platform call" }
        busy = true
        try { return action() } finally { busy = false }
    }
}
