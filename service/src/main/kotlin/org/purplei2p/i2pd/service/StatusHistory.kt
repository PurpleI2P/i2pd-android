package org.purplei2p.i2pd.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.purplei2p.i2pd.daemon.api.StatusSnapshot

/** Values of one status update shown on the graphs: speeds in bytes per second and tunnel counts. */
data class HistorySample(
    /** When it was taken, by the clock of [StatusHistory]. */
    val timeMs: Long,
    val inbound: Long,
    val outbound: Long,
    val transit: Long,
    val tunnelsIn: Int,
    val tunnelsOut: Int,
    val tunnelsTransit: Int,
)

/**
 * Status updates of the running router in the last [WINDOW_MS] for the graphs on the status screen, and
 * one older, so that the lines begin at the edge. Updates come at different intervals, see
 * [PollInterval]. Cleared when the router stops.
 */
class StatusHistory(
    private val scope: CoroutineScope,
    private val status: Flow<StatusSnapshot?>,
    private val clock: () -> Long,
) {
    private val _samples = MutableStateFlow<List<HistorySample>>(emptyList())
    val samples: StateFlow<List<HistorySample>> = _samples.asStateFlow()

    fun start() {
        scope.launch {
            var last: StatusSnapshot? = null
            status.collect { snapshot ->
                when {
                    snapshot == null -> _samples.value = emptyList()
                    // The same snapshot again, e.g. the state changed for another reason
                    snapshot === last -> Unit
                    else -> {
                        val now = clock()
                        val samples = _samples.value + snapshot.toSample(now)
                        _samples.value = samples.drop((samples.indexOfFirst { it.timeMs > now - WINDOW_MS } - 1).coerceAtLeast(0))
                    }
                }
                last = snapshot
            }
        }
    }

    private fun StatusSnapshot.toSample(now: Long) =
        HistorySample(now, bandwidthIn, bandwidthOut, bandwidthTransit, tunnelsIn, tunnelsOut, tunnelsTransit)

    companion object {
        const val WINDOW_MS = 5 * 60_000L
    }
}
