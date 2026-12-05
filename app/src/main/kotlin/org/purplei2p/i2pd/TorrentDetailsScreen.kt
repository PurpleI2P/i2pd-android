package org.purplei2p.i2pd

import android.util.Base64
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.purplei2p.i2pd.config.I2pAddress
import org.purplei2p.i2pd.service.RouterStateText
import org.purplei2p.i2pd.service.TorrentDetails
import org.purplei2p.i2pd.service.TorrentFile
import org.purplei2p.i2pd.service.TorrentItem
import org.purplei2p.i2pd.service.TorrentPeer
import org.purplei2p.i2pd.service.TorrentStatus
import org.purplei2p.i2pd.service.TorrentTracker
import org.purplei2p.i2pd.service.R as ServiceR

/**
 * Page of one torrent: progress with the map of its pieces, actions, and tabs with the overview, the
 * files, the connected peers and the trackers. [details] is null while it is loaded.
 */
@Composable
internal fun TorrentDetailsPage(
    title: String,
    details: TorrentDetails?,
    folder: String,
    problem: String?,
    onBack: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onReannounce: () -> Unit,
    /** In the verification queue of the app (TorrentVerifications). */
    queuedToVerify: Boolean,
    onVerify: () -> Unit,
    onCancelVerify: () -> Unit,
    onRemove: () -> Unit,
    onSave: () -> Unit,
    export: TorrentExports.Progress?,
    onCancelExport: () -> Unit,
    onDismissExport: () -> Unit,
) {
    val pager = rememberPagerState { 4 }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text(stringResource(R.string.action_back)) }
            Text(details?.item?.displayName ?: title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        problem?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp)) }
        if (details == null) return@Column
        val torrent = details.item
        // Progress and actions stay in place; the tabs below are swiped through
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val context = LocalContext.current
            val gettingMetadata = torrent.metadataPercent < 1.0
            Text(
                listOf(
                    torrent.statusText(queuedToVerify),
                    "${(torrent.percentDone * 100).toInt()}%",
                    RouterStateText.bytes(context, torrent.sizeWhenDone),
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
            )
            LinearProgressIndicator(progress = { torrent.percentDone.toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            if (details.pieceCount > 0) {
                PieceMap(details.pieces, details.piecesAvailable, details.pieceCount)
                // A complete torrent has all its pieces: one colour, nothing to explain
                if (torrent.leftUntilDone > 0) PieceLegend()
            }
            torrent.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            export?.let { ExportProgress(it, onCancelExport, onDismissExport) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (torrent.status == TorrentStatus.STOPPED) {
                    TextButton(onClick = onStart) { Text(stringResource(ServiceR.string.action_start)) }
                } else {
                    TextButton(onClick = onStop) { Text(stringResource(ServiceR.string.action_stop)) }
                }
                TextButton(onClick = onReannounce) { Text(stringResource(R.string.torrents_reannounce)) }
                if (torrent.finished && (export == null || export.done || export.error != null)) {
                    TextButton(onClick = onSave) { Text(stringResource(R.string.torrents_save_to)) }
                }
                // Without metadata there are no piece hashes to check against
                when {
                    queuedToVerify -> TextButton(onClick = onCancelVerify) { Text(stringResource(R.string.torrents_verify_cancel)) }
                    !gettingMetadata && torrent.status != TorrentStatus.VERIFYING && torrent.status != TorrentStatus.QUEUED_TO_VERIFY ->
                        TextButton(onClick = onVerify) { Text(stringResource(R.string.torrents_verify)) }
                }
                TextButton(onClick = onRemove) { Text(stringResource(R.string.action_remove), color = MaterialTheme.colorScheme.error) }
            }
        }
        PrimaryScrollableTabRow(selectedTabIndex = pager.currentPage, edgePadding = 8.dp) {
            listOf(
                stringResource(R.string.torrent_tab_overview),
                stringResource(R.string.torrent_tab_files, details.files.size),
                stringResource(R.string.torrent_tab_peers, details.peers.size),
                stringResource(R.string.torrent_tab_trackers, details.trackers.size),
            ).forEachIndexed { index, label ->
                Tab(selected = pager.currentPage == index, onClick = { scope.launch { pager.animateScrollToPage(index) } }, text = { Text(label) })
            }
        }
        HorizontalPager(pager, Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.Top) { page ->
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                when (page) {
                    0 -> overview(details, folder)
                    1 -> files(details)
                    2 -> peers(details.peers)
                    else -> trackers(details.trackers)
                }
            }
        }
    }
}

