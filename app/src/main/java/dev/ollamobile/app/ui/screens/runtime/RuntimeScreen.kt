package dev.ollamobile.app.ui.screens.runtime

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.ollamobile.app.ui.components.AiOrb
import dev.ollamobile.app.ui.components.AppButton
import dev.ollamobile.app.ui.components.AppCard
import dev.ollamobile.app.ui.components.AppProgressBar
import dev.ollamobile.app.ui.components.ButtonVariant
import dev.ollamobile.app.ui.components.LabelValueRow
import dev.ollamobile.app.ui.components.ScreenHeader
import dev.ollamobile.app.ui.components.StatusDot
import dev.ollamobile.app.ui.theme.AppType
import dev.ollamobile.app.ui.theme.Blue
import dev.ollamobile.app.ui.theme.White
import dev.ollamobile.app.ui.formatBytes
import dev.ollamobile.app.ui.formatTps
import dev.ollamobile.core.runtime.RuntimePhase

@Composable
fun RuntimeScreen(viewModel: RuntimeViewModel, animateEffects: Boolean) {
    val ui by viewModel.ui.collectAsState()

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenHeader(
            title = "Runtime",
            subtitle = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusDot(active = ui.statusActive)
                    Text(ui.statusText, style = AppType.caption, color = White)
                }
            },
        )

        // Loaded model card
        AppCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            val loaded = ui.phase as? RuntimePhase.Loaded
            if (loaded == null) {
                Text("No model loaded", style = AppType.body, color = White)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Loaded model", style = AppType.caption)
                    Text(loaded.modelName, style = AppType.subtitle)
                    LabelValueRow("Backend", ui.backend)
                    LabelValueRow("Threads", ui.threads.toString())
                    LabelValueRow("Quantization", loaded.info.quantization)
                    LabelValueRow("mmap", if (loaded.mmap) "on" else "off")
                }
            }
        }

        // Generation speed card
        AppCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Box(Modifier.fillMaxWidth()) {
                Column {
                    Text("Generation speed", style = AppType.caption)
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(formatTps(ui.tps), style = AppType.bigMetric)
                        Text(" tok/s", style = AppType.caption, modifier = Modifier.padding(bottom = 6.dp))
                    }
                    Text(
                        "eval ${ui.evalTokens} · prompt ${ui.promptTokens}",
                        style = AppType.caption,
                    )
                }
                Box(Modifier.align(Alignment.TopEnd).padding(top = 14.dp, end = 20.dp)) {
                    AiOrb(size = 56.dp, active = ui.statusActive)
                }
            }
        }

        // Memory card
        AppCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LabelValueRow(
                    label = "Memory",
                    value = if (ui.memoryTotalBytes > 0) "${formatBytes(ui.memoryUsedBytes)} / ${formatBytes(ui.memoryTotalBytes)}" else "—",
                )
                AppProgressBar(
                    progress = if (ui.memoryTotalBytes > 0) ui.memoryUsedBytes.toFloat() / ui.memoryTotalBytes else 0f,
                    animate = animateEffects,
                )
                ui.warningLine?.let { warn ->
                    Text(
                        warn,
                        style = AppType.caption,
                        color = White,
                        textAlign = TextAlign.Start,
                        modifier = Modifier.fillMaxWidth()
                            .padding(8.dp)
                            .border(1.dp, Blue, RoundedCornerShape(10.dp))
                            .padding(8.dp),
                    )
                }
            }
        }

        // Context card
        AppCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LabelValueRow(
                    label = "Context",
                    value = if (ui.contextTotal > 0) "${ui.contextUsed} / ${ui.contextTotal} tokens" else "—",
                )
                AppProgressBar(
                    progress = if (ui.contextTotal > 0) ui.contextUsed.toFloat() / ui.contextTotal else 0f,
                    animate = animateEffects,
                )
            }
        }

        // Queue / keep-alive
        AppCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LabelValueRow("Queued requests", ui.activeRequests.toString())
                LabelValueRow("Keep-alive", viewModel.keepAliveLabel())
            }
        }

        AppButton(
            text = "Unload model",
            onClick = { viewModel.unload() },
            variant = ButtonVariant.OUTLINED,
            fillMaxWidth = true,
            modifier = Modifier.padding(horizontal = 16.dp),
        )

        Box(Modifier.height(8.dp))
    }
}
