package org.purplei2p.i2pd.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Verification queue of one torrents tunnel, until i2pd has its own. i2pd verifies one torrent of a
 * tunnel at a time and drops a torrent-verify that comes meanwhile; a running torrent is even left
 * stopped then (TorrentsTunnel::VerifyTorrent stops it before it tries). So the next torrent is sent
 * only when none of the tunnel is verifying, its own verification at the end of a download included.
 *
 * Torrents are kept by info hash in [queued], in order; one leaves the queue when i2pd has started to
 * verify it. That is seen by its status, polled through [rpc]: a check too fast to be seen counts as
 * started, unless a running torrent is found stopped. Such a torrent is started again and tried again,
 * [MAX_ATTEMPTS] times. Torrents removed or without metadata are dropped; an RPC error (the router
 * stopped, the tunnel is gone) drops the whole queue.
 */
class TorrentVerifyQueue(private val rpc: TorrentsRpc, private val scope: CoroutineScope) {

    private val _queued = MutableStateFlow<List<String>>(emptyList())
    val queued: StateFlow<List<String>> = _queued.asStateFlow()

    private var worker: Job? = null

    fun add(hash: String) {
        if (hash.isEmpty()) return
        synchronized(this) {
            _queued.update { if (hash in it) it else it + hash }
            if (worker == null) worker = scope.launch { work() }
        }
    }

    fun cancel(hash: String) = _queued.update { it - hash }

    private suspend fun work() {
        val attempts = mutableMapOf<String, Int>()
        try {
            while (true) {
                // Checked under the lock of add: a torrent added right now gets a new worker
                val hash = synchronized(this) {
                    _queued.value.firstOrNull() ?: run {
                        worker = null
                        return
                    }
                }
                val torrents = rpc.torrents()
                val torrent = torrents.firstOrNull { it.hash == hash }
                if (torrent == null || torrent.metadataPercent < 1.0) {
                    cancel(hash)
                    continue
                }
                if (torrents.any { it.status == TorrentStatus.VERIFYING }) {
                    delay(POLL_MS)
                    continue
                }
                val wasRunning = torrent.status != TorrentStatus.STOPPED
                rpc.verify(torrent.id)
                if (started(hash, wasRunning)) {
                    cancel(hash)
                } else {
                    rpc.start(listOf(torrent.id))
                    val tried = (attempts[hash] ?: 0) + 1
                    attempts[hash] = tried
                    if (tried >= MAX_ATTEMPTS) cancel(hash)
                }
            }
        } catch (e: IOException) {
            synchronized(this) {
                _queued.value = emptyList()
                worker = null
            }
        }
    }

    /**
     * Whether i2pd took the verification of [hash]. A running torrent is stopped for it and resumed
     * after it; one still stopped when the time is up was not verified.
     */
    private suspend fun started(hash: String, wasRunning: Boolean): Boolean {
        var status: TorrentStatus? = null
        for (check in 0 until START_CHECKS) {
            delay(START_POLL_MS)
            // Removed meanwhile: nothing to try again
            status = rpc.torrents().firstOrNull { it.hash == hash }?.status ?: return true
            if (status == TorrentStatus.VERIFYING) return true
        }
        return !(wasRunning && status == TorrentStatus.STOPPED)
    }

    companion object {
        const val POLL_MS = 2000L
        const val START_POLL_MS = 500L
        const val START_CHECKS = 20
        const val MAX_ATTEMPTS = 3
    }
}
