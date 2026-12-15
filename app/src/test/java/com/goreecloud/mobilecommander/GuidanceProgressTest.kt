package com.goreecloud.mobilecommander

import org.junit.Assert.*
import org.junit.Test

class GuidanceProgressTest {
    @Test fun freshProfileStartsAtWelcome() {
        val p = GuidanceProgress.restore(null, null)
        assertEquals(0, p.step)
        assertFalse(p.complete)
        assertFalse(p.tipsDismissed)
    }
    @Test fun explicitCompletionAndBoundedNavigation() {
        val start = GuidanceProgress.restore(0, false)
        assertEquals(start, start.back())
        val middle = start.advance()
        assertEquals(start, middle.back())
        assertFalse(middle.advance().complete)
        val done = middle.advance().advance()
        assertTrue(done.complete)
        assertEquals(done, done.advance())
        assertEquals(done, done.back())
    }
    @Test fun interruptedAndReturningUsersRestoreProgress() {
        assertEquals(2, GuidanceProgress.restore(2, false).step)
        assertTrue(GuidanceProgress.restore(3, true).complete)
        assertTrue(GuidanceProgress.restore(3, true).tipsDismissed)
    }
    @Test fun malformedPreferencesRecoverSafely() {
        for (bad in listOf(-1, 4, Int.MAX_VALUE, "3", 3L, true)) {
            assertEquals(0, GuidanceProgress.restore(bad, "true").step)
            assertFalse(GuidanceProgress.restore(bad, "true").tipsDismissed)
        }
    }
    @Test fun dismissAndReplayTipsPreserveWizardCompletion() {
        val done = GuidanceProgress.restore(3, false)
        assertTrue(done.dismissTips().complete)
        assertTrue(done.dismissTips().tipsDismissed)
        assertEquals(done, done.dismissTips().replayTips())
    }
    @Test fun guidanceCannotAuthorizeDiagnostics() {
        val session = LocalConsentSession { 1000L }
        val done = GuidanceProgress.restore(0, false).advance().advance().advance()
        assertTrue(done.complete)
        for (cap in com.goreecloud.mobilecommander.core.DiagnosticPolicy.Capability.values()) {
            assertNull(session.read(cap) { error("guidance must not authorize collection") })
        }
    }
}
