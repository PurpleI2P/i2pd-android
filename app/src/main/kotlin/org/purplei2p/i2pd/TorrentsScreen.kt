package org.purplei2p.i2pd

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle as AndroidLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.purplei2p.i2pd.config.TunnelInfo
import org.purplei2p.i2pd.service.DhtStats
import org.purplei2p.i2pd.service.RouterController
import org.purplei2p.i2pd.service.RouterStateText
import org.purplei2p.i2pd.service.TorrentAdded
import org.purplei2p.i2pd.service.TorrentDetails
import org.purplei2p.i2pd.service.TorrentItem
import org.purplei2p.i2pd.service.TorrentStatus
import org.purplei2p.i2pd.service.TorrentsRpc
import org.purplei2p.i2pd.service.TorrentsStats
import java.io.IOException
import org.purplei2p.i2pd.service.R as ServiceR

private class TorrentFileTooLarge : IOException()

/** .torrent files larger than this are not real torrent metadata. */
private const val MAX_TORRENT_FILE = 10L * 1024 * 1024

/** Torrent whose files go into the folder being picked. */
private data class ExportRequest(val id: Int, val hash: String, val name: String) {
    constructor(torrent: TorrentItem) : this(torrent.id, torrent.hash, torrent.displayName)

    companion object {
        val Saver = listSaver<ExportRequest?, Any>(
            save = { if (it == null) emptyList() else listOf(it.id, it.hash, it.name) },
            restore = { saved -> if (saved.isEmpty()) null else ExportRequest(saved[0] as Int, saved[1] as String, saved[2] as String) },
        )
    }
}

/**
 * Torrents of a torrents tunnel through its RPC server: list with progress, adding by a magnet link, an
 * info hash or a .torrent file, start, stop, reannounce, verification and removal, the DHT of the tunnel. Refreshed
 * every two seconds while visible.
 *
 * [saved] is the tunnel [path] has now. The router keeps the settings it was started with until a restart,
 * so the screen works with those.
 */
