package com.goreecloud.mobilecommander

import com.goreecloud.mobilecommander.core.DiagnosticPolicy.Capability.*
import org.junit.Assert.*
import org.junit.Test

class LocalConsentSessionTest {
    private class TestClock(var time: Long = 1000L) {
        fun session() = LocalConsentSession { time }
    }
    @Test fun requiresApprovalAndNeverCallsDeniedCollector() {
        val session = TestClock().session()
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
        val session = TestClock().session()
        session.approve(setOf(STORAGE_SUMMARY))
        session.stop()
        assertNull(session.read(STORAGE_SUMMARY) { error("must not collect") })
    }
    @Test fun expiresAtBoundary() {
        val clock = TestClock()
        val session = clock.session()
        session.approve(setOf(DEVICE_INFO))
        clock.time += 59_999L
        assertEquals("ok", session.read(DEVICE_INFO) { "ok" })
        clock.time += 1L
        assertNull(session.read(DEVICE_INFO) { error("must not collect") })
    }
    @Test fun approvalReplacesNotExpandsGrant() {
        val session = TestClock().session()
        session.approve(setOf(BATTERY_STATUS))
        session.approve(setOf(DEVICE_INFO))
        assertNull(session.read(BATTERY_STATUS) { error("must not collect") })
        assertEquals("ok", session.read(DEVICE_INFO) { "ok" })
    }
    @Test fun emptyApprovalClearsPreviousGrant() {
        val session = TestClock().session()
        session.approve(setOf(BATTERY_STATUS))
        try { session.approve(emptySet()); fail("empty approval accepted") }
        catch (_: IllegalArgumentException) {}
        assertNull(session.read(BATTERY_STATUS) { error("must not collect") })
    }
    @Test fun clockRegressionRevokesRatherThanExtendingConsent() {
        val clock = TestClock()
        val session = clock.session()
        assertTrue(session.approve(setOf(DEVICE_INFO)))
        clock.time += 1000L
        assertEquals("ok", session.read(DEVICE_INFO) { "ok" })
        clock.time--
        assertNull(session.read(DEVICE_INFO) { error("must not collect") })
        clock.time += 2000L
        assertEquals(0L, session.remainingMillis())
    }
    @Test fun expiredGrantCannotRevive() {
        val clock = TestClock()
        val session = clock.session()
        session.approve(setOf(DEVICE_INFO))
        clock.time += 60_000L
        assertEquals(0L, session.remainingMillis())
        clock.time -= 59_000L
        assertNull(session.read(DEVICE_INFO) { error("must not collect") })
    }
    @Test fun invalidInitialClockFailsClosed() {
        val session = TestClock(-1L).session()
        assertFalse(session.approve(setOf(DEVICE_INFO)))
        assertNull(session.read(DEVICE_INFO) { error("must not collect") })
    }
    @Test fun expiredDuringCollectionDiscardsResult() {
        val clock = TestClock()
        val session = clock.session()
        session.approve(setOf(DEVICE_INFO))
        clock.time += 59_999L
        assertNull(session.read(DEVICE_INFO) { clock.time++; "late" })
    }
    @Test fun stopDuringCollectionDiscardsResult() {
        val session = TestClock().session()
        session.approve(setOf(DEVICE_INFO))
        assertNull(session.read(DEVICE_INFO) { session.stop(); "stale" })
    }
    @Test fun reapprovalDuringCollectionDiscardsOldResult() {
        val session = TestClock().session()
        session.approve(setOf(DEVICE_INFO))
        assertNull(session.read(DEVICE_INFO) { session.approve(setOf(DEVICE_INFO)); "old" })
        assertEquals("new", session.read(DEVICE_INFO) { "new" })
    }
    @Test fun largeMonotonicClockDoesNotOverflow() {
        val clock = TestClock(Long.MAX_VALUE - 1L)
        val session = clock.session()
        assertTrue(session.approve(setOf(DEVICE_INFO)))
        clock.time = Long.MAX_VALUE
        assertEquals(59_999L, session.remainingMillis())
        clock.time = 0L
        assertNull(session.read(DEVICE_INFO) { error("must not collect") })
    }
}
