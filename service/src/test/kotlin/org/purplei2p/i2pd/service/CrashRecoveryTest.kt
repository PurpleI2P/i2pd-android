package org.purplei2p.i2pd.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashRecoveryTest {
    @Test
    fun `only crashes of the last minutes count`() {
        val now = 10 * CrashRecovery.WINDOW_MS
        val times = listOf(now - CrashRecovery.WINDOW_MS, now - CrashRecovery.WINDOW_MS + 1, now - 5, now + 1000)
        assertEquals(listOf(now - CrashRecovery.WINDOW_MS + 1, now - 5), CrashRecovery.recent(times, now))
    }

    @Test
    fun `the router stays off after the last allowed crash until the window passes`() {
        val last = 10 * CrashRecovery.WINDOW_MS
        val times = List(CrashRecovery.LIMIT) { last - it }
        assertFalse(CrashRecovery.isExhausted(times.drop(1), last))
        assertTrue(CrashRecovery.isExhausted(times, last))
        assertFalse(CrashRecovery.isExhausted(times, last + CrashRecovery.WINDOW_MS))
    }
}
