package com.goreecloud.mobilecommander

import com.goreecloud.mobilecommander.AgentReadiness.DeviceFacts
import com.goreecloud.mobilecommander.AgentReadiness.Fact
import com.goreecloud.mobilecommander.AgentReadiness.Requirement

/**
 * Process-local lifecycle contract, not an Android Service or authentication layer.
 * The trusted local adapter serializes calls on one owner thread, supplies fresh
 * evidence and acts on stopRequired before admitting any more work. Never expose
 * these methods or tickets through IPC/network. No automatic start or restart.
 */
internal class AgentLifecycle(private val elapsedMillis: () -> Long) {
    enum class Phase { UNVERIFIED, IDLE, PENDING_START, STARTING, RUNNING, STOPPING, STOP_UNCONFIRMED, CLOCK_FAULT }
    enum class Reason { INITIAL, ABSENCE_VERIFIED, OWNER_REQUEST, START_DENIED, START_EXPIRED,
        START_CLAIMED, START_CONFIRMED, START_TIMEOUT, OWNER_STOP, EVIDENCE_LOST,
        HEARTBEAT_TIMEOUT, RUNTIME_FAILED, RUNTIME_ENDED, STOP_TIMEOUT, CLOCK_INVALID }
    // Identity, not a serializable credential. A newly constructed ticket never matches.
    class Attempt internal constructor()
    data class Health(val notificationPublished: Fact = Fact.UNKNOWN,
        val localStopAvailable: Fact = Fact.UNKNOWN, val peerStillTrusted: Fact = Fact.UNKNOWN,
        val transportHealthy: Fact = Fact.UNKNOWN) {
        internal fun qualified() = notificationPublished == Fact.YES && localStopAvailable == Fact.YES &&
            peerStillTrusted == Fact.YES && transportHealthy == Fact.YES
    }
    data class Snapshot(val phase: Phase, val reason: Reason, val stopRequired: Boolean,
        val leaseCurrent: Boolean, val remainingMillis: Long)

    private var phase = Phase.UNVERIFIED
    private var reason = Reason.INITIAL
    private var attempt: Attempt? = null
    private var since = 0L
    private var last: Long? = null
    private var clockFault = false

    /** Require a fresh, authoritative local absence observation after process creation. */
    fun confirmInitialAbsence(absent: Fact): Snapshot {
        val now = advance()
        if (now != null && phase == Phase.UNVERIFIED && absent == Fact.YES) idle(Reason.ABSENCE_VERIFIED)
        return view(now)
    }

    /** Explicit local owner action only. A ticket does not authorize platform launch. */
    fun requestStart(facts: DeviceFacts, evidence: Map<Requirement, Fact>): Attempt? {
        val now = advance() ?: return null
        if (phase != Phase.IDLE) return null
        if (!AgentReadiness.admission(facts, evidence).eligibleForStartAttempt) {
            reason = Reason.START_DENIED
            return null
        }
        return Attempt().also {
            attempt = it
            transition(Phase.PENDING_START, Reason.OWNER_REQUEST, now)
        }
    }

    /** Single-use claim at the platform start boundary; freshly read all evidence. */
    fun claimStart(ticket: Attempt, facts: DeviceFacts, evidence: Map<Requirement, Fact>): Boolean {
        val now = advance() ?: return false
        if (phase != Phase.PENDING_START || attempt !== ticket) return false
        if (!AgentReadiness.admission(facts, evidence).eligibleForStartAttempt) {
            idle(Reason.START_DENIED)
            return false
        }
        transition(Phase.STARTING, Reason.START_CLAIMED, now)
        return true
    }

    /** Actual foreground-service and notification observation, not a start API return. */
    fun reportStarted(ticket: Attempt, health: Health): Snapshot {
        val now = advance()
        if (now != null && phase == Phase.STARTING && attempt === ticket) {
            if (health.qualified()) transition(Phase.RUNNING, Reason.START_CONFIRMED, now)
            else requireStop(Reason.EVIDENCE_LOST, now)
        }
        return view(now)
    }

