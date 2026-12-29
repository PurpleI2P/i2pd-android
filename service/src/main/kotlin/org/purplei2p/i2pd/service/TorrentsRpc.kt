package org.purplei2p.i2pd.service

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.purplei2p.i2pd.config.IpAddress
import org.purplei2p.i2pd.config.TunnelInfo
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL

/** Transmission status codes the torrents RPC of i2pd reports (TorrentStatus in Torrents.h). */
enum class TorrentStatus(val code: Int) {
    STOPPED(0), QUEUED_TO_VERIFY(1), VERIFYING(2), QUEUED_TO_DOWNLOAD(3), DOWNLOADING(4), QUEUED_TO_SEED(5), SEEDING(6);

    companion object {
        fun of(code: Int): TorrentStatus = entries.firstOrNull { it.code == code } ?: STOPPED
    }
}

/** One torrent of a torrents tunnel, as torrent-get gives it. Sizes in bytes, rates in bytes per second. */
data class TorrentItem(
    val id: Int,
    /** Empty for a magnet link without a name until its metadata is received. */
    val name: String,
    /** Info hash in hex. */
    val hash: String,
    val status: TorrentStatus,
    val percentDone: Double,
    /** 0 until the metadata of a magnet link is received. */
    val metadataPercent: Double,
    val sizeWhenDone: Long,
    val leftUntilDone: Long,
    val rateDownload: Long,
    val rateUpload: Long,
    val peersConnected: Int,
    val peersSendingToUs: Int,
    val peersGettingFromUs: Int,
    /** Seconds, negative when unknown. */
    val eta: Long,
    /**
     * Bytes since the start of the router: i2pd does not store them. Its uploadRatio is not used,
     * it is 1.0 when nothing was downloaded, as for a torrent seeded from its own files.
     */
    val downloaded: Long,
    val uploaded: Long,
    val error: String?,
    /**
     * Complete: verified and its files renamed from *.part. Not when [leftUntilDone] is 0 alone: i2pd
     * verifies a downloaded torrent before it completes it, and may download failed pieces again.
     */
    val finished: Boolean = false,
    /** Share of pieces checked while [status] is VERIFYING, from 0 to 1. */
    val recheckProgress: Double = 0.0,
)

/**
 * A file of a torrent: [name] relative to the download folder of the tunnel, [length] in bytes,
 * [completed] the bytes of its verified pieces.
 */
data class TorrentFile(val name: String, val length: Long, val completed: Long = 0)

/** A connected peer: [identHash] in the Base64 of I2P, [progress] its share of the torrent from 0 to 1. */
data class TorrentPeer(
    val identHash: String,
    val client: String,
    val progress: Double,
    /** Bytes per second from the peer to us and from us to the peer. */
    val rateDownload: Long,
    val rateUpload: Long,
    val downloadingFrom: Boolean,
    val uploadingTo: Boolean,
    val incoming: Boolean,
    /** Found through PEX or DHT; otherwise from a tracker or incoming. */
    val fromPex: Boolean,
    val fromDht: Boolean,
)

/** A tracker of a torrent, as trackerStats gives it; times in seconds since the epoch, 0 when never. */
data class TorrentTracker(
    val host: String,
    val announce: String,
    val seeders: Int,
    val leechers: Int,
    val peers: Int,
    /** Error of the last announce, null when it succeeded. */
    val error: String?,
    val lastAnnounceTime: Long,
    val nextAnnounceTime: Long,
)

/**
 * Everything the torrent page shows. [pieces] is the bitfield of verified pieces, the highest bit of
 * the first byte for piece 0; [piecesAvailable] the same for pieces connected peers have (all of
 * them for a complete torrent).
 */
class TorrentDetails(
    val item: TorrentItem,
    val magnet: String,
    val pieceCount: Int,
    val pieceSize: Long,
    val pieces: ByteArray,
    val piecesAvailable: ByteArray,
    val files: List<TorrentFile>,
    val peers: List<TorrentPeer>,
    val trackers: List<TorrentTracker>,
)

/** DHT of a torrents tunnel: [enabled] whether it runs, [nodes] the number of known nodes. */
data class DhtStats(val enabled: Boolean, val nodes: Int)

data class TorrentsStats(val torrentCount: Int, val activeCount: Int, val downloadSpeed: Long, val uploadSpeed: Long)

