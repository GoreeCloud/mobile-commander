package com.goreecloud.mobilecommander

import java.util.Collections

/**
 * Provider-neutral, local policy only. A favorable result is not Android OS
 * admission, authenticated pairing, a running service, or remote permission.
 * No AI provider, network access, credentials, or persistence is needed.
 */
internal object AgentReadiness {
    enum class Fact { YES, NO, UNKNOWN }
    enum class Condition { FAVORABLE, ATTENTION, INFORMATIONAL, UNKNOWN }
    enum class Indicator {
        NOTIFICATIONS_ENABLED, BACKGROUND_RESTRICTED, BATTERY_SAVER,
        BATTERY_OPTIMIZATION_EXEMPT, LOW_POWER_STANDBY
    }
    enum class Requirement {
        OWNER_INITIATED, SERVICE_TYPE_QUALIFIED, NOTIFICATION_PATH_QUALIFIED,
        LOCAL_STOP_VERIFIED, TRUSTED_PEER_ENROLLED, TRANSPORT_QUALIFIED
    }
    data class DeviceFacts(
        val notificationsEnabled: Fact = Fact.UNKNOWN,
        val backgroundRestricted: Fact = Fact.UNKNOWN,
        val batterySaver: Fact = Fact.UNKNOWN,
        val batteryOptimizationExempt: Fact = Fact.UNKNOWN,
        val lowPowerStandby: Fact = Fact.UNKNOWN
    )
    data class Observation(val indicator: Indicator, val fact: Fact, val condition: Condition)
    data class Admission(val eligibleForStartAttempt: Boolean, val unmet: Set<Requirement>,
        val unresolvedDeviceFacts: Set<Indicator>)

    /** Each indicator is independent; no aggregate "online" or readiness claim. */
    fun observe(facts: DeviceFacts): List<Observation> = Collections.unmodifiableList(listOf(
        observation(Indicator.NOTIFICATIONS_ENABLED, facts.notificationsEnabled, Fact.YES),
        observation(Indicator.BACKGROUND_RESTRICTED, facts.backgroundRestricted, Fact.NO),
        observation(Indicator.BATTERY_SAVER, facts.batterySaver, Fact.NO),
        // Non-exempt is normal on Android. Neither state is a guarantee of uptime.
        Observation(Indicator.BATTERY_OPTIMIZATION_EXEMPT, facts.batteryOptimizationExempt,
            if (facts.batteryOptimizationExempt == Fact.UNKNOWN) Condition.UNKNOWN else Condition.INFORMATIONAL),
        observation(Indicator.LOW_POWER_STANDBY, facts.lowPowerStandby, Fact.NO)
    ))

    /**
     * Future launch boundary: every required proof must be explicitly YES.
     * The preview supplies no proofs. Notification denial and background
     * restriction are conservative product-level blockers, not universal OS rules.
     * Battery saver/optimization/standby are informational, not reasons to bypass OS policy.
     * A caller must still revalidate all facts at start and handle platform refusal.
     */
    fun admission(facts: DeviceFacts, evidence: Map<Requirement, Fact>): Admission {
        val unmet = Requirement.values().filterTo(linkedSetOf()) { evidence[it] != Fact.YES }
        val unresolved = linkedSetOf<Indicator>()
        if (facts.notificationsEnabled != Fact.YES) unresolved.add(Indicator.NOTIFICATIONS_ENABLED)
        if (facts.backgroundRestricted != Fact.NO) unresolved.add(Indicator.BACKGROUND_RESTRICTED)
        return Admission(unmet.isEmpty() && unresolved.isEmpty(),
            Collections.unmodifiableSet(unmet), Collections.unmodifiableSet(unresolved))
    }

    private fun observation(indicator: Indicator, actual: Fact, favorable: Fact) = Observation(
        indicator, actual, when (actual) {
            Fact.UNKNOWN -> Condition.UNKNOWN
            favorable -> Condition.FAVORABLE
            else -> Condition.ATTENTION
        }
    )
}
