package com.goreecloud.mobilecommander

import org.junit.Assert.*
import org.junit.Test

class LocalFileAccessTest {
    @Test fun freshAccessIsOff() {
        val state = LocalFileAccess.initial()
        assertFalse(state.enabled)
        assertFalse(state.beginPicker().pickerPending)
        assertFalse(state.canPublish(state.revision))
    }
    @Test fun explicitEnableAndPickerCompletion() {
        val enabled = LocalFileAccess.initial().enable()
        val pending = enabled.beginPicker()
        assertTrue(pending.pickerPending)
        assertFalse(pending.canPublish(pending.revision))
        val ready = pending.finishPicker().beginInspection()
        assertTrue(ready.canPublish(ready.revision))
        assertFalse(ready.canPublish(enabled.revision))
    }
    @Test fun disableInvalidatesEarlierResultsEvenAfterReenable() {
        val active = LocalFileAccess.initial().enable().beginInspection()
        val disabled = active.disable()
        assertFalse(disabled.canPublish(active.revision))
        assertFalse(disabled.enable().canPublish(active.revision))
    }
    @Test fun backgroundRevokesAccessExceptPendingPicker() {
        val enabled = LocalFileAccess.initial().enable()
        assertFalse(enabled.onBackground().enabled)
        val pending = enabled.beginPicker().onBackground()
        assertTrue(pending.pickerPending)
        assertFalse(pending.canPublish(pending.revision))
        assertFalse(pending.finishPicker().onBackground().enabled)
    }
    @Test fun replacingSelectionInvalidatesEarlierResults() {
        val active = LocalFileAccess.initial().enable().beginInspection()
        val replacement = active.beginPicker().finishPicker().beginInspection()
        assertFalse(replacement.canPublish(active.revision))
        assertTrue(replacement.canPublish(replacement.revision))
    }
    @Test fun disableCancelsPendingPicker() {
        val state = LocalFileAccess.initial().enable().beginPicker().disable()
        assertFalse(state.finishPicker().enabled)
        assertFalse(state.finishPicker().pickerPending)
    }
    @Test fun providerMetadataIsBoundedAndSanitized() {
        assertNull(safeFileLabel(null))
        assertNull(safeFileLabel("  "))
        assertEquals("file name", safeFileLabel("file\nname"))
        assertEquals("ab cd", safeFileLabel("ab\u202Ecd"))
        assertEquals(160, safeFileLabel("x".repeat(1000))?.length)
    }
}