/** Result of torrent-add: the torrent was added, or the same one is already there. */
data class TorrentAdded(val id: Int, val name: String, val duplicate: Boolean)

class TorrentsRpcException(message: String) : IOException(message)

/** Something else answers on the RPC port: i2pd could not take it. */
class ForeignServerException(message: String) : IOException(message)

/**
 * Client of the Transmission-compatible RPC server of an i2pd torrents tunnel (TorrentsRPC.cpp):
 * JSON requests {"method", "arguments", "tag"} posted to <rpcpath>/rpc, Basic authorization when the
 * tunnel has rpcauth. Unlike Transmission there is no X-Transmission-Session-Id handshake.
 * [post] sends a request body and returns the response body.
 */
class TorrentsRpc(private val post: suspend (String) -> String) {

    private var tag = 0

    private suspend fun call(method: String, arguments: JSONObject = JSONObject()): JSONObject {
        val request = JSONObject().put("method", method).put("arguments", arguments).put("tag", ++tag)
        // Another service on the port may answer with anything
        val response = try {
            JSONObject(post(request.toString()))
        } catch (e: JSONException) {
            throw ForeignServerException("Not a torrents RPC server")
        }
        val result = response.optString("result")
        if (result != "success") throw TorrentsRpcException(result.ifEmpty { "No result" })
        return response.optJSONObject("arguments") ?: JSONObject()
    }

    suspend fun torrents(): List<TorrentItem> {
        val arguments = call("torrent-get", JSONObject().put("fields", JSONArray(FIELDS)))
        return arguments.optJSONArray("torrents").objects().map { parseTorrent(it) }
    }

    /** Files of a torrent, empty until the metadata of a magnet link is received. */
    suspend fun files(id: Int): List<TorrentFile> {
        val arguments = call("torrent-get", ids(listOf(id)).put("fields", JSONArray(listOf("id", "files"))))
        return parseFiles(arguments.optJSONArray("torrents")?.optJSONObject(0))
    }

    /** One torrent with its files, peers and trackers; null when there is no such torrent any more. */
    suspend fun details(id: Int): TorrentDetails? {
        val arguments = call("torrent-get", ids(listOf(id)).put("fields", JSONArray(FIELDS + DETAIL_FIELDS)))
        val t = arguments.optJSONArray("torrents")?.optJSONObject(0) ?: return null
        return TorrentDetails(
            item = parseTorrent(t),
            magnet = t.optString("magnetLink"),
            pieceCount = t.optInt("pieceCount"),
            pieceSize = t.optLong("pieceSize"),
            pieces = decodeBase64(t.optString("pieces")),
            piecesAvailable = decodeBase64(t.optString("piecesAvailable")),
            files = parseFiles(t),
            peers = t.optJSONArray("peers").objects().map { p ->
                val flags = p.optString("flagStr")
                TorrentPeer(
                    identHash = p.optString("identHash"),
                    client = p.optString("clientName"),
                    progress = p.optDouble("progress", 0.0),
                    rateDownload = p.optLong("rateToClient"),
                    rateUpload = p.optLong("rateToPeer"),
                    downloadingFrom = p.optBoolean("isDownloadingFrom"),
                    uploadingTo = p.optBoolean("isUploadingTo"),
                    incoming = p.optBoolean("isIncoming"),
                    fromPex = 'X' in flags,
                    fromDht = 'H' in flags,
                )
            },
            trackers = t.optJSONArray("trackerStats").objects().map { tr ->
                TorrentTracker(
                    host = tr.optString("host"),
                    announce = tr.optString("announce"),
                    seeders = tr.optInt("seederCount"),
                    leechers = tr.optInt("leecherCount"),
                    peers = tr.optInt("lastAnnouncePeerCount"),
                    error = tr.optString("lastAnnounceResult").takeUnless { tr.optBoolean("lastAnnounceSucceeded", true) },
                    lastAnnounceTime = tr.optLong("lastAnnounceTime"),
                    nextAnnounceTime = tr.optLong("nextAnnounceTime"),
                )
            },
        )
    }

    /** Adds a magnet link or an info hash, see [isMagnetOrHash]. */
    suspend fun addMagnet(link: String): TorrentAdded = added(call("torrent-add", JSONObject().put("filename", link)))