/**
 * One cell per piece, or per run of pieces when there are more than fit: the share of verified ones,
 * or, in a cell without them, of the missing ones connected peers have.
 */
@Composable
private fun PieceMap(pieces: ByteArray, available: ByteArray, count: Int) {
    val done = MaterialTheme.colorScheme.primary
    val atPeers = MaterialTheme.colorScheme.tertiary
    val missing = MaterialTheme.colorScheme.surfaceVariant
    Canvas(Modifier.fillMaxWidth().height(16.dp).padding(vertical = 2.dp)) {
        val cells = minOf(count, (size.width / 3.dp.toPx()).toInt().coerceAtLeast(1))
        val width = size.width / cells
        for (cell in 0 until cells) {
            val from = cell * count / cells
            val to = maxOf(from + 1, (cell + 1) * count / cells)
            val have = (from until to).count { hasPiece(pieces, it) }
            val share = have.toFloat() / (to - from)
            drawRect(missing, Offset(cell * width, 0f), Size(width, size.height))
            if (share > 0f) {
                drawRect(done.copy(alpha = 0.3f + 0.7f * share), Offset(cell * width, 0f), Size(width, size.height))
            } else {
                val shareAtPeers = (from until to).count { hasPiece(available, it) }.toFloat() / (to - from)
                if (shareAtPeers > 0f) drawRect(atPeers.copy(alpha = 0.2f + 0.4f * shareAtPeers), Offset(cell * width, 0f), Size(width, size.height))
            }
        }
    }
}

/** Colours of [PieceMap]. */
@Composable
private fun PieceLegend() {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        LegendItem(MaterialTheme.colorScheme.primary, stringResource(R.string.torrent_legend_have))
        LegendItem(MaterialTheme.colorScheme.tertiary.copy(alpha = 0.5f), stringResource(R.string.torrent_legend_peers))
        LegendItem(MaterialTheme.colorScheme.surfaceVariant, stringResource(R.string.torrent_legend_missing))
    }
}

@Composable
private fun LegendItem(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(10.dp).background(color, RoundedCornerShape(2.dp)))
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Whether [bitfield] has [piece]: the highest bit of the first byte is piece 0. */
private fun hasPiece(bitfield: ByteArray, piece: Int): Boolean =
    piece / 8 < bitfield.size && (bitfield[piece / 8].toInt() shr (7 - piece % 8)) and 1 == 1

