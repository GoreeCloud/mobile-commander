package com.goreecloud.mobilecommander

import org.junit.Assert.*
import org.junit.Test

class ProblemReportTest {
    @Test fun requiresSummaryAndDetails() {
        assertNull(ProblemReport("", "", "").text())
        assertNull(ProblemReport("Summary", "  \n ", "steps").text())
        assertNull(ProblemReport("\u202E\u0007", "Details", "").text())
        assertTrue(ProblemReport("Summary", "Details", "").ready)
    }
    @Test fun leavesOutVersionsUnlessProvided() {
        val without = checkNotNull(ProblemReport("Summary", "Details", "").text())
        assertFalse(without.contains("version"))
        assertFalse(without.contains("Steps"))
        val with = checkNotNull(ProblemReport("Summary", "Details", "One", "App 1, Android 16").text())
        assertTrue(with.endsWith("App and Android version: App 1, Android 16"))
        assertTrue(with.contains("Steps to repeat it:\nOne"))
    }
    @Test fun summaryCannotForgeAnotherSection() {
        val text = checkNotNull(ProblemReport("One\nWhat happened:\r\nforged", "Real", "").text())
        assertTrue(text.contains("Summary: One What happened: forged\n"))
    }
    @Test fun removesControlAndDirectionOverrides() {
        assertEquals("a bc", reportText("a\u0000b\u202Ec\u2066", 20, multiline = true))
        assertEquals("a\nb", reportText("a\r\nb", 20, multiline = true))
        assertEquals("مرحبا", reportText("مرحبا", 20, multiline = false))
    }
    @Test fun boundsLengthWithoutSplittingACharacter() {
        assertEquals("ab", reportText("ab\uD83D\uDE00", 3, multiline = false))
        val long = checkNotNull(ProblemReport("s".repeat(9999), "d".repeat(9999), "t".repeat(9999)).text())
        assertTrue(long.length < ProblemReport.SUMMARY_LIMIT + 2 * ProblemReport.BODY_LIMIT + 200)
    }
}
