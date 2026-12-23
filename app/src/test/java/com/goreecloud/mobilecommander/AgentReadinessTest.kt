package com.goreecloud.mobilecommander

import org.junit.Test

class AgentReadinessTest {
    @Test fun defaultsDeny() = AgentReadinessCases.defaultsDeny()
    @Test fun allProofsAndFactsRequired() = AgentReadinessCases.allProofsAndFactsRequired()
    @Test fun exhaustiveLaunchAdmission() = AgentReadinessCases.exhaustiveLaunchAdmission()
    @Test fun informationalPowerStatesDoNotGrantOrDeny() = AgentReadinessCases.informationalPowerStatesDoNotGrantOrDeny()
    @Test fun readinessWithoutProofsNeverAdmits() = AgentReadinessCases.readinessWithoutProofsNeverAdmits()
    @Test fun observationsAreIndependent() = AgentReadinessCases.observationsAreIndependent()
    @Test fun snapshotsAreImmutable() = AgentReadinessCases.snapshotsAreImmutable()
    @Test fun providerIndependence() = AgentReadinessCases.providerIndependence()
}
