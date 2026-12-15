package org.purplei2p.i2pd

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.purplei2p.i2pd.config.TunnelInfo
import org.purplei2p.i2pd.service.TorrentVerifyQueue
import org.purplei2p.i2pd.service.TorrentsRpc

/**
 * Verification queues of the torrents tunnels (TorrentVerifyQueue) while the app process lives, also
 * after the torrents screen is closed. A queue keeps the RPC client of its tunnel from its first
 * torrent; after the RPC settings change it fails and empties, and the next one gets a new client.
 */
object TorrentVerifications {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val queues = mutableMapOf<String, TorrentVerifyQueue>()
    private val publishing = mutableMapOf<String, Job>()
    private val _queued = MutableStateFlow<Set<String>>(emptySet())

    /** Queued torrents by TorrentExports.key. */
    val queued: StateFlow<Set<String>> = _queued.asStateFlow()

    fun add(tunnel: TunnelInfo, hash: String) {
        val queue = synchronized(queues) {
            queues[tunnel.name]?.takeIf { it.queued.value.isNotEmpty() } ?: run {
                val rpc = TorrentsRpc.forTunnel(tunnel) ?: return
                TorrentVerifyQueue(rpc, scope).also { queue ->
                    queues[tunnel.name] = queue
                    publishing.remove(tunnel.name)?.cancel()
                    publishing[tunnel.name] = scope.launch {
                        queue.queued.collect { hashes -> publish(tunnel.name, queue, hashes) }
                    }
                }
            }
        }
        queue.add(hash)
    }

    fun cancel(tunnel: String, hash: String) {
        synchronized(queues) { queues[tunnel] }?.cancel(hash)
    }

    private fun publish(tunnel: String, queue: TorrentVerifyQueue, hashes: List<String>) {
        // A replaced queue of the tunnel no longer speaks for it
        if (synchronized(queues) { queues[tunnel] } !== queue) return
        val prefix = TorrentExports.key(tunnel, "")
        _queued.update { keys -> keys.filterNot { it.startsWith(prefix) }.toSet() + hashes.map { TorrentExports.key(tunnel, it) } }
    }
}