    /** Adds the content of a .torrent file. */
    suspend fun addTorrentFile(content: ByteArray): TorrentAdded =
        added(call("torrent-add", JSONObject().put("metainfo", Base64.encodeToString(content, Base64.NO_WRAP))))

    suspend fun start(ids: List<Int>) = call("torrent-start", ids(ids)).let { }

    suspend fun stop(ids: List<Int>) = call("torrent-stop", ids(ids)).let { }

    /** Starts every torrent of the tunnel: i2pd takes a request without "ids" as all of them. */
    suspend fun startAll() = call("torrent-start").let { }

    /** Stops every torrent of the tunnel. */
    suspend fun stopAll() = call("torrent-stop").let { }

    suspend fun reannounce(ids: List<Int>) = call("torrent-reannounce", ids(ids)).let { }

    /**
     * Checks the downloaded data of a torrent against its piece hashes; failed pieces are downloaded
     * again. A running torrent is stopped for the check and resumed after it. i2pd takes the first id
     * only, verifies one torrent of the tunnel at a time and ignores the others silently.
     */
    suspend fun verify(id: Int) = call("torrent-verify", ids(listOf(id))).let { }

    /** Removes torrents, with their downloaded files when [deleteData]. */
    suspend fun remove(ids: List<Int>, deleteData: Boolean) =
        call("torrent-remove", ids(ids).put("delete-local-data", deleteData)).let { }

    suspend fun stats(): TorrentsStats {
        val arguments = call("session-stats")
        // Transmission has the speeds at the top level, i2pd only in "current-stats"
        val current = arguments.optJSONObject("current-stats")
        fun speed(key: String) = if (arguments.has(key)) arguments.optLong(key) else current?.optLong(key) ?: 0
        return TorrentsStats(
            torrentCount = arguments.optInt("torrentCount"),
            activeCount = arguments.optInt("activeTorrentCount"),
            downloadSpeed = speed("downloadSpeed"),
            uploadSpeed = speed("uploadSpeed"),
        )
    }

    suspend fun dht(): DhtStats = call("dht-stats").let { DhtStats(it.optBoolean("supported"), it.optInt("numNodes")) }

    /**
     * Starts or stops the DHT of the tunnel until the router restarts; the "dht" option of the tunnel
     * decides at start. i2pd applies it asynchronously, right after the call dht-stats may be old.
     */
    suspend fun setDht(enabled: Boolean) = call("session-set", JSONObject().put("dht-enabled", enabled)).let { }

    // An empty id list would mean "all torrents" to i2pd: never sent by mistake
    private fun ids(ids: List<Int>): JSONObject {
        require(ids.isNotEmpty())
        return JSONObject().put("ids", JSONArray(ids))
    }

    private fun added(arguments: JSONObject): TorrentAdded {
        arguments.optJSONObject("torrent-added")?.let { return TorrentAdded(it.optInt("id"), it.optString("name"), duplicate = false) }
        arguments.optJSONObject("torrent-duplicate")?.let { return TorrentAdded(it.optInt("id"), it.optString("name"), duplicate = true) }
        throw TorrentsRpcException("No torrent in the response")
    }

    private fun parseFiles(t: JSONObject?): List<TorrentFile> = t?.optJSONArray("files").objects().map { f ->
        TorrentFile(f.optString("name"), f.optLong("length"), f.optLong("bytesCompleted"))
    }

    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    private fun parseTorrent(t: JSONObject) = TorrentItem(
        id = t.optInt("id"),
        name = t.optString("name"),
        hash = t.optString("hashString").lowercase(),
        status = TorrentStatus.of(t.optInt("status")),
        percentDone = t.optDouble("percentDone", 0.0),
        metadataPercent = t.optDouble("metadataPercentComplete", 1.0),
        sizeWhenDone = t.optLong("sizeWhenDone"),
        leftUntilDone = t.optLong("leftUntilDone"),
        rateDownload = t.optLong("rateDownload"),
        rateUpload = t.optLong("rateUpload"),
        peersConnected = t.optInt("peersConnected"),
        peersSendingToUs = t.optInt("peersSendingToUs"),
        peersGettingFromUs = t.optInt("peersGettingFromUs"),
        eta = t.optLong("eta", -1),
        downloaded = t.optLong("downloadedEver"),
        uploaded = t.optLong("uploadedEver"),
        error = t.optString("errorString").takeIf { t.optInt("error") != 0 && it.isNotEmpty() },
        finished = t.optBoolean("isFinished"),
        recheckProgress = t.optDouble("recheckProgress", 0.0),
    )

