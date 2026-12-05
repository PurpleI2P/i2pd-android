package org.purplei2p.i2pd.service

import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class TorrentVerifyQueueTest {

    /** Answers with [responses] in turn; an empty queue answers as an unreachable server. */
    private class FakeServer(vararg responses: String) {
        val requests = mutableListOf<JSONObject>()
        private val queue = ArrayDeque(responses.toList())
        val post: suspend (String) -> String = { body ->
            requests += JSONObject(body)
            queue.removeFirstOrNull() ?: throw IOException("unreachable")
        }
        fun methods() = requests.map { it.getString("method") }
    }

    private fun list(vararg torrents: Pair<String, Int>) =
        """{"result":"success","arguments":{"torrents":[${torrents.mapIndexed { i, (hash, status) ->
            """{"id":${i + 1},"hashString":"$hash","status":$status}"""
        }.joinToString(",")}]}}"""

    private val ok = """{"result":"success","arguments":{}}"""

    @Test
    fun `waits for the verification of another torrent`() = runTest {
        val server = FakeServer(
            list("a" to 2, "b" to 4), // a is verifying
            list("a" to 6, "b" to 4),
            ok,
            list("a" to 6, "b" to 2), // b is verifying: taken
        )
        val queue = TorrentVerifyQueue(TorrentsRpc(server.post), this)
        queue.add("b")
        advanceUntilIdle()
        assertEquals(listOf("torrent-get", "torrent-get", "torrent-verify", "torrent-get"), server.methods())
        assertEquals("[2]", server.requests[2].getJSONObject("arguments").getJSONArray("ids").toString())
        assertEquals(emptyList<String>(), queue.queued.value)
    }

    @Test
    fun `a running torrent left stopped is started and tried again`() = runTest {
        val stopped = Array(TorrentVerifyQueue.START_CHECKS) { list("b" to 0) }
        val server = FakeServer(
            list("b" to 4), ok, *stopped, ok, // not verified, left stopped: started again
            list("b" to 4), ok, list("b" to 2),
        )
        val queue = TorrentVerifyQueue(TorrentsRpc(server.post), this)
        queue.add("b")
        advanceUntilIdle()
        assertEquals(1, server.methods().count { it == "torrent-start" })
        assertEquals(2, server.methods().count { it == "torrent-verify" })
        assertEquals(emptyList<String>(), queue.queued.value)
    }

    @Test
    fun `a fast check of a stopped torrent is not repeated`() = runTest {
        val stopped = Array(TorrentVerifyQueue.START_CHECKS) { list("b" to 0) }
        val server = FakeServer(list("b" to 0), ok, *stopped)
        val queue = TorrentVerifyQueue(TorrentsRpc(server.post), this)
        queue.add("b")
        advanceUntilIdle()
        assertEquals(1, server.methods().count { it == "torrent-verify" })
        assertEquals(0, server.methods().count { it == "torrent-start" })
        assertEquals(emptyList<String>(), queue.queued.value)
    }

    @Test
    fun `removed torrents are dropped and an RPC error drops the queue`() = runTest {
        val server = FakeServer(list("c" to 4)) // a is gone, then the server is unreachable
        val queue = TorrentVerifyQueue(TorrentsRpc(server.post), this)
        queue.add("a")
        queue.add("c")
        advanceUntilIdle()
        assertEquals(emptyList<String>(), queue.queued.value)
        // A new torrent gets a new worker
        queue.add("c")
        advanceUntilIdle()
        assertEquals(emptyList<String>(), queue.queued.value)
        assertEquals(3, server.requests.size)
    }
}
