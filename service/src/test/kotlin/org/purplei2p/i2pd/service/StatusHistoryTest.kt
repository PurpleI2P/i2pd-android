package org.purplei2p.i2pd.service

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.purplei2p.i2pd.daemon.api.RouterError
import org.purplei2p.i2pd.daemon.api.RouterStatus
import org.purplei2p.i2pd.daemon.api.StatusSnapshot

@OptIn(ExperimentalCoroutinesApi::class)
class StatusHistoryTest {

    private fun status(inbound: Long, uptime: Long) = StatusSnapshot(
        statusV4 = RouterStatus.OK, statusV6 = RouterStatus.UNKNOWN,
        errorV4 = RouterError.NONE, errorV6 = RouterError.NONE,
        testingV4 = false, testingV6 = false,
        uptimeSeconds = uptime, acceptsTransit = true, floodfill = false,
        bandwidthIn = inbound, bandwidthOut = inbound / 2, bandwidthTransit = 0,
        totalReceived = 0, totalSent = 0, totalTransit = 0,
        tunnelsIn = uptime.toInt(), tunnelsOut = 2, tunnelsTransit = 0, tunnelSuccessRate = 50,
        routers = 100, floodfills = 10, leaseSets = 5,
        services = emptySet(), netId = 2, webConsoleUrl = null,
    )

    @Test
    fun `keeps the last five minutes and clears on stop`() = runTest {
        val source = MutableStateFlow<StatusSnapshot?>(null)
        var now = 0L
        val history = StatusHistory(backgroundScope, source) { now }
        history.start()
        runCurrent()

        for (minute in listOf(1L, 2L, 3L, 5L, 8L)) {
            now = minute * 60_000
            source.value = status(inbound = minute * 100, uptime = minute)
            runCurrent()
        }
        // 5 and 8 are inside the window, 3 is at its edge
        assertEquals(listOf(300L, 500L, 800L), history.samples.value.map { it.inbound })
        assertEquals(400L, history.samples.value.last().outbound)
        assertEquals(listOf(3, 5, 8), history.samples.value.map { it.tunnelsIn })

        source.value = null
        runCurrent()
        assertEquals(emptyList<HistorySample>(), history.samples.value)
    }
}
