package com.goreecloud.mobilecommander

import com.goreecloud.mobilecommander.AgentLifecycle.Phase
import com.goreecloud.mobilecommander.AgentReadiness.Fact
import com.goreecloud.mobilecommander.AgentReadiness.Requirement
import com.goreecloud.mobilecommander.AgentPlatformPort.RuntimeObservation
import com.goreecloud.mobilecommander.AgentPlatformPort.AdmissionEvidence
import com.goreecloud.mobilecommander.AgentServiceBoundary.StartResult

internal object AgentServiceBoundaryCases {
    private val facts = AgentReadiness.DeviceFacts(Fact.YES, Fact.NO, Fact.NO, Fact.NO, Fact.NO)
    private val evidence = AdmissionEvidence(facts, Requirement.values().associateWith { Fact.YES })
    private val healthy = AgentLifecycle.Health(Fact.YES, Fact.YES, Fact.YES, Fact.YES)
    private class Port : AgentPlatformPort {
        var observation: RuntimeObservation = RuntimeObservation.Absent
        var admission: AdmissionEvidence = evidence
        var nextAdmission: AdmissionEvidence? = null
        var dispatchError = false
        var probeError = false
        var admissionError = false
        var stopError = false
        var attempts = 0
        var stops = 0
        var probes = 0
        var admissionReads = 0
        var last: AgentLifecycle.Attempt? = null
        var startHook: (() -> Unit)? = null
        override fun observeRuntime(): RuntimeObservation {
            probes++
            if (probeError) error("probe unavailable")
            return observation
        }
        override fun observeAdmission(): AdmissionEvidence {
            admissionReads++
            if (admissionError) error("admission unavailable")
            return admission.also { nextAdmission?.let { admission = it; nextAdmission = null } }
        }
        override fun dispatchStart(attempt: AgentLifecycle.Attempt) {
            attempts++
            last = attempt
            observation = RuntimeObservation.Unknown
            startHook?.invoke()
            if (dispatchError) error("dispatch failed after possible launch")
        }
        override fun quiesceOwnedRuntime() {
            stops++
            if (stopError) error("stop failed")
        }
        fun present(health: AgentLifecycle.Health = healthy) {
            observation = RuntimeObservation.Present(checkNotNull(last), health)
        }
    }
    private class Fixture {
        var now = 100L
        val port = Port()
        val boundary = AgentServiceBoundary({ now }, port)
        fun requested() { check(boundary.ownerStart() == StartResult.DISPATCH_REQUESTED) }
        fun running() { requested(); port.present(); check(boundary.poll().currentLifecycleLease) }
        fun absent() { port.observation = RuntimeObservation.Absent; check(boundary.poll().absenceVerified) }
    }
    fun cases(): List<Pair<String, () -> Unit>> = listOf(
        "construction makes no platform calls" to { val f=Fixture(); check(f.port.probes==0 && f.port.attempts==0 && f.port.stops==0); check(f.boundary.currentStatus().lifecycle.phase==Phase.UNVERIFIED) },
        "fresh absence enables idle" to { val f=Fixture(); val s=f.boundary.poll(); check(s.absenceVerified && s.lifecycle.phase==Phase.IDLE && !s.currentLifecycleLease) },
        "initial unknown requires cleanup" to { val f=Fixture(); f.port.observation=RuntimeObservation.Unknown; check(f.boundary.ownerStart()==StartResult.DENIED); check(f.port.stops==1 && f.port.attempts==0) },
        "initial orphan cannot be adopted" to { val f=Fixture(); f.port.observation=RuntimeObservation.Present(AgentLifecycle.Attempt(),healthy); val s=f.boundary.poll(); check(s.cleanupRequired && !s.currentLifecycleLease && f.port.stops==1) },
        "cleanup cannot be cleared by successful stop call" to { val f=Fixture(); f.port.observation=RuntimeObservation.Unknown; f.boundary.poll(); check(f.boundary.currentStatus().cleanupRequired); check(f.boundary.ownerStart()==StartResult.DENIED) },
        "absence permits new explicit start after orphan" to { val f=Fixture(); f.port.observation=RuntimeObservation.Present(null,healthy); f.boundary.poll(); f.absent(); check(f.port.attempts==0); f.requested(); check(f.port.attempts==1) },
        "missing admission proof denies dispatch" to { val f=Fixture(); f.port.admission=evidence.copy(requirements=emptyMap()); check(f.boundary.ownerStart()==StartResult.DENIED && f.port.attempts==0) },
        "admission exceptions deny dispatch" to { val f=Fixture(); f.port.admissionError=true; check(f.boundary.ownerStart()==StartResult.DENIED && f.port.attempts==0) },
        "second admission refresh denies changed evidence" to { val f=Fixture(); f.port.nextAdmission=evidence.copy(requirements=evidence.requirements-Requirement.LOCAL_STOP_VERIFIED); check(f.boundary.ownerStart()==StartResult.DENIED); check(f.port.admissionReads==2 && f.port.attempts==0) },
        "dispatch requests but never confirms operation" to { val f=Fixture(); f.requested(); val s=f.boundary.currentStatus(); check(s.lifecycle.phase==Phase.STARTING && !s.currentLifecycleLease && !s.absenceVerified) },
        "unknown during startup does not grant lease" to { val f=Fixture(); f.requested(); val s=f.boundary.poll(); check(s.lifecycle.phase==Phase.STARTING && !s.currentLifecycleLease && f.port.stops==0) },
        "duplicate start is denied" to { val f=Fixture(); f.requested(); check(f.boundary.ownerStart()==StartResult.DENIED && f.port.attempts==1) },
        "dispatch exception requires stop" to { val f=Fixture(); f.port.dispatchError=true; check(f.boundary.ownerStart()==StartResult.DISPATCH_FAILED); val s=f.boundary.currentStatus(); check(s.cleanupRequired && !s.currentLifecycleLease && f.port.stops>=1) },
        "slow dispatch triggers immediate shutdown" to { val f=Fixture(); f.port.startHook={ f.now+=AgentLifecycle.START_WINDOW_MS }; check(f.boundary.ownerStart()==StartResult.DISPATCH_FAILED); check(f.port.stops==1 && f.boundary.currentStatus().cleanupRequired) },
        "startup confirmed by matching observation" to { val f=Fixture(); f.running(); check(f.boundary.currentStatus().lifecycle.phase==Phase.RUNNING) },
        "foreign observed instance is quiesced" to { val f=Fixture(); f.requested(); f.port.observation=RuntimeObservation.Present(AgentLifecycle.Attempt(),healthy); val s=f.boundary.poll(); check(s.cleanupRequired && !s.currentLifecycleLease && f.port.stops==1) },
        "missing notification revokes before shutdown" to { val f=Fixture(); f.running(); f.port.present(healthy.copy(notificationPublished=Fact.NO)); val s=f.boundary.poll(); check(s.cleanupRequired && !s.currentLifecycleLease && f.port.stops==1) },
        "unknown runtime after confirmed start fails closed" to { val f=Fixture(); f.running(); f.port.observation=RuntimeObservation.Unknown; check(f.boundary.poll().cleanupRequired && f.port.stops==1) },
        "runtime probe exception fails closed" to { val f=Fixture(); f.running(); f.port.probeError=true; val s=f.boundary.poll(); check(!s.currentLifecycleLease && s.cleanupRequired) },
        "fresh observation renews lease" to { val f=Fixture(); f.running(); f.now+=AgentLifecycle.LEASE_MS-1; check(f.boundary.poll().lifecycle.remainingMillis==AgentLifecycle.LEASE_MS) },
        "status does not refresh lease" to { val f=Fixture(); f.running(); f.now+=AgentLifecycle.LEASE_MS-1; check(f.boundary.currentStatus().lifecycle.remainingMillis==1L); f.now++; check(!f.boundary.currentStatus().currentLifecycleLease && f.port.stops==1) },
        "late good evidence cannot revive lease" to { val f=Fixture(); f.running(); f.now+=AgentLifecycle.LEASE_MS; check(f.boundary.poll().cleanupRequired && f.port.stops==1) },
        "late startup evidence cannot revive expired attempt" to { val f=Fixture(); f.requested(); f.now+=AgentLifecycle.START_WINDOW_MS; f.port.present(); check(f.boundary.poll().cleanupRequired && f.port.stops==1) },
        "owner stop revokes even when platform refuses" to { val f=Fixture(); f.running(); f.port.stopError=true; val s=f.boundary.ownerStop(); check(s.cleanupRequired && s.stopDispatchFailed && !s.currentLifecycleLease) },
        "stop retries preserve original deadline" to { val f=Fixture(); f.running(); f.boundary.ownerStop(); f.now+=AgentLifecycle.STOP_WINDOW_MS-1; check(f.boundary.poll().lifecycle.remainingMillis==1L); f.now++; check(f.boundary.poll().lifecycle.phase==Phase.STOP_UNCONFIRMED && f.port.stops>=3) },
        "stop failure recovered only with absence" to { val f=Fixture(); f.running(); f.port.stopError=true; f.boundary.ownerStop(); f.port.stopError=false; check(f.boundary.poll().cleanupRequired); f.absent(); val s=f.boundary.currentStatus(); check(!s.cleanupRequired && !s.stopDispatchFailed && s.lifecycle.phase==Phase.IDLE) },
        "actual absence ends active lease without restart" to { val f=Fixture(); f.running(); f.absent(); check(f.boundary.currentStatus().lifecycle.phase==Phase.IDLE && f.port.attempts==1) },
        "old runtime after new attempt requires cleanup" to { val f=Fixture(); f.running(); val old=f.port.last; f.boundary.ownerStop(); f.absent(); f.requested(); f.port.observation=RuntimeObservation.Present(old,healthy); check(f.boundary.poll().cleanupRequired && !f.boundary.currentStatus().currentLifecycleLease) },
        "clock fault during runtime requires cleanup" to { val f=Fixture(); f.running(); f.now--; check(f.boundary.poll().cleanupRequired); f.absent(); check(f.boundary.ownerStart()==StartResult.DENIED) },
        "foreign thread rejected before platform call" to { val f=Fixture(); var rejected=false; val t=Thread { try { f.boundary.poll() } catch (_: IllegalStateException) { rejected=true } }; t.start(); t.join(); check(rejected && f.port.probes==0) },
        "reentrant dispatch is rejected and stopped" to { val f=Fixture(); f.port.startHook={ f.boundary.ownerStart() }; check(f.boundary.ownerStart()==StartResult.DISPATCH_FAILED); check(f.port.attempts==1 && f.port.stops==1 && f.boundary.currentStatus().cleanupRequired) },
        "no automatic restart after multiple absence observations" to { val f=Fixture(); repeat(5){ f.boundary.poll() }; check(f.port.attempts==0 && f.port.stops==0) }
    )
    @JvmStatic fun main(args: Array<String>) {
        val tests = cases()
        tests.forEach { (name, test) -> try { test() } catch (e: Throwable) { throw AssertionError(name,e) } }
        println("PASS: ${tests.size} service boundary scenarios")
    }
}
