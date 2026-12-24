package com.goreecloud.mobilecommander

import com.goreecloud.mobilecommander.RemoteAgent.State
import com.goreecloud.mobilecommander.core.DiagnosticPolicy.Capability
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class RemoteAgentTest {
    private var now = 0L
    private val states = mutableListOf<State>()
    private val pauses = mutableListOf<Long>()
    private val answers = mutableListOf<Triple<String, String, String>>()
    private val read = mutableListOf<Capability>()

    /** Each step is one call to the hub. The owner stops when the steps run out. */
    private inner class Hub(private vararg val steps: () -> HubConnection.Message?) : HubConnection {
        lateinit var grant: RemoteGrant
        var step = 0
        var closed = false
        var hellos = 0
        /** Fails like the coming call would, so each failing step happens at the greeting. */
        override fun hello() {
            hellos++
            failures[step]?.let { step++; throw it }
        }
        private val failures = mutableMapOf<Int, IOException>()
        fun failing(at: Int, error: IOException) = apply { failures[at] = error }
        val known = mutableListOf<String?>()
        var confirms: () -> Boolean = { false }
        val offers = mutableListOf<String>()
        override fun offer(key: String): Boolean { offers += key; return confirms() }
        override fun next(known: String?): HubConnection.Message? {
            this.known += known
            if (step == steps.size) { grant.stop(); return null }
            return steps[step++]()
        }
        override fun answer(id: String, status: String, text: String) { answers += Triple(id, status, text) }
        override fun close() { closed = true }
    }

    private fun run(hub: Hub, allowed: Set<Capability> = setOf(Capability.BATTERY_STATUS), limit: Long? = null,
                    collect: (Capability) -> String = { "80%" }) {
        hub.grant = RemoteGrant(allowed, limit) { now }
        RemoteAgent(hub, hub.grant, collect, states::add, read::add, pauses::add).run()
        assertTrue(hub.closed)
    }
    private fun ask(what: String): () -> HubConnection.Question? = { HubConnection.Question("id", what) }

    @Test fun answersOnlyWhatTheOwnerAllowed() {
        run(Hub(ask("battery"), ask("storage"), ask("shell"), ask("BATTERY_STATUS")))
        assertEquals(listOf("ok", "denied", "denied", "denied"), answers.map { it.second })
        assertEquals("80%", answers[0].third)
        assertTrue(answers.drop(1).all { it.third.isEmpty() })
        assertEquals(listOf(Capability.BATTERY_STATUS), read)
    }

    @Test fun stoppingWhileReadingSendsNothing() {
        val hub = Hub(ask("battery"))
        run(hub) { hub.grant.stop(); "80%" }
        assertTrue(answers.isEmpty())
        assertTrue(read.isEmpty())
    }

    @Test fun questionThatArrivesAfterStoppingIsNotRead() {
        lateinit var hub: Hub
        hub = Hub({ hub.grant.stop(); HubConnection.Question("id", "battery") })
        run(hub) { error("read after stop") }
        assertTrue(answers.isEmpty())
        assertEquals(listOf(State.CONNECTED), states)
    }

    @Test fun timeLimitEndsAccessEvenIfTheClockMovesBack() {
        run(Hub({ now = 1_000; null }, ask("battery")), limit = 1_000)
        assertTrue(answers.isEmpty())
        val grant = RemoteGrant(setOf(Capability.BATTERY_STATUS), 1_000) { now }
        assertTrue(grant.permits(Capability.BATTERY_STATUS))
        assertFalse(grant.permits(Capability.DEVICE_INFO))
        now = 0
        assertFalse(grant.permits(Capability.BATTERY_STATUS))
    }

    /** Only the owner's app calls these. What the hub asks can never widen the grant. */
    @Test fun theOwnerCanChangeTheGrantUntilItEnds() {
        val grant = RemoteGrant(setOf(Capability.BATTERY_STATUS), 1_000) { now }
        grant.allow(setOf(Capability.DEVICE_INFO))
        assertFalse(grant.permits(Capability.BATTERY_STATUS))
        assertTrue(grant.permits(Capability.DEVICE_INFO))
        now = 900
        grant.limit(1_000)
        now = 1_899
        assertTrue(grant.active())
        now = 1_900
        assertFalse(grant.active())
        grant.limit(null)
        grant.allow(Capability.values().toSet())
        assertFalse(grant.active())
        now = 1_000
        assertFalse(grant.permits(Capability.DEVICE_INFO))
        val stopped = RemoteGrant(setOf(Capability.BATTERY_STATUS), null) { now }
        stopped.stop()
        stopped.limit(null)
        assertFalse(stopped.permits(Capability.BATTERY_STATUS))
    }

    @Test fun takingBackADetailWhileItIsReadSendsNothing() {
        val hub = Hub(ask("battery"))
        run(hub) { hub.grant.allow(emptySet()); "80%" }
        assertTrue(answers.isEmpty())
        assertTrue(read.isEmpty())
    }

    @Test fun failedReadIsReportedWithoutDetails() {
        run(Hub(ask("battery"))) { throw IllegalStateException("private detail") }
        assertEquals(Triple("id", "failed", ""), answers.single())
        assertTrue(read.isEmpty())
    }

    @Test fun keepsTryingMoreSlowlyWhileOffline() {
        val hub = Hub({ null }, { null }, { null }, { null }, { null }, { null }, { null }, { throw IOException() })
        repeat(6) { hub.failing(it, IOException()) }
        run(hub)
        assertEquals(listOf(5_000L, 10_000L, 20_000L, 40_000L, 60_000L, 60_000L, 250L, 5_000L), pauses)
        assertEquals(List(6) { State.UNREACHABLE } + listOf(State.CONNECTED, State.UNREACHABLE, State.CONNECTED), states)
    }

    @Test fun wrongHubEndsAtOnce() {
        run(Hub(ask("battery"), ask("battery")).failing(0, HubConnection.WrongHub()))
        assertEquals(listOf(State.WRONG_HUB), states)
        assertTrue(answers.isEmpty())
    }

    @Test fun waitsForApprovalAndGreetsOncePerConnection() {
        val hub = Hub({ null }, ask("battery"), { throw HubConnection.NotApproved() }, { null })
            .failing(0, HubConnection.NotApproved())
        run(hub)
        assertEquals(listOf(State.NOT_APPROVED, State.CONNECTED, State.NOT_APPROVED, State.CONNECTED), states)
        assertEquals("ok", answers.single().second)
        assertEquals(3, hub.hellos)
    }

    @Test fun pairingCodeAcceptsOnlyAPrivateAddressAndACertificate() {
        val hub = checkNotNull(RemoteHub.parse(" ${CODE.take(60)}\n${CODE.drop(60)} "))
        assertEquals("127.0.0.1:8455", hub.address)
        assertEquals(CODE, hub.code)
        listOf("100.64.0.9:8455", "10.1.2.3:1", "172.31.0.1:1", "192.168.0.1:65535").forEach {
            assertNotNull(it, RemoteHub.parse(CODE.replace("127.0.0.1:8455", it)))
        }
        listOf("8.8.8.8:8455", "100.128.0.1:1", "172.32.0.1:1", "192.169.0.1:1", "10.1.2.256:1", "10.1.2.3:0",
            "10.1.2.3:65536", "10.1.2.3", "example.com:8455", "10.1.2.3:1/x", "u@10.1.2.3:1").forEach {
            assertNull(it, RemoteHub.parse(CODE.replace("127.0.0.1:8455", it)))
        }
        listOf("", "mc1", CODE.replace("mc1", "mc2"), CODE.dropLast(40), "$CODE|x", "mc1|127.0.0.1:1|!!", "mc1|127.0.0.1:1|",
            CODE + "A".repeat(5_000)).forEach { assertNull(it, RemoteHub.parse(it)) }
    }

    /** The hub's own test computes the same code for the same bytes. */
    @Test fun checkCodeMatchesTheHub() {
        assertEquals(EXPECTED, checkCode("phone".toByteArray()))
    }

    private fun approve(hub: Hub, key: () -> String?): Pair<List<Boolean>, List<Int>> {
        val told = mutableListOf<Boolean>()
        val counts = mutableListOf<Int>()
        hub.grant = RemoteGrant(emptySet(), null) { now }
        RemoteAgent(hub, hub.grant, { "" }, states::add, read::add, pauses::add, key, told::add, counts::add).run()
        return told to counts
    }

    @Test fun approverHearsAboutChangesOnlyOnceConfirmed() {
        val hub = Hub({ null }, { HubConnection.Changes("a1", 2) }, { null }, { HubConnection.Changes("none", 0) }, { null })
        hub.confirms = { hub.offers.size > 1 }
        val (told, counts) = approve(hub) { "key" }
        assertEquals(listOf(false, true), told)
        assertEquals(listOf(null, "none", "a1", "a1", "none"), hub.known.take(5))
        assertEquals(listOf(2, 0), counts)
        assertEquals(2, hub.offers.size) // once confirmed, not again on the same connection
    }

    @Test fun withoutApprovalsTheHubIsAskedAsBefore() {
        val hub = Hub({ null })
        assertEquals(emptyList<Boolean>() to emptyList<Int>(), approve(hub) { null })
        assertTrue(hub.offers.isEmpty())
        assertTrue(hub.known.all { it == null })
    }

    @Test fun anOlderHubWithoutApprovalsStillWorks() {
        val hub = Hub({ null })
        hub.confirms = { throw HubConnection.Unsupported() }
        assertEquals(listOf(false), approve(hub) { "key" }.first.distinct())
        assertEquals(listOf(State.CONNECTED), states)
    }

    @Test fun endingApprovalsStopsTheNews() {
        var key: String? = "key"
        val hub = Hub({ HubConnection.Changes("a1", 1) }, { key = null; null }, { null })
        hub.confirms = { true }
        assertEquals(listOf(1, 0), approve(hub) { key }.second)
        assertNull(hub.known.last())
    }

    companion object {
        /** A throwaway hub made only for this test. Its private key was never kept. */
        const val CODE = "mc1|127.0.0.1:8455|MIIBgjCCASigAwIBAgIQALh-x6h6F75u9r_apz3KSTAKBggqhkjOPQQDAjAfMR0wGwYDVQQDExRNb2JpbGUgQ29tbWFuZGVyIGh1YjAeFw0yNjEyMjMxODMzMTJaFw0yOTEyMjMxOTMzMTJaMB8xHTAbBgNVBAMTFE1vYmlsZSBDb21tYW5kZXIgaHViMFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAELexv079aC-R7hdP1vR_T6vVHOC7YlBXE8tQhyOgB56SUO8nCmxvqs_9-ZapI6r8o2vEKnuZFHCKHL-N22ASVLaNGMEQwDgYDVR0PAQH_BAQDAgeAMBMGA1UdJQQMMAoGCCsGAQUFBwMBMAwGA1UdEwEB_wQCMAAwDwYDVR0RBAgwBocEfwAAATAKBggqhkjOPQQDAgNIADBFAiBknZnUrUfXTSc7wcZmdVE5UA2XNtvoI756UsOMcsAsqQIhAPJrKHbwzod8QvC3mNmrA-OKVHs5wv4tUvGDU88lC5Vx"
        const val EXPECTED = "IVLJ3-JL7JN-57I4W-XVBSO-6R4BI"
    }
}
