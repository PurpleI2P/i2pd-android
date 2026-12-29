package org.purplei2p.i2pd.service

import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.purplei2p.i2pd.config.TunnelInfo

class TorrentsRpcTest {

    /** Records requests and answers with [responses] in turn, as JSON texts of TorrentsRPC.cpp. */
    private class FakeServer(vararg responses: String) {
        val requests = mutableListOf<JSONObject>()
        private val queue = ArrayDeque(responses.toList())
        val post: suspend (String) -> String = { body ->
            requests += JSONObject(body)
            queue.removeFirst()
        }
    }

    @Test
    fun `torrent list is read from torrent-get`() = runTest {
        val server = FakeServer(
            """{"result":"success","arguments":{"torrents":[{"id":1,"name":"ubuntu.iso","status":4,"percentDone":0.25,
               "metadataPercentComplete":1.0,"sizeWhenDone":1000,"leftUntilDone":750,"rateDownload":2048,"rateUpload":10,
               "peersConnected":3,"peersSendingToUs":2,"peersGettingFromUs":1,"eta":120,"uploadRatio":0.5,
               "error":0,"errorString":"none"}]},"tag":1}""",
        )
        val torrents = TorrentsRpc(server.post).torrents()
        val request = server.requests.single()
        assertEquals("torrent-get", request.getString("method"))
        assertTrue(request.getJSONObject("arguments").getJSONArray("fields").toString().contains("\"percentDone\""))
        val t = torrents.single()
        assertEquals(1, t.id)
        assertEquals(TorrentStatus.DOWNLOADING, t.status)
        assertEquals(0.25, t.percentDone, 0.0)
        assertEquals(2048L, t.rateDownload)
        assertEquals(3, t.peersConnected)
        // "none" with error 0 is not an error
        assertNull(t.error)
    }

    @Test
    fun `magnet links are added through filename and duplicates are told apart`() = runTest {
        val server = FakeServer(
            """{"result":"success","arguments":{"torrent-added":{"id":2,"hashString":"AB","name":"a"}},"tag":1}""",
            """{"result":"success","arguments":{"torrent-duplicate":{"id":2,"hashString":"AB","name":"a"}},"tag":2}""",
        )
        val rpc = TorrentsRpc(server.post)
        assertEquals(TorrentAdded(2, "a", duplicate = false), rpc.addMagnet("magnet:?xt=urn:btih:ab"))
        assertEquals(TorrentAdded(2, "a", duplicate = true), rpc.addMagnet("magnet:?xt=urn:btih:ab"))
        assertEquals("magnet:?xt=urn:btih:ab", server.requests[0].getJSONObject("arguments").getString("filename"))
    }

    @Test
    fun `a magnet link or a hex info hash can be added`() {
        val hash = "0123456789abcdefABCDEF0123456789abcdef01"
        assertTrue(TorrentsRpc.isMagnetOrHash(hash))
        assertTrue(TorrentsRpc.isMagnetOrHash("magnet:?xt=urn:btih:$hash"))
        assertFalse(TorrentsRpc.isMagnetOrHash(""))
        assertFalse(TorrentsRpc.isMagnetOrHash(hash.dropLast(1)))
        assertFalse(TorrentsRpc.isMagnetOrHash(hash + "0"))
        assertFalse(TorrentsRpc.isMagnetOrHash("g" + hash.drop(1)))
        assertFalse(TorrentsRpc.isMagnetOrHash("http://tracker.i2p/a.torrent"))
    }

    @Test
    fun `errors and removal with data are passed through`() = runTest {
        val server = FakeServer(
            """{"result":"success","arguments":{},"tag":1}""",
            """{"result":"invalid or corrupt torrent file","arguments":{},"tag":2}""",
        )
        val rpc = TorrentsRpc(server.post)
        rpc.remove(listOf(3), deleteData = true)
        val arguments = server.requests[0].getJSONObject("arguments")
        assertEquals("[3]", arguments.getJSONArray("ids").toString())
        assertTrue(arguments.getBoolean("delete-local-data"))
        val error = runCatching { rpc.addMagnet("bad") }.exceptionOrNull()
        assertEquals("invalid or corrupt torrent file", error?.message)
    }

