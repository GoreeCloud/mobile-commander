package com.goreecloud.mobilecommander

import com.goreecloud.mobilecommander.AgentReadiness.Condition
import com.goreecloud.mobilecommander.AgentReadiness.DeviceFacts
import com.goreecloud.mobilecommander.AgentReadiness.Fact
import com.goreecloud.mobilecommander.AgentReadiness.Indicator
import com.goreecloud.mobilecommander.AgentReadiness.Observation
import com.goreecloud.mobilecommander.AgentReadiness.Requirement
import com.goreecloud.mobilecommander.AgentReadiness.Fact.*
import com.goreecloud.mobilecommander.AgentReadiness.Indicator.*
import com.goreecloud.mobilecommander.AgentReadiness.Requirement.*

internal object AgentReadinessCases {
    private val requirements = Requirement.values().toList()
    private val favorable = DeviceFacts(YES, NO, NO, NO, NO)
    private val proofs = requirements.associateWith { YES }
    private fun combinations(n: Int): Sequence<List<Fact>> = if (n == 0) sequenceOf(emptyList())
        else combinations(n - 1).flatMap { tail -> Fact.values().asSequence().map { listOf(it) + tail } }

    fun defaultsDeny() {
        val admission = AgentReadiness.admission(DeviceFacts(), emptyMap())
        check(!admission.eligibleForStartAttempt)
        check(admission.unmet == requirements.toSet())
        check(admission.unresolvedDeviceFacts == setOf(NOTIFICATIONS_ENABLED, BACKGROUND_RESTRICTED))
    }
    fun allProofsAndFactsRequired() {
        check(AgentReadiness.admission(favorable, proofs).eligibleForStartAttempt)
        for (requirement in requirements) {
            for (missing in listOf(NO, UNKNOWN)) {
                val result = AgentReadiness.admission(favorable, proofs + (requirement to missing))
                check(!result.eligibleForStartAttempt && result.unmet == setOf(requirement))
            }
            check(!AgentReadiness.admission(favorable, proofs - requirement).eligibleForStartAttempt)
        }
    }
    fun exhaustiveLaunchAdmission() {
        var checked = 0
        for (values in combinations(requirements.size)) {
            val evidence = requirements.zip(values).toMap()
            for (notify in Fact.values()) for (restricted in Fact.values()) {
                val result = AgentReadiness.admission(favorable.copy(notificationsEnabled = notify,
                    backgroundRestricted = restricted), evidence)
                val expected = values.all { it == YES } && notify == YES && restricted == NO
                check(result.eligibleForStartAttempt == expected)
                check(result.unmet == evidence.filterValues { it != YES }.keys)
                check((NOTIFICATIONS_ENABLED in result.unresolvedDeviceFacts) == (notify != YES))
                check((BACKGROUND_RESTRICTED in result.unresolvedDeviceFacts) == (restricted != NO))
                checked++
            }
        }
        check(checked == 6561)
    }
    fun informationalPowerStatesDoNotGrantOrDeny() {
        for (power in combinations(3)) {
            val facts = favorable.copy(batterySaver = power[0], batteryOptimizationExempt = power[1], lowPowerStandby = power[2])
            check(AgentReadiness.admission(facts, proofs).eligibleForStartAttempt)
            check(!AgentReadiness.admission(facts, emptyMap()).eligibleForStartAttempt)
        }
    }
    fun readinessWithoutProofsNeverAdmits() {
        var checked = 0
        for (facts in combinations(5)) {
            val values = DeviceFacts(facts[0], facts[1], facts[2], facts[3], facts[4])
            val observations = AgentReadiness.observe(values)
            check(observations.map { it.indicator } == Indicator.values().toList())
            check(observations.map { it.fact } == facts)
            check(!AgentReadiness.admission(values, emptyMap()).eligibleForStartAttempt)
            for (observation in observations) {
                val expected = when {
                    observation.fact == UNKNOWN -> Condition.UNKNOWN
                    observation.indicator == BATTERY_OPTIMIZATION_EXEMPT -> Condition.INFORMATIONAL
                    observation.indicator == NOTIFICATIONS_ENABLED -> if (observation.fact == YES) Condition.FAVORABLE else Condition.ATTENTION
                    else -> if (observation.fact == NO) Condition.FAVORABLE else Condition.ATTENTION
                }
                check(observation.condition == expected)
            }
            checked++
        }
        check(checked == 243)
    }
    fun observationsAreIndependent() {
        val report = AgentReadiness.observe(DeviceFacts(YES, YES, UNKNOWN, NO, YES)).associateBy { it.indicator }
        check(report.getValue(NOTIFICATIONS_ENABLED).condition == Condition.FAVORABLE)
        check(report.getValue(BACKGROUND_RESTRICTED).condition == Condition.ATTENTION)
        check(report.getValue(BATTERY_SAVER).condition == Condition.UNKNOWN)
        check(report.getValue(BATTERY_OPTIMIZATION_EXEMPT).condition == Condition.INFORMATIONAL)
        check(report.getValue(LOW_POWER_STANDBY).condition == Condition.ATTENTION)
    }
    fun snapshotsAreImmutable() {
        val evidence = proofs.toMutableMap()
        evidence[LOCAL_STOP_VERIFIED] = UNKNOWN
        val result = AgentReadiness.admission(DeviceFacts(), evidence)
        evidence[LOCAL_STOP_VERIFIED] = YES
        check(LOCAL_STOP_VERIFIED in result.unmet)
        try { (result.unmet as MutableSet<Requirement>).clear(); error("Mutable unmet proofs") }
        catch (_: UnsupportedOperationException) {}
        try { (result.unresolvedDeviceFacts as MutableSet<Indicator>).clear(); error("Mutable device facts") }
        catch (_: UnsupportedOperationException) {}
        try { (AgentReadiness.observe(favorable) as MutableList<Observation>).clear(); error("Mutable observations") }
        catch (_: UnsupportedOperationException) {}
    }
    fun providerIndependence() {
        // The requirement set concerns the owner, peer, transport and OS only;
        // no ChatGPT, GoreeCloud AI or account-plan dependency is a launch proof.
        check(requirements.toSet() == setOf(OWNER_INITIATED, SERVICE_TYPE_QUALIFIED,
            NOTIFICATION_PATH_QUALIFIED, LOCAL_STOP_VERIFIED, TRUSTED_PEER_ENROLLED, TRANSPORT_QUALIFIED))
    }
    @JvmStatic fun main(args: Array<String>) {
        val cases = listOf(::defaultsDeny, ::allProofsAndFactsRequired, ::exhaustiveLaunchAdmission,
            ::informationalPowerStatesDoNotGrantOrDeny, ::readinessWithoutProofsNeverAdmits,
            ::observationsAreIndependent, ::snapshotsAreImmutable, ::providerIndependence)
        cases.forEach { it() }
        println("PASS: ${cases.size} readiness test groups (6,561 launch combinations and 243 device fact combinations)")
    }
}
