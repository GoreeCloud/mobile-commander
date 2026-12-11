package com.goreecloud.mobilecommander

import com.goreecloud.mobilecommander.core.DiagnosticPolicy.Capability.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class LocalConsentSessionTest {
    private class TestClock(var time: Instant = Instant.parse("2026-01-01T00:00:00Z")) : Clock() {
        override fun instant() = time
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
    }
    @Test fun requiresApprovalAndNeverCallsDeniedCollector() {
        val session = LocalConsentSession()
        var calls = 0
        assertNull(session.read(BATTERY_STATUS) { calls++; "unexpected" })
        assertEquals(0, calls)
        session.approve(setOf(BATTERY_STATUS))
        assertNull(session.read(DEVICE_INFO) { calls++; "unexpected" })
        assertEquals(0, calls)
        assertEquals("ok", session.read(BATTERY_STATUS) { calls++; "ok" })
        assertEquals(1, calls)
    }
    @Test fun stopsAndDoesNotCollectAgain() {
        val session = LocalConsentSession()
        session.approve(setOf(STORAGE_SUMMARY))
        session.stop()
        assertNull(session.read(STORAGE_SUMMARY) { error("must not collect") })
    }
    @Test fun expiresAtBoundary() {
        val clock = TestClock()
        val session = LocalConsentSession(clock)
        session.approve(setOf(DEVICE_INFO))
        clock.time = clock.time.plusSeconds(59)
        assertEquals("ok", session.read(DEVICE_INFO) { "ok" })
        clock.time = clock.time.plusSeconds(1)
        assertNull(session.read(DEVICE_INFO) { error("must not collect") })
    }
    @Test fun approvalReplacesNotExpandsGrant() {
        val session = LocalConsentSession()
        session.approve(setOf(BATTERY_STATUS))
        session.approve(setOf(DEVICE_INFO))
        assertNull(session.read(BATTERY_STATUS) { error("must not collect") })
        assertEquals("ok", session.read(DEVICE_INFO) { "ok" })
    }
    @Test fun emptyApprovalClearsPreviousGrant() {
        val session = LocalConsentSession()
        session.approve(setOf(BATTERY_STATUS))
        try { session.approve(emptySet()); fail("empty approval accepted") }
        catch (_: IllegalArgumentException) {}
        assertNull(session.read(BATTERY_STATUS) { error("must not collect") })
    }
}
