package com.goreecloud.mobilecommander

import org.junit.Assert.*
import org.junit.Test

class LocalCapacityTest {
    @Test fun validCapacityCalculatesUnavailable() {
        val capacity = requireNotNull(LocalCapacity.validated(20, 100))
        assertEquals(20L, capacity.available)
        assertEquals(100L, capacity.total)
        assertEquals(80L, capacity.unavailable)
    }
    @Test fun zeroAndFullAvailableAreValid() {
        assertEquals(100L, LocalCapacity.validated(0, 100)?.unavailable)
        assertEquals(0L, LocalCapacity.validated(100, 100)?.unavailable)
    }
    @Test fun rejectsUnknownOrInconsistentPlatformValues() {
        assertNull(LocalCapacity.validated(-1, 100))
        assertNull(LocalCapacity.validated(0, 0))
        assertNull(LocalCapacity.validated(0, -1))
        assertNull(LocalCapacity.validated(101, 100))
    }
    @Test fun maximumCapacityDoesNotOverflow() {
        assertEquals(Long.MAX_VALUE, LocalCapacity.validated(0, Long.MAX_VALUE)?.unavailable)
    }
}
