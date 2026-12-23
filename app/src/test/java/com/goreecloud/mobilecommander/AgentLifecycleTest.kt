package com.goreecloud.mobilecommander

import org.junit.Test

class AgentLifecycleTest {
    @Test fun lifecycleContract() {
        AgentLifecycleCases.cases().forEach { (name, test) ->
            try { test() } catch (e: Throwable) { throw AssertionError(name, e) }
        }
    }
}