    /** Fresh trusted observations must arrive before the old lease expires. */
    fun heartbeat(ticket: Attempt, health: Health): Snapshot {
        val now = advance()
        if (now != null && phase == Phase.RUNNING && attempt === ticket) {
            if (health.qualified()) since = now else requireStop(Reason.EVIDENCE_LOST, now)
        }
        return view(now)
    }

    /** Runtime failure cannot prove that a platform service actually stopped. */
    fun reportFailure(ticket: Attempt): Snapshot {
        val now = advance()
        if (now != null && attempt === ticket && phase in setOf(Phase.STARTING, Phase.RUNNING)) {
            requireStop(Reason.RUNTIME_FAILED, now)
        }
        return view(now)
    }

    /** Owner stop revokes locally immediately; repeats never extend the stop deadline. */
    fun stop(): Snapshot {
        val now = advance()
        if (now != null) when (phase) {
            Phase.PENDING_START -> idle(Reason.OWNER_STOP)
            Phase.STARTING, Phase.RUNNING -> requireStop(Reason.OWNER_STOP, now)
            else -> Unit
        }
        return view(now)
    }

    /** Only actual absence of this attempt, including transport, proves stop. */
    fun reportStopped(ticket: Attempt, absent: Fact): Snapshot {
        val now = advance()
        if (attempt === ticket && absent == Fact.YES && phase in setOf(
                Phase.STARTING, Phase.RUNNING, Phase.STOPPING, Phase.STOP_UNCONFIRMED)) {
            if (clockFault) { attempt = null; phase = Phase.CLOCK_FAULT; reason = Reason.CLOCK_INVALID }
            else idle(Reason.RUNTIME_ENDED)
        }
        return view(now)
    }

    /** A fresh local lease is necessary but NEVER sufficient for remote work authorization. */
    fun hasCurrentLease(ticket: Attempt): Boolean {
        val now = advance()
        return now != null && phase == Phase.RUNNING && attempt === ticket
    }

    fun snapshot(): Snapshot = view(advance())

    private fun advance(): Long? {
        if (clockFault) return null
        val now = try { elapsedMillis() } catch (_: RuntimeException) { -1L }
        if (now < 0 || last?.let { now < it } == true) {
            clockFault = true
            if (phase in setOf(Phase.STARTING, Phase.RUNNING, Phase.STOPPING, Phase.STOP_UNCONFIRMED)) {
                phase = Phase.STOP_UNCONFIRMED
            } else { attempt = null; phase = Phase.CLOCK_FAULT }
            reason = Reason.CLOCK_INVALID
            return null
        }
        last = now
        val age = now - since
        when (phase) {
            Phase.PENDING_START -> if (age >= START_WINDOW_MS) idle(Reason.START_EXPIRED)
            Phase.STARTING -> if (age >= START_WINDOW_MS) requireStop(Reason.START_TIMEOUT, now)
            Phase.RUNNING -> if (age >= LEASE_MS) requireStop(Reason.HEARTBEAT_TIMEOUT, now)
            Phase.STOPPING -> if (age >= STOP_WINDOW_MS) transition(Phase.STOP_UNCONFIRMED, Reason.STOP_TIMEOUT, now)
            else -> Unit
        }
        return now
    }

    private fun view(now: Long?): Snapshot {
        val limit = when (phase) {
            Phase.PENDING_START, Phase.STARTING -> START_WINDOW_MS
            Phase.RUNNING -> LEASE_MS
            Phase.STOPPING -> STOP_WINDOW_MS
            else -> 0L
        }
        return Snapshot(phase, reason, phase == Phase.STOPPING || phase == Phase.STOP_UNCONFIRMED,
            phase == Phase.RUNNING && now != null,
            if (now != null && limit > 0) (limit - (now - since)).coerceAtLeast(0) else 0L)
    }
    private fun transition(next: Phase, why: Reason, now: Long) { phase = next; reason = why; since = now }
    private fun requireStop(why: Reason, now: Long) { transition(Phase.STOPPING, why, now) }
    private fun idle(why: Reason) { attempt = null; phase = Phase.IDLE; reason = why }

    companion object {
        const val START_WINDOW_MS = 15_000L
        const val LEASE_MS = 30_000L
        const val STOP_WINDOW_MS = 15_000L
    }
}
