package com.goreecloud.mobilecommander

import com.goreecloud.mobilecommander.AgentLifecycle.Phase.*
import com.goreecloud.mobilecommander.AgentLifecycle.Reason
import com.goreecloud.mobilecommander.AgentReadiness.Fact.*
import com.goreecloud.mobilecommander.AgentReadiness.Requirement

internal object AgentLifecycleCases {
    private val facts = AgentReadiness.DeviceFacts(YES, NO, NO, NO, NO)
    private val proofs = Requirement.values().associateWith { YES }
    private val healthy = AgentLifecycle.Health(YES, YES, YES, YES)
    private class Fixture(var now: Long = 100L, var failClock: Boolean = false) {
        val c = AgentLifecycle { if (failClock) error("clock unavailable") else now }
        fun ready() { check(c.confirmInitialAbsence(YES).phase == IDLE) }
        fun request(): AgentLifecycle.Attempt = checkNotNull(c.requestStart(facts, proofs))
        fun claim(): AgentLifecycle.Attempt = request().also { check(c.claimStart(it, facts, proofs)) }
        fun running(): AgentLifecycle.Attempt = claim().also { check(c.reportStarted(it, healthy).phase == RUNNING) }
    }
    fun cases(): List<Pair<String, () -> Unit>> = listOf(
        "initial absence unknown" to { val f=Fixture(); check(f.c.snapshot().phase == UNVERIFIED); check(f.c.requestStart(facts,proofs)==null); check(f.c.confirmInitialAbsence(UNKNOWN).phase==UNVERIFIED) },
        "initial absence verified" to { val f=Fixture(); f.ready(); check(!f.c.snapshot().leaseCurrent) },
        "missing owner evidence" to { val f=Fixture(); f.ready(); check(f.c.requestStart(facts,proofs-Requirement.OWNER_INITIATED)==null); check(f.c.snapshot().reason==Reason.START_DENIED) },
        "notification denied" to { val f=Fixture(); f.ready(); check(f.c.requestStart(facts.copy(notificationsEnabled=NO),proofs)==null) },
        "request alone cannot run" to { val f=Fixture(); f.ready(); val t=f.request(); check(f.c.snapshot().phase==PENDING_START); check(!f.c.hasCurrentLease(t)); check(f.c.reportStarted(t,healthy).phase==PENDING_START) },
        "fresh evidence at claim" to { val f=Fixture(); f.ready(); val t=f.request(); check(!f.c.claimStart(t,facts,emptyMap())); check(f.c.snapshot().phase==IDLE); check(!f.c.claimStart(t,facts,proofs)) },
        "stale device facts at claim" to { val f=Fixture(); f.ready(); val t=f.request(); check(!f.c.claimStart(t,facts.copy(backgroundRestricted=UNKNOWN),proofs)) },
        "single use ticket" to { val f=Fixture(); f.ready(); val t=f.claim(); check(!f.c.claimStart(t,facts,proofs)); check(f.c.requestStart(facts,proofs)==null) },
        "forged ticket" to { val f=Fixture(); f.ready(); val t=f.request(); val fake=AgentLifecycle.Attempt(); check(!f.c.claimStart(fake,facts,proofs)); check(f.c.claimStart(t,facts,proofs)) },
        "pending expiry exact boundary" to { val f=Fixture(); f.ready(); val t=f.request(); f.now+=AgentLifecycle.START_WINDOW_MS; check(!f.c.claimStart(t,facts,proofs)); check(f.c.snapshot().reason==Reason.START_EXPIRED) },
        "pending just before expiry" to { val f=Fixture(); f.ready(); val t=f.request(); f.now+=AgentLifecycle.START_WINDOW_MS-1; check(f.c.claimStart(t,facts,proofs)) },
        "cancel unclaimed start" to { val f=Fixture(); f.ready(); val t=f.request(); check(f.c.stop().phase==IDLE); check(!f.c.claimStart(t,facts,proofs)) },
        "starting not lease" to { val f=Fixture(); f.ready(); val t=f.claim(); check(!f.c.hasCurrentLease(t)); check(f.c.snapshot().phase==STARTING) },
        "confirmed start" to { val f=Fixture(); f.ready(); val t=f.running(); check(f.c.hasCurrentLease(t)); check(f.c.snapshot().remainingMillis==AgentLifecycle.LEASE_MS) },
        "unknown notification cannot run" to { val f=Fixture(); f.ready(); val t=f.claim(); check(f.c.reportStarted(t,healthy.copy(notificationPublished=UNKNOWN)).stopRequired); check(!f.c.hasCurrentLease(t)) },
        "unknown stop cannot run" to { val f=Fixture(); f.ready(); val t=f.claim(); check(f.c.reportStarted(t,healthy.copy(localStopAvailable=UNKNOWN)).phase==STOPPING) },
        "runtime proof exhaustive" to { for(a in AgentReadiness.Fact.values()) for(b in AgentReadiness.Fact.values()) for(c in AgentReadiness.Fact.values()) for(d in AgentReadiness.Fact.values()) { val f=Fixture(); f.ready(); val t=f.claim(); val state=f.c.reportStarted(t,AgentLifecycle.Health(a,b,c,d)); check((state.phase==RUNNING)==listOf(a,b,c,d).all{it==YES}) } },
        "start timeout" to { val f=Fixture(); f.ready(); val t=f.claim(); f.now+=AgentLifecycle.START_WINDOW_MS; val s=f.c.reportStarted(t,healthy); check(s.phase==STOPPING && s.reason==Reason.START_TIMEOUT && s.stopRequired) },
        "heartbeat extends current lease" to { val f=Fixture(); f.ready(); val t=f.running(); f.now+=AgentLifecycle.LEASE_MS-1; check(f.c.heartbeat(t,healthy).remainingMillis==AgentLifecycle.LEASE_MS); check(f.c.hasCurrentLease(t)) },
        "late heartbeat never reactivates" to { val f=Fixture(); f.ready(); val t=f.running(); f.now+=AgentLifecycle.LEASE_MS; check(f.c.heartbeat(t,healthy).reason==Reason.HEARTBEAT_TIMEOUT); check(!f.c.hasCurrentLease(t)) },
        "lease expiry on snapshot" to { val f=Fixture(); f.ready(); f.running(); f.now+=AgentLifecycle.LEASE_MS; check(f.c.snapshot().stopRequired) },
        "notification loss" to { val f=Fixture(); f.ready(); val t=f.running(); check(f.c.heartbeat(t,healthy.copy(notificationPublished=NO)).reason==Reason.EVIDENCE_LOST); check(!f.c.hasCurrentLease(t)) },
        "peer revoked" to { val f=Fixture(); f.ready(); val t=f.running(); check(f.c.heartbeat(t,healthy.copy(peerStillTrusted=NO)).stopRequired) },
        "transport unknown" to { val f=Fixture(); f.ready(); val t=f.running(); check(f.c.heartbeat(t,healthy.copy(transportHealthy=UNKNOWN)).stopRequired) },
        "local stop unavailable" to { val f=Fixture(); f.ready(); val t=f.running(); check(f.c.heartbeat(t,healthy.copy(localStopAvailable=NO)).stopRequired) },
        "owner stop during start" to { val f=Fixture(); f.ready(); val t=f.claim(); check(f.c.stop().phase==STOPPING); check(f.c.reportStarted(t,healthy).phase==STOPPING) },
        "owner stop running" to { val f=Fixture(); f.ready(); val t=f.running(); check(f.c.stop().stopRequired); check(!f.c.hasCurrentLease(t)); check(f.c.requestStart(facts,proofs)==null) },
        "failure requires stop" to { val f=Fixture(); f.ready(); val t=f.claim(); check(f.c.reportFailure(t).reason==Reason.RUNTIME_FAILED); check(f.c.snapshot().stopRequired) },
        "stop timeout no false idle" to { val f=Fixture(); f.ready(); val t=f.running(); f.c.stop(); f.now+=AgentLifecycle.STOP_WINDOW_MS; check(f.c.snapshot().phase==STOP_UNCONFIRMED); check(f.c.reportStopped(t,UNKNOWN).stopRequired); check(f.c.requestStart(facts,proofs)==null) },
        "repeated stop cannot extend timeout" to { val f=Fixture(); f.ready(); f.running(); f.c.stop(); f.now+=AgentLifecycle.STOP_WINDOW_MS-1; check(f.c.stop().remainingMillis==1L); f.now++; check(f.c.stop().phase==STOP_UNCONFIRMED) },
        "confirmed late stop" to { val f=Fixture(); f.ready(); val t=f.running(); f.c.stop(); f.now+=AgentLifecycle.STOP_WINDOW_MS; check(f.c.reportStopped(t,YES).phase==IDLE) },
        "unexpected verified runtime exit" to { val f=Fixture(); f.ready(); val t=f.running(); check(f.c.reportStopped(t,YES).phase==IDLE); check(!f.c.hasCurrentLease(t)) },
        "stale callbacks cannot affect replacement" to { val f=Fixture(); f.ready(); val old=f.running(); f.c.stop(); f.c.reportStopped(old,YES); val new=f.running(); f.c.reportStopped(old,YES); f.c.reportFailure(old); f.c.heartbeat(old,AgentLifecycle.Health()); check(f.c.hasCurrentLease(new)); check(!f.c.hasCurrentLease(old)) },
        "negative initial clock fails closed" to { val f=Fixture(-1); check(f.c.confirmInitialAbsence(YES).phase==CLOCK_FAULT); f.now=100; check(f.c.requestStart(facts,proofs)==null) },
        "clock rollback before claim" to { val f=Fixture(); f.ready(); val t=f.request(); f.now--; check(!f.c.claimStart(t,facts,proofs)); check(f.c.snapshot().phase==CLOCK_FAULT) },
        "clock rollback during runtime" to { val f=Fixture(); f.ready(); val t=f.running(); f.now--; check(!f.c.hasCurrentLease(t)); check(f.c.snapshot().phase==STOP_UNCONFIRMED); check(f.c.reportStopped(t,YES).phase==CLOCK_FAULT) },
        "clock exception during runtime" to { val f=Fixture(); f.ready(); val t=f.running(); f.failClock=true; check(f.c.heartbeat(t,healthy).stopRequired); check(!f.c.hasCurrentLease(t)) },
        "near maximum clock value" to { val f=Fixture(Long.MAX_VALUE-1); f.ready(); val t=f.running(); f.now=Long.MAX_VALUE; check(f.c.hasCurrentLease(t)); check(f.c.snapshot().remainingMillis==AgentLifecycle.LEASE_MS-1) },
        "fresh controller cannot adopt old attempt" to { val f=Fixture(); f.ready(); val t=f.running(); val g=Fixture(); check(!g.c.hasCurrentLease(t)); check(g.c.reportStarted(t,healthy).phase==UNVERIFIED) },
        "initial absence cannot reset active attempt" to { val f=Fixture(); f.ready(); val t=f.running(); check(f.c.confirmInitialAbsence(YES).phase==RUNNING); check(f.c.hasCurrentLease(t)) }
    )
    @JvmStatic fun main(args: Array<String>) {
        val tests = cases()
        tests.forEach { (name, test) -> try { test() } catch (e: Throwable) { throw AssertionError(name,e) } }
        println("PASS: ${tests.size} lifecycle scenarios (including 81 runtime evidence combinations)")
    }
}