    companion object {
        /** 20 bytes in hex: the only form of a bare hash torrent-add of i2pd takes. */
        private val INFO_HASH = Regex("[0-9a-fA-F]{40}")

        /** Whether i2pd can add [text]: a magnet link or a bare info hash. */
        fun isMagnetOrHash(text: String): Boolean =
            text.startsWith("magnet:", ignoreCase = true) || INFO_HASH.matches(text)

        /** Fields i2pd fills for real (others of Transmission are constants there). */
        private val FIELDS = listOf(
            "id", "name", "hashString", "status", "percentDone", "metadataPercentComplete", "sizeWhenDone", "leftUntilDone",
            "rateDownload", "rateUpload", "peersConnected", "peersSendingToUs", "peersGettingFromUs",
            "eta", "downloadedEver", "uploadedEver", "error", "errorString", "isFinished", "recheckProgress",
        )

        /** Fields of the torrent page; pieces and peers are too heavy for the list. */
        private val DETAIL_FIELDS = listOf(
            "magnetLink", "pieceCount", "pieceSize", "pieces", "piecesAvailable", "files", "peers", "trackerStats",
        )

        /**
         * Standard Base64 with padding, as i2pd encodes "pieces". Not android.util.Base64, which unit
         * tests do not have, nor java.util.Base64, which needs Android 8.
         */
        private fun decodeBase64(text: String): ByteArray {
            val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
            val out = java.io.ByteArrayOutputStream(text.length * 3 / 4)
            var buffer = 0
            var bits = 0
            for (c in text) {
                val value = alphabet.indexOf(c)
                if (value < 0) continue
                buffer = (buffer shl 6) or value
                bits += 6
                if (bits >= 8) {
                    bits -= 8
                    out.write((buffer shr bits) and 0xFF)
                }
            }
            return out.toByteArray()
        }

        /**
         * Client for torrents tunnel [tunnel], null without an RPC port or with an address i2pd cannot
         * listen on. A wildcard RPC address is reached through loopback.
         */
        fun forTunnel(tunnel: TunnelInfo): TorrentsRpc? {
            val values = tunnel.values
            val port = values["rpcport"]?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val address = values["rpcaddress"].orEmpty().ifEmpty { "127.0.0.1" }
                .let { if (it == "0.0.0.0" || it == "::") "127.0.0.1" else it }
            if (!IpAddress.isValid(address)) return null
            val host = if (':' in address) "[$address]" else address
            val path = values["rpcpath"].orEmpty().trim('/').let { if (it.isEmpty()) "/rpc" else "/$it/rpc" }
            val auth = if (values["rpcauth"].let { it == "true" || it == "1" }) {
                "Basic " + Base64.encodeToString("${values["rpcuser"].orEmpty()}:${values["rpcpass"].orEmpty()}".toByteArray(), Base64.NO_WRAP)
            } else {
                null
            }
            return TorrentsRpc(httpPost(URL("http://$host:$port$path"), auth))
        }

        private fun httpPost(url: URL, auth: String?): suspend (String) -> String = { body ->
            withContext(Dispatchers.IO) {
                // A Wi-Fi proxy (often the I2P one) must not get requests to this device
                val connection = url.openConnection(Proxy.NO_PROXY) as HttpURLConnection
                try {
                    connection.requestMethod = "POST"
                    connection.connectTimeout = 5000
                    connection.readTimeout = 15000
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json")
                    auth?.let { connection.setRequestProperty("Authorization", it) }
                    connection.outputStream.use { it.write(body.toByteArray()) }
                    when (val code = connection.responseCode) {
                        HttpURLConnection.HTTP_OK -> connection.inputStream.use { it.readBytes().decodeToString() }
                        HttpURLConnection.HTTP_UNAUTHORIZED -> throw TorrentsRpcException("Unauthorized")
                        HttpURLConnection.HTTP_NOT_FOUND, HttpURLConnection.HTTP_BAD_METHOD -> throw ForeignServerException("HTTP $code")
                        else -> throw TorrentsRpcException("HTTP $code")
                    }
                } finally {
                    connection.disconnect()
                }
            }
        }
    }
}
