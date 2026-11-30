package dev.ollamobile.app

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.ollamobile.core.runtime.RuntimePhase

/**
 * Minimal, functional debug screen for Milestone 1. It exercises the real
 * runtime: import, load, generate (streaming), stop, unload, and the API
 * server used by scripts/smoke_test.sh.
 */
@Composable
fun AppScaffold(viewModel: DebugViewModel) {
    val ui by viewModel.ui.collectAsState()

    var tab by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("debug") }

    Scaffold(
        bottomBar = {
            Row(modifier = Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                TextButton(onClick = { tab = "debug" }) { Text("Debug") }
                TextButton(onClick = { tab = "licenses" }) { Text("Licenses") }
            }
        },
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize()) {
            when (tab) {
                "licenses" -> LicensesScreen()
                else -> DebugScreen(viewModel, ui)
            }
        }
    }
}

@Composable
private fun DebugScreen(viewModel: DebugViewModel, ui: DebugUiState) {
    val context = LocalContext.current
    val openDoc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) viewModel.importViaUri(uri)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text("Milestone 1 — native inference", style = MaterialTheme.typography.titleLarge)
            Text(
                "Push a small GGUF to the phone: adb push model.gguf /sdcard/Download/",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("Model store", style = MaterialTheme.typography.titleMedium)
                    ui.importedModels.forEach { name ->
                        Text(name, style = MaterialTheme.typography.bodyMedium)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { openDoc.launch(arrayOf("application/octet-stream", "*/*")) }) {
                            Text("Import (SAF)")
                        }
                        Button(onClick = {
                            viewModel.importPath("/sdcard/Download/test-model.gguf")
                        }) {
                            Text("Import /sdcard/Download/test-model.gguf")
                        }
                        TextButton(onClick = { viewModel.refreshModels() }) { Text("Refresh") }
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("Runtime", style = MaterialTheme.typography.titleMedium)
                    val phase = ui.rpmState.phase
                    when (phase) {
                        is RuntimePhase.Loaded -> {
                            Text("Loaded: ${phase.modelName} ($phase.actualContext ctx, ${phase.info.quantization})")
                            Text("Backend: ${phase.info.backend} · mmap=${phase.mmap}")
                            Text("Params: ${phase.info.parameterLabel} · template=${phase.info.hasTemplate}")
                            Button(onClick = { viewModel.unloadModel() }) { Text("Unload") }
                        }
                        is RuntimePhase.Loading -> Text("Loading ${phase.modelName}…")
                        else -> {
                            Text("Nothing loaded", style = MaterialTheme.typography.bodyMedium)
                            OutlinedTextField(
                                value = ui.modelPath,
                                onValueChange = viewModel::setModelPath,
                                modifier = Modifier.fillMaxWidth(),
                                placeholder = { Text("GGUF path (e.g. /data/user/0/dev.ollamobile.debug/files/models/…)") },
                            )
                            Button(onClick = { viewModel.loadModel() }, enabled = !ui.loading) {
                                Text(if (ui.loading) "Loading…" else "Load model")
                            }
                        }
                    }
                    ui.loadMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("Generate", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = ui.prompt,
                        onValueChange = viewModel::setPrompt,
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3,
                        placeholder = { Text("Prompt (raw mode)") },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { viewModel.generate() }, enabled = !ui.isGenerating) {
                            Text("Generate")
                        }
                        Button(onClick = { viewModel.stopGenerate() }, enabled = ui.isGenerating) {
                            Text("Stop")
                        }
                        TextButton(onClick = { viewModel.clearOutput() }) { Text("Clear") }
                    }
                    if (ui.tokensPerSecond > 0) {
                        Text("Speed: ${"%.1f".format(ui.tokensPerSecond)} tok/s")
                    }
                    ui.lastError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    SelectionContainer {
                        Text(
                            ui.output,
                            modifier = Modifier.fillMaxWidth().height(180.dp)
                                .verticalScroll(rememberScrollState()),
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("API server", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (ui.serverRunning) "Running on 127.0.0.1:${ui.serverPort} — try: adb forward tcp:11434 tcp:11434 && curl http://localhost:11434/api/version"
                        else "Stopped (localhost only)",
                    )
                    Button(onClick = { viewModel.toggleServer() }) {
                        Text(if (ui.serverRunning) "Stop server" else "Start server")
                    }
                }
            }
        }
    }
}

@Composable
private fun LicensesScreen() {
    val context = LocalContext.current
    val text = remember { context.assets.open("THIRD_PARTY_NOTICES.txt").bufferedReader().use { it.readText() } }
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text("Third-party notices", style = MaterialTheme.typography.titleLarge)
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        SelectionContainer {
            Text(text, style = MaterialTheme.typography.bodySmall)
        }
    }
}
