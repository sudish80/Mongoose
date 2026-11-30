package dev.ollamobile.app.ui.screens.models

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.ollamobile.app.ui.components.AppButton
import dev.ollamobile.app.ui.components.AppCard
import dev.ollamobile.app.ui.components.AppProgressBar
import dev.ollamobile.app.ui.components.ButtonVariant
import dev.ollamobile.app.ui.components.LabelValueRow
import dev.ollamobile.app.ui.components.ScreenHeader
import dev.ollamobile.app.ui.theme.AppType
import dev.ollamobile.app.ui.theme.BlueLight
import dev.ollamobile.app.ui.theme.White
import dev.ollamobile.app.ui.formatBytes
import dev.ollamobile.app.ui.formatPercent

@Composable
fun ModelsScreen(viewModel: ModelsViewModel, animateEffects: Boolean) {
    val ui by viewModel.ui.collectAsState()
    val openDoc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importViaUri(uri)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            ScreenHeader(
                title = "Models",
                action = {
                    AppButton("Import GGUF", onClick = { openDoc.launch(arrayOf("application/octet-stream", "*/*")) }, variant = ButtonVariant.OUTLINED)
                },
            )
        }

        item {
            AppCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LabelValueRow(
                        label = "Storage",
                        value = "${formatBytes(ui.storageUsedBytes)} used · ${formatBytes(ui.storageFreeBytes)} free",
                    )
                    AppProgressBar(
                        progress = if (ui.storageTotalBytes > 0) ui.storageUsedBytes.toFloat() / ui.storageTotalBytes else 0f,
                        animate = animateEffects,
                    )
                }
            }
        }

        items(ui.cards, key = { it.name }) { card ->
            ModelCard(
                card = card,
                animate = animateEffects,
                onLoad = { viewModel.load(card.name) },
                onUnload = { viewModel.unload() },
                onDownload = { viewModel.download(card.name) },
                onCancel = { viewModel.cancelDownload(card.name) },
                onDelete = { viewModel.delete(card.name) },
                onRename = { viewModel.requestRename(card.name) },
                onInfo = { viewModel.showInfo(card.name) },
            )
        }

        ui.error?.let { err ->
            item {
                Text(
                    err,
                    style = AppType.caption,
                    color = White,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
            }
        }

        item { Spacer(Modifier.height(8.dp)) }
    }

    ui.infoModel?.let { info ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { viewModel.dismissInfo() },
            containerColor = dev.ollamobile.app.ui.theme.Surface,
            titleContentColor = White,
            textContentColor = White,
            title = { Text(info.displayName, style = AppType.subtitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    LabelValueRow("Name", info.name)
                    LabelValueRow("Model", info.displayName)
                    LabelValueRow("Architecture", info.arch.ifEmpty { "—" })
                    LabelValueRow("Quantization", info.quant.ifEmpty { "—" })
                    LabelValueRow("Size", formatBytes(info.sizeBytes))
                    LabelValueRow("Context (train)", info.ctxTrain?.toString() ?: "—")
                    LabelValueRow("Digest", info.digest ?: "—")
                    LabelValueRow("Source", info.sourceKind)
                }
            },
            confirmButton = {
                AppButton("Close", onClick = { viewModel.dismissInfo() })
            },
        )
    }

    ui.renameModel?.let { name ->
        var newName by androidx.compose.runtime.remember(name) { androidx.compose.runtime.mutableStateOf("") }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { viewModel.dismissRename() },
            containerColor = dev.ollamobile.app.ui.theme.Surface,
            titleContentColor = White,
            textContentColor = White,
            title = { Text("Rename model", style = AppType.subtitle) },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    placeholder = { Text("Display name", style = AppType.caption) },
                    singleLine = true,
                )
            },
            confirmButton = {
                AppButton("Save", onClick = { if (newName.isNotBlank()) viewModel.rename(name, newName) })
            },
            dismissButton = {
                AppButton("Cancel", onClick = { viewModel.dismissRename() }, variant = ButtonVariant.OUTLINED)
            },
        )
    }
}

@Composable
private fun ModelCard(
    card: ModelCardState,
    animate: Boolean,
    onLoad: () -> Unit,
    onUnload: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onRename: () -> Unit,
    onInfo: () -> Unit,
) {
    AppCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(card.displayName, style = AppType.subtitle)
                    Text(card.subtitle, style = AppType.caption)
                }
                val statusText = when (card.status) {
                    ModelStatus.LOADED -> "Loaded"
                    ModelStatus.DOWNLOADED -> "Downloaded"
                    ModelStatus.DOWNLOADING -> "Downloading ${formatPercent(card.progress)}"
                    ModelStatus.NOT_DOWNLOADED -> "Not downloaded"
                }
                Text(statusText, style = AppType.caption, color = if (card.status == ModelStatus.LOADED) BlueLight else White)
            }

            if (card.status == ModelStatus.DOWNLOADING) {
                AppProgressBar(progress = card.progress, animate = animate)
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                when (card.status) {
                    ModelStatus.LOADED -> {
                        AppButton("Unload", onClick = onUnload, variant = ButtonVariant.OUTLINED)
                    }
                    ModelStatus.DOWNLOADED -> {
                        AppButton("Load", onClick = onLoad)
                    }
                    ModelStatus.DOWNLOADING -> {
                        AppButton("Cancel", onClick = onCancel, variant = ButtonVariant.OUTLINED)
                    }
                    ModelStatus.NOT_DOWNLOADED -> {
                        AppButton("Download", onClick = onDownload)
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                Text("Rename", style = AppType.caption, modifier = Modifier.padding(end = 12.dp).clickableText { onRename() })
                Text("Info", style = AppType.caption, modifier = Modifier.padding(end = 12.dp).clickableText { onInfo() })
                Text("Delete", style = AppType.caption, color = White, modifier = Modifier.clickableText { onDelete() })
            }
        }
    }
}

private fun Modifier.clickableText(onClick: () -> Unit): Modifier = this.then(
    androidx.compose.foundation.clickable(onClick = onClick),
)