    @Test
    fun `no client without an RPC port`() {
        fun tunnel(vararg values: Pair<String, String>) = TunnelInfo("t", "torrents", mapOf(*values), null, emptyList())
        assertNull(TorrentsRpc.forTunnel(tunnel("torrentsdir" to "/d")))
        assertNull(TorrentsRpc.forTunnel(tunnel("rpcport" to "0")))
        assertTrue(TorrentsRpc.forTunnel(tunnel("rpcport" to "9091")) != null)
    }

    @Test
    fun `total speeds are read from current-stats of i2pd`() = runTest {
        // As HandleSessionStats of TorrentsRPC.cpp answers: the speeds only inside the stats objects
        val stats = """{"downloadedBytes":5000,"uploadedBytes":700,"downloadSpeed":3072,"uploadSpeed":512,
            "sessionCount":1,"filesAdded":0,"secondsActive":0}"""
        val server = FakeServer(
            """{"result":"success","arguments":{"torrentCount":3,"pausedTorrentCount":1,"activeTorrentCount":2,
               "current-stats":$stats,"cumulative-stats":$stats},"tag":1}""",
        )
        val s = TorrentsRpc(server.post).stats()
        assertEquals("session-stats", server.requests.single().getString("method"))
        assertEquals(3, s.torrentCount)
        assertEquals(2, s.activeCount)
        assertEquals(3072L, s.downloadSpeed)
        assertEquals(512L, s.uploadSpeed)
    }

    @Test
    fun `total speeds at the top level as in Transmission`() = runTest {
        val server = FakeServer(
            """{"result":"success","arguments":{"torrentCount":1,"activeTorrentCount":1,"downloadSpeed":100,"uploadSpeed":20,
               "current-stats":{"downloadSpeed":0,"uploadSpeed":0}},"tag":1}""",
        )
        val s = TorrentsRpc(server.post).stats()
        assertEquals(100L, s.downloadSpeed)
        assertEquals(20L, s.uploadSpeed)
    }

    @Test
    fun `start and stop all send no ids`() = runTest {
        val server = FakeServer("""{"result":"success","arguments":{},"tag":1}""", """{"result":"success","arguments":{},"tag":2}""")
        val rpc = TorrentsRpc(server.post)
        rpc.startAll()
        rpc.stopAll()
        assertEquals(listOf("torrent-start", "torrent-stop"), server.requests.map { it.getString("method") })
        assertTrue(server.requests.none { it.getJSONObject("arguments").has("ids") })
    }