private fun LazyListScope.overview(details: TorrentDetails, folder: String) {
    val torrent = details.item
    item {
        val context = LocalContext.current
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            InfoRow(stringResource(R.string.torrent_speed), "↓ ${RouterStateText.speed(context, torrent.rateDownload)}  ↑ ${RouterStateText.speed(context, torrent.rateUpload)}")
            if (torrent.leftUntilDone > 0) {
                val left = RouterStateText.bytes(context, torrent.leftUntilDone)
                InfoRow(
                    stringResource(R.string.torrent_left),
                    if (torrent.eta >= 0) "$left · ${stringResource(R.string.torrents_eta, RouterStateText.duration(torrent.eta))}" else left,
                )
            }
            InfoRow(stringResource(R.string.torrent_downloaded), RouterStateText.bytes(context, torrent.downloaded))
            InfoRow(stringResource(R.string.torrent_uploaded), RouterStateText.bytes(context, torrent.uploaded))
            InfoRow(stringResource(R.string.torrent_ratio), torrent.sessionRatio?.let { "%.2f".format(it) } ?: "—")
            InfoRow(stringResource(R.string.torrent_peers), stringResource(R.string.torrents_peers, torrent.peersConnected, torrent.peersSendingToUs, torrent.peersGettingFromUs))
            if (details.pieceCount > 0) {
                InfoRow(stringResource(R.string.torrent_pieces), stringResource(R.string.torrent_pieces_value, details.pieceCount, RouterStateText.bytes(context, details.pieceSize)))
                // What can be downloaded from the connected peers: the pieces here and theirs
                if (torrent.leftUntilDone > 0) {
                    val reachable = (0 until details.pieceCount).count { hasPiece(details.pieces, it) || hasPiece(details.piecesAvailable, it) }
                    InfoRow(stringResource(R.string.torrent_available), "${reachable * 100 / details.pieceCount}%")
                }
            }
            if (torrent.hash.isNotEmpty()) InfoRow(stringResource(R.string.torrent_hash), torrent.hash, monospace = true, copy = torrent.hash)
            if (details.magnet.isNotEmpty()) InfoRow(stringResource(R.string.torrents_magnet), details.magnet, monospace = true, copy = details.magnet, maxLines = 2)
            if (folder.isNotEmpty()) InfoRow(stringResource(R.string.torrent_folder), folder, copy = folder, maxLines = 3)
        }
    }
}

private fun LazyListScope.files(details: TorrentDetails) {
    if (details.files.isEmpty()) {
        item { Placeholder(stringResource(R.string.torrents_metadata)) }
        return
    }
    items(details.files) { file -> FileRow(file) }
}

@Composable
private fun FileRow(file: TorrentFile) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(file.name.ifEmpty { "—" }, style = MaterialTheme.typography.bodyMedium)
        // An empty file has nothing to download: its size alone
        val share = if (file.length > 0) (file.completed.toDouble() / file.length).coerceIn(0.0, 1.0) else null
        share?.let { LinearProgressIndicator(progress = { it.toFloat() }, modifier = Modifier.fillMaxWidth()) }
        Text(
            if (share == null) RouterStateText.bytes(context, file.length)
            else "${RouterStateText.bytes(context, file.completed)} / ${RouterStateText.bytes(context, file.length)} · ${(share * 100).toInt()}%",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
}

private fun LazyListScope.peers(peers: List<TorrentPeer>) {
    if (peers.isEmpty()) {
        item { Placeholder(stringResource(R.string.torrent_peers_none)) }
        return
    }
    // No keys: a peer can be connected twice and a tracker listed twice, and a repeated key crashes the list
    items(peers.sortedByDescending { it.rateDownload + it.rateUpload }) { peer -> PeerRow(peer) }
}

