package dev.olaf.oscanner.feature.settings

import android.app.Application
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.olaf.oscanner.core.ocr.VisionPack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class ModelPacksViewModel(app: Application) : AndroidViewModel(app) {
    private val pack = VisionPack(app)
    var options by mutableStateOf(pack.profiles())
        private set
    var selected by mutableStateOf(pack.active)
        private set
    var message by mutableIntStateOf(0)
        private set
    val progress = MutableStateFlow(-1L)

    fun refresh() {
        options = pack.profiles()
        selected = pack.active
    }

    fun select(value: String) {
        pack.select(value)
        message = 0
        refresh()
    }

    fun importZip(uri: Uri) {
        if (progress.value >= 0) return
        progress.value = 0
        message = 0
        viewModelScope.launch {
            try {
                pack.install(progress = { progress.value = it }) {
                    checkNotNull(getApplication<Application>().contentResolver.openInputStream(uri))
                }
                message = R.string.pack_ok
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = R.string.pack_fail
            } finally {
                refresh()
                progress.value = -1
            }
        }
    }
}

@Composable
internal fun ModelPacksCard(vm: ModelPacksViewModel = viewModel()) {
    val bytes by vm.progress.collectAsState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) vm.importZip(it)
    }
    LaunchedEffect(vm) { vm.refresh() }
    SettingsCard {
        Text(stringResource(R.string.pack_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.pack_hint), style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))
        Button(onClick = { picker.launch(arrayOf("*/*")) }, enabled = bytes < 0, modifier = Modifier.fillMaxWidth()) {
            Text(if (bytes < 0) stringResource(R.string.pack_import)
                else stringResource(R.string.pack_progress, bytes / 1_000_000))
        }
        if (bytes >= 0) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (vm.message != 0) Text(stringResource(vm.message), color = if (vm.message == R.string.pack_fail)
            MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        if (vm.options.isNotEmpty()) {
            Text(stringResource(R.string.pack_active,vm.selected), style = MaterialTheme.typography.bodyMedium)
            for (profile in vm.options) {
                if (profile != "BF16" && profile != vm.selected) {
                    TextButton({ vm.select(profile) }, enabled = bytes < 0) {
                        Text(stringResource(R.string.pack_switch,profile))
                    }
                }
            }
        }
    }
}