    @Test
    fun `torrent page reads files, peers, trackers and pieces`() = runTest {
        val server = FakeServer(
            """{"result":"success","arguments":{"torrents":[{"id":3,"name":"a","status":4,"percentDone":0.5,
               "hashString":"8A3F","magnetLink":"magnet:?xt=urn:btih:8A3F","pieceCount":10,"pieceSize":524288,
               "pieces":"wEA=","piecesAvailable":"4MA=","downloadedEver":2000,"uploadedEver":500,
               "files":[{"name":"a/b.iso","length":4000,"bytesCompleted":1000},
                 {"name":"a/c.txt","length":0,"bytesCompleted":0}],
               "peers":[{"address":"kX9q","identHash":"kX9q~abc","clientName":"i2psnark","progress":0.71,
                 "rateToClient":41000,"rateToPeer":6000,"isDownloadingFrom":true,"isUploadingTo":false,
                 "isIncoming":true,"flagStr":"DuI"},
                 {"identHash":"Pz2a","clientName":"i2pd","progress":1.0,"flagStr":"DH"}],
               "trackerStats":[{"id":0,"host":"opentracker.r4sas.i2p","announce":"http://opentracker.r4sas.i2p/a",
                 "seederCount":4,"leecherCount":2,"lastAnnouncePeerCount":6,"lastAnnounceResult":"Success",
                 "lastAnnounceSucceeded":true,"lastAnnounceTime":1000,"nextAnnounceTime":2000},
                 {"id":1,"host":"t.i2p","lastAnnounceResult":"timeout","lastAnnounceSucceeded":false}]}]},"tag":1}""",
            """{"result":"success","arguments":{"torrents":[]},"tag":2}""",
        )
        val rpc = TorrentsRpc(server.post)
        val d = rpc.details(3)!!
        assertEquals(listOf(3), server.requests[0].getJSONObject("arguments").getJSONArray("ids").let { a -> (0 until a.length()).map { a.getInt(it) } })
        assertEquals(0.5, d.item.percentDone, 0.0)
        assertEquals("8a3f", d.item.hash)
        assertEquals(10, d.pieceCount)
        // "wEA=": pieces 0, 1 and 9 of 10
        assertEquals(listOf(0xC0.toByte(), 0x40.toByte()), d.pieces.toList())
        // "4MA=": pieces 0, 1, 2, 8 and 9 at the peers
        assertEquals(listOf(0xE0.toByte(), 0xC0.toByte()), d.piecesAvailable.toList())
        assertEquals(listOf(TorrentFile("a/b.iso", 4000, 1000), TorrentFile("a/c.txt", 0, 0)), d.files)
        assertEquals(2000L, d.item.downloaded)
        val (first, second) = d.peers
        assertEquals("kX9q~abc", first.identHash)
        assertEquals(41000L, first.rateDownload)
        assertTrue(first.incoming && first.downloadingFrom && !first.fromDht)
        assertTrue(second.fromDht && !second.fromPex)
        assertNull(d.trackers[0].error)
        assertEquals(6, d.trackers[0].peers)
        assertEquals("timeout", d.trackers[1].error)
        // A removed torrent
        assertNull(rpc.details(3))
    }

    @Test
    fun `verify sends one id and recheck progress is read`() = runTest {
        val server = FakeServer(
            """{"result":"success","arguments":{},"tag":1}""",
            """{"result":"success","arguments":{"torrents":[{"id":5,"name":"a","status":2,"recheckProgress":0.4}]},"tag":2}""",
        )
        val rpc = TorrentsRpc(server.post)
        rpc.verify(5)
        val t = rpc.torrents().single()
        assertEquals("torrent-verify", server.requests[0].getString("method"))
        assertEquals("[5]", server.requests[0].getJSONObject("arguments").getJSONArray("ids").toString())
        assertEquals(TorrentStatus.VERIFYING, t.status)
        assertEquals(0.4, t.recheckProgress, 0.0)
    }

    @Test
    fun `DHT is read from dht-stats and switched through session-set`() = runTest {
        val server = FakeServer(
            """{"result":"success","arguments":{"supported":true,"numNodes":42,"numBuckets":3},"tag":1}""",
            """{"result":"success","arguments":{},"tag":2}""",
            """{"result":"success","arguments":{"supported":false},"tag":3}""",
        )
        val rpc = TorrentsRpc(server.post)
        assertEquals(DhtStats(enabled = true, nodes = 42), rpc.dht())
        rpc.setDht(false)
        assertEquals(DhtStats(enabled = false, nodes = 0), rpc.dht())
        assertEquals("session-set", server.requests[1].getString("method"))
        assertEquals(false, server.requests[1].getJSONObject("arguments").getBoolean("dht-enabled"))
    }

    @Test
    fun `answer of another service is an error, not a crash`() = runTest {
        val error = runCatching { TorrentsRpc(FakeServer("<html>web console</html>").post).torrents() }.exceptionOrNull()
        assertTrue(error is ForeignServerException)
    }

    @Test
    fun `no client for an address i2pd cannot listen on`() {
        fun client(address: String) =
            TorrentsRpc.forTunnel(TunnelInfo("t", "torrents", mapOf("rpcport" to "9191", "rpcaddress" to address), null, emptyList()))
        listOf("127.0.0.1:9191", "[::1]", "localhost", "1.2.3").forEach { assertNull(it, client(it)) }
        listOf("127.0.0.1", "0.0.0.0", "::1", "::").forEach { assertTrue(it, client(it) != null) }
    }
}