@Composable
fun TorrentsScreen(path: String, saved: TunnelInfo, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val router by RouterController.state(context).collectAsStateWithLifecycle()
    val routerUp = router.lifecycle.hasRouterProcess
    val applied by RouterController.tunnels(context).appliedTorrents.collectAsStateWithLifecycle()
    // Null in a running router that does not have the tunnel yet
    val active = if (routerUp) applied?.find(path, saved.name) else null
    val tunnel = active ?: saved
    val rpc = remember(active?.values) { active?.let(TorrentsRpc::forTunnel) }
    val running = rpc != null

    var torrents by remember { mutableStateOf<List<TorrentItem>?>(null) }
    var stats by remember { mutableStateOf<TorrentsStats?>(null) }
    // Null when dht-stats failed: then there is no switch
    var dht by remember { mutableStateOf<DhtStats?>(null) }
    var unreachable by remember { mutableStateOf<Throwable?>(null) }
    // Resource and its argument, turned into text when drawn (follows configuration changes)
    var message by remember { mutableStateOf<Pair<Int, String>?>(null) }
    // The last failed action, shown instead of a message
    var failure by remember { mutableStateOf<Throwable?>(null) }
    var magnet by rememberSaveable { mutableStateOf("") }
    var removing by remember { mutableStateOf<TorrentItem?>(null) }
    // Saved: the folder picker returns to a new activity if the screen was rotated meanwhile
    var exporting by rememberSaveable(stateSaver = ExportRequest.Saver) { mutableStateOf(null) }
    val exports by TorrentExports.state.collectAsStateWithLifecycle()
    val queuedToVerify by TorrentVerifications.queued.collectAsStateWithLifecycle()
    // The torrent whose page is open, and what was last read for it
    var opened by rememberSaveable { mutableStateOf<Int?>(null) }
    var details by remember { mutableStateOf<TorrentDetails?>(null) }
    // Kept here: back from a torrent page, the list is where it was left
    val listState = rememberLazyListState()

    suspend fun refresh() {
        val client = rpc ?: return
        try {
            opened?.let { id ->
                details = client.details(id)
                // Removed, here or by another client
                if (details == null) opened = null
                unreachable = null
                return
            }
            torrents = client.torrents().sortedBy { it.displayName.lowercase() }
            stats = client.stats()
            dht = runCatching { client.dht() }.getOrNull()
            unreachable = null
        } catch (e: IOException) {
            unreachable = e
        }
    }

    /** Runs an RPC action, reports its error and refreshes the list. */
    fun action(block: suspend (TorrentsRpc) -> Unit) {
        val client = rpc ?: return
        scope.launch {
            try {
                failure = null
                block(client)
            } catch (e: TorrentFileTooLarge) {
                message = R.string.torrents_file_too_large to ""
            } catch (e: IOException) {
                message = null
                failure = e
            }
            refresh()
        }
    }

    fun reportAdded(added: TorrentAdded) {
        message = (if (added.duplicate) R.string.torrents_duplicate else R.string.torrents_added) to added.name
    }

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        action { client ->
            val content = readTorrentFile(context, uri) ?: throw TorrentFileTooLarge()
            reportAdded(client.addTorrentFile(content))
        }
    }

    // "Export files": the torrent is copied into the picked folder and keeps seeding where it is
    val pickTarget = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        val torrent = exporting ?: return@rememberLauncherForActivityResult
        exporting = null
        tree ?: return@rememberLauncherForActivityResult
        val dir = java.io.File(tunnel.values["torrentsdir"].orEmpty())
        action { client ->
            val files = client.files(torrent.id)
            if (files.isEmpty()) throw IOException(torrent.name)
            TorrentExports.start(context, TorrentExports.key(tunnel.name, torrent.hash), dir, files, tree)
        }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    BackHandler(enabled = opened != null) { opened = null }

    LaunchedEffect(rpc, running, opened) {
        if (!running) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(AndroidLifecycle.State.RESUMED) {
            while (true) {
                refresh()
                delay(2000)
            }
        }
    }

    val openedId = opened
    if (running && openedId != null) {
        // What was read for a torrent opened before is not shown for this one
        val shown = details?.takeIf { it.item.id == openedId }
        val item = shown?.item ?: torrents?.firstOrNull { it.id == openedId }
        val exportKey = TorrentExports.key(tunnel.name, item?.hash.orEmpty())
        TorrentDetailsPage(
            title = item?.displayName.orEmpty(),
            details = shown,
            folder = tunnel.values["torrentsdir"].orEmpty(),
            problem = failure?.let { stringResource(R.string.torrents_failed, errorText(it)) }
                ?: unreachable?.let { stringResource(R.string.torrents_unreachable, errorText(it)) },
            onBack = { opened = null },
            onStart = { action { it.start(listOf(openedId)) } },
            onStop = { action { it.stop(listOf(openedId)) } },
            onReannounce = { action { it.reannounce(listOf(openedId)) } },
            queuedToVerify = exportKey in queuedToVerify,
            onVerify = { item?.let { TorrentVerifications.add(tunnel, it.hash) } },
            onCancelVerify = { item?.let { TorrentVerifications.cancel(tunnel.name, it.hash) } },
            onRemove = { removing = item },
            onSave = {
                exporting = item?.let(::ExportRequest)
                pickTarget.launch(null)
            },
            export = exports[exportKey],
            onCancelExport = { TorrentExports.cancel(exportKey) },
            onDismissExport = { TorrentExports.dismiss(exportKey) },
        )
    } else Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text(stringResource(R.string.action_back)) }
            Text(tunnel.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        ApplyBanner(restartOnly = true)
        LazyColumn(Modifier.fillMaxWidth().weight(1f), state = listState, contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // All downloads of the tunnel at once; each button only when it changes something
                    val all = torrents.orEmpty()
                    if (running && all.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = all.any { it.status == TorrentStatus.STOPPED },
                                onClick = { action { it.startAll() } },
                                modifier = Modifier.weight(1f),
                            ) { Text(stringResource(R.string.torrents_start_all)) }
                            OutlinedButton(
                                enabled = all.any { it.status != TorrentStatus.STOPPED },
                                onClick = { action { it.stopAll() } },
                                modifier = Modifier.weight(1f),
                            ) { Text(stringResource(R.string.torrents_stop_all)) }
                        }
                    }
                    OutlinedTextField(
                        value = magnet,
                        onValueChange = { magnet = it.trim() },
                        label = { Text(stringResource(R.string.torrents_magnet_or_hash)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = running && TorrentsRpc.isMagnetOrHash(magnet),
                            onClick = {
                                val link = magnet
                                action { client ->
                                    reportAdded(client.addMagnet(link))
                                    magnet = ""
                                }
                            },
                        ) { Text(stringResource(R.string.torrents_add)) }
                        OutlinedButton(enabled = running, onClick = { pickFile.launch(arrayOf("application/x-bittorrent", "application/octet-stream", "*/*")) }) {
                            Text(stringResource(R.string.torrents_add_file))
                        }
                    }
                    message?.let { (text, argument) -> Text(stringResource(text, argument), style = MaterialTheme.typography.bodyMedium) }
                    failure?.let { Text(stringResource(R.string.torrents_failed, errorText(it)), color = MaterialTheme.colorScheme.error) }
                    when {
                        !routerUp -> Text(stringResource(R.string.torrents_router_stopped), color = MaterialTheme.colorScheme.error)
                        running && unreachable != null -> Text(stringResource(R.string.torrents_unreachable, errorText(unreachable!!)), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            val list = torrents
            if (running && list != null && list.isEmpty()) {
                item {
                    Text(stringResource(R.string.torrents_empty), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 16.dp))
                }
            }
            if (running && list != null) {
                items(list, key = { it.id }) { torrent ->
                    TorrentCard(
                        torrent,
                        onOpen = { opened = torrent.id },
                        onStart = { action { it.start(listOf(torrent.id)) } },
                        onStop = { action { it.stop(listOf(torrent.id)) } },
                        onReannounce = { action { it.reannounce(listOf(torrent.id)) } },
                        onRemove = { removing = torrent },
                        onSave = {
                            exporting = ExportRequest(torrent)
                            pickTarget.launch(null)
                        },
                        queuedToVerify = TorrentExports.key(tunnel.name, torrent.hash) in queuedToVerify,
                        export = exports[TorrentExports.key(tunnel.name, torrent.hash)],
                        onCancelExport = { TorrentExports.cancel(TorrentExports.key(tunnel.name, torrent.hash)) },
                        onDismissExport = { TorrentExports.dismiss(TorrentExports.key(tunnel.name, torrent.hash)) },
                    )
                }
            }
            if (running) {
                stats?.let { s ->
                    item {
                        Column(Modifier.padding(top = 16.dp)) {
                            Text(
                                stringResource(
                                    R.string.torrents_stats, s.torrentCount, s.activeCount,
                                    RouterStateText.speed(context, s.downloadSpeed), RouterStateText.speed(context, s.uploadSpeed),
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            dht?.let { d ->
                                DhtSwitch(d) { on ->
                                    dht = d.copy(enabled = on)
                                    // i2pd switches it asynchronously: dht-stats right away may still show the old state
                                    action { client ->
                                        client.setDht(on)
                                        delay(500)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    removing?.let { torrent ->
        var deleteData by rememberSaveable { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { removing = null },
            text = {
                Column {
                    Text(stringResource(R.string.torrents_remove_confirm, torrent.displayName))
                    Row(
                        Modifier.fillMaxWidth().toggleable(deleteData, role = Role.Checkbox) { deleteData = it }.padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = deleteData, onCheckedChange = null)
                        Text(stringResource(R.string.torrents_remove_data), Modifier.padding(start = 8.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    val withData = deleteData
                    action { it.remove(listOf(torrent.id), withData) }
                }) { Text(stringResource(R.string.action_remove), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}

/** DHT of the tunnel with its node count, switched until the router restarts. */
@Composable
private fun DhtSwitch(dht: DhtStats, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(dht.enabled, role = Role.Switch, onValueChange = onChange).padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                if (dht.enabled) stringResource(R.string.torrents_dht, dht.nodes) else stringResource(R.string.torrents_dht_off),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(stringResource(R.string.torrents_dht_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = dht.enabled, onCheckedChange = null, modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun TorrentCard(
    torrent: TorrentItem,
    onOpen: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onReannounce: () -> Unit,
    onRemove: () -> Unit,
    onSave: () -> Unit,
    queuedToVerify: Boolean,
    export: TorrentExports.Progress?,
    onCancelExport: () -> Unit,
    onDismissExport: () -> Unit,
) {
    val context = LocalContext.current
    val gettingMetadata = torrent.metadataPercent < 1.0
    Card(onClick = onOpen, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(torrent.displayName, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                OpensIndicator()
            }
            LinearProgressIndicator(progress = { torrent.percentDone.toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            Text(
                listOf(
                    torrent.statusText(queuedToVerify),
                    "${(torrent.percentDone * 100).toInt()}%",
                    RouterStateText.bytes(context, torrent.sizeWhenDone),
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                buildList {
                    add("↓ ${RouterStateText.speed(context, torrent.rateDownload)}  ↑ ${RouterStateText.speed(context, torrent.rateUpload)}")
                    add(stringResource(R.string.torrents_peers, torrent.peersConnected, torrent.peersSendingToUs, torrent.peersGettingFromUs))
                    if (torrent.eta >= 0 && torrent.leftUntilDone > 0) add(stringResource(R.string.torrents_eta, RouterStateText.duration(torrent.eta)))
                    torrent.sessionRatio?.let { add(stringResource(R.string.torrents_ratio, it)) }
                }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
                TextButton(onClick = onRemove) { Text(stringResource(R.string.action_remove), color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

@Composable
internal fun ExportProgress(export: TorrentExports.Progress, onCancel: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val sizes = "${RouterStateText.bytes(context, export.copied)} / ${RouterStateText.bytes(context, export.total)}"
    when {
        export.error != null -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.torrents_save_failed, errorText(export.error)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_dismiss)) }
        }
        export.done -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.torrents_saved), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_dismiss)) }
        }
        else -> {
            LinearProgressIndicator(
                progress = { if (export.total > 0) (export.copied.toFloat() / export.total).coerceIn(0f, 1f) else 0f },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.torrents_saving, sizes), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = onCancel) { Text(stringResource(android.R.string.cancel)) }
            }
        }
    }
}

/** Content of a picked .torrent file, null when it is larger than any torrent metadata. */
private suspend fun readTorrentFile(context: Context, uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
    val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot read $uri")
    input.use {
        val bytes = it.readNBytesCompat(MAX_TORRENT_FILE + 1)
        bytes.takeIf { b -> b.size <= MAX_TORRENT_FILE }
    }
}

private fun java.io.InputStream.readNBytesCompat(limit: Long): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (total < limit) {
        val read = read(buffer, 0, minOf(buffer.size.toLong(), limit - total).toInt())
        if (read < 0) break
        out.write(buffer, 0, read)
        total += read
    }
    return out.toByteArray()
}
