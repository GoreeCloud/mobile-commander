package com.goreecloud.mobilecommander

import org.junit.Test

class AgentServiceBoundaryTest {
    @Test fun serviceBoundaryContract() {
        AgentServiceBoundaryCases.cases().forEach { (name, test) ->
            try { test() } catch (e: Throwable) { throw AssertionError(name, e) }
        }
    }
}
