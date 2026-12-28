package dev.olaf.oscanner.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.olaf.oscanner.core.data.RunLogs
import dev.olaf.oscanner.core.design.share
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun LogViewer(close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf<File?>(null) }
    var files by remember { mutableStateOf<List<Pair<File, String>>>(emptyList()) }
    var lines by remember(selected) { mutableStateOf<List<String>>(emptyList()) }
    var failed by remember(selected) { mutableStateOf(false) }
    val back = { if (selected == null) close() else selected = null }
    LaunchedEffect(selected) {
        val file = selected
        while (true) {
            if (file == null) {
                val result = withContext(Dispatchers.IO) { runCatching { RunLogs.list(context) } }
                files = result.getOrDefault(emptyList())
                failed = result.isFailure
            } else {
                val result = withContext(Dispatchers.IO) { runCatching { file.readLines() } }
                lines = result.getOrDefault(emptyList())
                failed = result.isFailure
            }
            delay(2500)
        }
    }
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = back) { Text(stringResource(R.string.log_back)) }
                    Text(stringResource(R.string.log_capture), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    selected?.let { file ->
                        TextButton(onClick = {
                            scope.launch {
                                val copy = withContext(Dispatchers.IO) { runCatching { RunLogs.snapshot(context, file) }.getOrNull() }
                                if (copy == null || !context.share(listOf(copy), "text/plain")) {
                                    android.widget.Toast.makeText(context, R.string.log_error, android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }
                        }) { Text(stringResource(R.string.log_share)) }
                    }
                }
                Text(stringResource(R.string.log_hint), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 12.dp))
                if (failed) Text(stringResource(R.string.log_error), color = MaterialTheme.colorScheme.error)
                if (selected == null) {
                    if (files.isEmpty() && !failed) Text(stringResource(R.string.log_empty))
                    LazyColumn {
                        items(files, key = { it.first.name }) { (file, label) ->
                            Text(label, Modifier.fillMaxWidth().clickable { selected = file }.padding(vertical = 18.dp))
                            HorizontalDivider()
                        }
                    }
                } else {
                    SelectionContainer {
                        LazyColumn {
                            items(lines) { line ->
                                Text(line, Modifier.padding(vertical = 3.dp), fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}
