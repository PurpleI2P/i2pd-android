package org.purplei2p.i2pd

import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.purplei2p.i2pd.service.LogEntry
import org.purplei2p.i2pd.service.LogLevel
import org.purplei2p.i2pd.service.RouterController

private val FILTER_LEVELS = listOf(
    LogLevel.ERROR to R.string.logs_level_error,
    LogLevel.WARN to R.string.logs_level_warn,
    LogLevel.INFO to R.string.logs_level_info,
    LogLevel.DEBUG to R.string.logs_level_debug,
)

@Composable
fun LogsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val collector = RouterController.logs(context)
    val entries by collector.entries.collectAsStateWithLifecycle()
    var maxLevel by rememberSaveable { mutableStateOf(LogLevel.DEBUG) }
    var query by rememberSaveable { mutableStateOf("") }

    val shown = remember(entries, maxLevel, query) {
        entries.filter { entry ->
            when (entry) {
                is LogEntry.Line -> (entry.level?.let { it <= maxLevel } ?: true) &&
                    (query.isBlank() || entry.text.contains(query, ignoreCase = true))
                else -> query.isBlank()
            }
        }
    }

    val scope = rememberCoroutineScope()
    var shareError by remember { mutableStateOf<IOException?>(null) }
    shareError?.let { error ->
        AlertDialog(
            onDismissRequest = { shareError = null },
            text = { Text(errorText(error)) },
            confirmButton = { TextButton(onClick = { shareError = null }) { Text(stringResource(R.string.action_dismiss)) } },
        )
    }

    val listState = rememberLazyListState()
    // Follow new lines while the list is scrolled to its end. By the last line, not the count: once the
    // buffer is full, every new line pushes an old one out and the count stays the same
    val atEnd = !listState.canScrollForward
    LaunchedEffect(shown.lastOrNull()?.id) {
        if (atEnd && shown.isNotEmpty()) listState.scrollToItem(shown.lastIndex)
    }

    Column(modifier.fillMaxSize().padding(horizontal = 8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FILTER_LEVELS.forEach { (level, label) ->
                FilterChip(selected = maxLevel == level, onClick = { maxLevel = level }, label = { Text(stringResource(label)) })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(stringResource(R.string.logs_search)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = {
                scope.launch {
                    try {
                        shareLog(context, shown)
                    } catch (e: IOException) {
                        shareError = e
                    }
                }
            }, enabled = shown.isNotEmpty()) {
                Text(stringResource(R.string.action_share))
            }
            TextButton(onClick = { collector.clear() }, enabled = entries.isNotEmpty()) {
                Text(stringResource(R.string.action_clear))
            }
        }
        if (shown.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.logs_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    items(shown, key = { it.id }) { LogRow(it) }
                }
                ScrollButton(listState, shown.lastIndex, Modifier.align(Alignment.BottomEnd).padding(8.dp))
            }
        }
    }
}

/**
 * Jumps to the start or the end of the log, whichever way it was scrolled last. Hidden at the end,
 * where new lines are followed anyway.
 */
@Composable
private fun ScrollButton(listState: LazyListState, lastIndex: Int, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val visible by remember { derivedStateOf { listState.canScrollForward } }
    val toTop by remember { derivedStateOf { listState.lastScrolledBackward && listState.canScrollBackward } }
    AnimatedVisibility(visible, modifier, enter = fadeIn(), exit = fadeOut()) {
        SmallFloatingActionButton(onClick = { scope.launch { listState.scrollToItem(if (toTop) 0 else lastIndex) } }) {
            Icon(
                painterResource(if (toTop) R.drawable.ic_action_scroll_up else R.drawable.ic_action_scroll_down),
                contentDescription = stringResource(if (toTop) R.string.logs_scroll_top else R.string.logs_scroll_end),
            )
        }
    }
}

@Composable
private fun LogRow(entry: LogEntry) {
    val style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
    when (entry) {
        is LogEntry.Line -> Text(
            text = listOfNotNull(entry.time, entry.text).joinToString(" "),
            style = style,
            color = levelColor(entry.level),
            modifier = Modifier.padding(vertical = 1.dp),
        )
        is LogEntry.RouterRestarted -> Marker(stringResource(R.string.logs_router_restarted))
        is LogEntry.Skipped -> Marker(pluralStringResource(R.plurals.logs_skipped, entry.count.toInt(), entry.count))
    }
}

@Composable
private fun Marker(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall.copy(fontStyle = FontStyle.Italic),
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(vertical = 4.dp),
    )
}

@Composable
private fun levelColor(level: LogLevel?): Color = when (level) {
    LogLevel.NONE, LogLevel.CRITICAL, LogLevel.ERROR -> MaterialTheme.colorScheme.error
    LogLevel.WARN -> MaterialTheme.colorScheme.tertiary
    LogLevel.DEBUG -> MaterialTheme.colorScheme.onSurfaceVariant
    LogLevel.INFO, null -> MaterialTheme.colorScheme.onSurface
}

private fun writeLog(context: Context, entries: List<LogEntry>): File {
    val dir = File(context.cacheDir, "logs").apply { mkdirs() }
    val file = File(dir, "i2pd-log.txt")
    file.bufferedWriter().use { out ->
        entries.forEach { entry ->
            when (entry) {
                is LogEntry.Line -> out.appendLine(listOfNotNull(entry.time, entry.level?.name?.lowercase(), entry.text).joinToString(" "))
                is LogEntry.RouterRestarted -> out.appendLine(context.getString(R.string.logs_router_restarted))
                is LogEntry.Skipped -> out.appendLine(context.resources.getQuantityString(R.plurals.logs_skipped, entry.count.toInt(), entry.count))
            }
        }
    }
    return file
}

/** Writes the shown lines to a cache file and offers it to other apps. */
private suspend fun shareLog(context: Context, entries: List<LogEntry>) {
    val file = withContext(Dispatchers.IO) { writeLog(context, entries) }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.logs_share_subject))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, null))
}