@Composable
private fun PeerRow(peer: TorrentPeer) {
    val context = LocalContext.current
    val address = remember(peer.identHash) { b32OfIdentHash(peer.identHash) }
    Row(
        Modifier.fillMaxWidth()
            .clickable(enabled = address != null, onClickLabel = stringResource(R.string.tunnels_copy)) { address?.let { copyToClipboard(context, it) } }
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                listOfNotNull(address?.take(8)?.plus("…"), peer.client.ifEmpty { null }).joinToString(" · ").ifEmpty { "—" },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOfNotNull(
                    stringResource(if (peer.incoming) R.string.torrent_peer_incoming else R.string.torrent_peer_outgoing),
                    "PEX".takeIf { peer.fromPex },
                    "DHT".takeIf { peer.fromDht },
                    "${(peer.progress * 100).toInt()}%",
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                "↓ ${RouterStateText.speed(context, peer.rateDownload)}",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (peer.downloadingFrom) FontWeight.Medium else null,
            )
            Text(
                "↑ ${RouterStateText.speed(context, peer.rateUpload)}",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (peer.uploadingTo) FontWeight.Medium else null,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
}

private fun LazyListScope.trackers(trackers: List<TorrentTracker>) {
    if (trackers.isEmpty()) {
        item { Placeholder(stringResource(R.string.torrent_trackers_none)) }
        return
    }
    items(trackers) { tracker -> TrackerRow(tracker) }
}

@Composable
private fun TrackerRow(tracker: TorrentTracker) {
    val now = System.currentTimeMillis() / 1000
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(tracker.host.ifEmpty { tracker.announce }.ifEmpty { "—" }, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                stringResource(R.string.torrent_tracker_counts, tracker.seeders, tracker.leechers, tracker.peers),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(Modifier.padding(start = 8.dp), horizontalAlignment = Alignment.End) {
            val error = tracker.error
            when {
                error != null -> Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.End)
                tracker.lastAnnounceTime == 0L -> Text(stringResource(R.string.torrent_tracker_waiting), style = MaterialTheme.typography.bodySmall)
                else -> Text(stringResource(R.string.torrent_tracker_ok), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            if (tracker.nextAnnounceTime > now) {
                Text(
                    stringResource(R.string.torrent_tracker_next, RouterStateText.duration(tracker.nextAnnounceTime - now)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
}

@Composable
private fun InfoRow(label: String, value: String, monospace: Boolean = false, copy: String? = null, maxLines: Int = 1) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth()
            .let { if (copy != null) it.clickable(onClickLabel = stringResource(R.string.tunnels_copy)) { copyToClipboard(context, copy) } else it }
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = if (monospace) FontFamily.Monospace else null,
            textAlign = TextAlign.End,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun Placeholder(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
}

/** Address of a peer from its ident hash in the Base64 of I2P ("-" and "~" for "+" and "/"). */
private fun b32OfIdentHash(identHash: String): String? = runCatching {
    val hash = Base64.decode(identHash.replace('-', '+').replace('~', '/'), Base64.DEFAULT)
    if (hash.size == 32) I2pAddress.base32(hash) + ".b32.i2p" else null
}.getOrNull()

/** The name, or the info hash of a magnet link without a name until its metadata is received. */
internal val TorrentItem.displayName: String
    get() = name.ifEmpty { hash }

/**
 * Getting metadata, or the status; with the checked share while the data is verified. A torrent in the
 * verification queue of the app is shown as i2pd would show its own.
 */
@Composable
internal fun TorrentItem.statusText(queuedToVerify: Boolean = false): String = when {
    metadataPercent < 1.0 -> stringResource(R.string.torrents_metadata)
    queuedToVerify && status != TorrentStatus.VERIFYING -> stringResource(R.string.torrent_status_queued_verify)
    status == TorrentStatus.VERIFYING -> "${stringResource(status.label)} ${(recheckProgress * 100).toInt()}%"
    else -> stringResource(status.label)
}

/** Uploaded to downloaded since the start of the router; null when nothing was downloaded. */
internal val TorrentItem.sessionRatio: Double?
    get() = if (downloaded > 0) uploaded.toDouble() / downloaded else null

internal val TorrentStatus.label: Int
    get() = when (this) {
        TorrentStatus.STOPPED -> R.string.torrent_status_stopped
        TorrentStatus.QUEUED_TO_VERIFY -> R.string.torrent_status_queued_verify
        TorrentStatus.VERIFYING -> R.string.torrent_status_verifying
        TorrentStatus.QUEUED_TO_DOWNLOAD -> R.string.torrent_status_queued_download
        TorrentStatus.DOWNLOADING -> R.string.torrent_status_downloading
        TorrentStatus.QUEUED_TO_SEED -> R.string.torrent_status_queued_seed
        TorrentStatus.SEEDING -> R.string.torrent_status_seeding
    }
