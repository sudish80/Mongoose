package dev.ollamobile.app.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.ollamobile.app.ui.components.AppButton
import dev.ollamobile.app.ui.components.AppCard
import dev.ollamobile.app.ui.components.ButtonVariant
import dev.ollamobile.app.ui.components.LabelValueRow
import dev.ollamobile.app.ui.components.ScreenHeader
import dev.ollamobile.app.ui.theme.AppType
import dev.ollamobile.app.ui.theme.Blue
import dev.ollamobile.app.ui.theme.BlueDeep
import dev.ollamobile.app.ui.theme.BlueLight
import dev.ollamobile.app.ui.theme.Border
import dev.ollamobile.app.ui.theme.Muted
import dev.ollamobile.app.ui.theme.White
import dev.ollamobile.app.ui.formatBytes

@Composable
fun SettingsScreen(viewModel: SettingsViewModel, animateEffects: Boolean) {
    val ui by viewModel.ui.collectAsState()
    var showLicenses by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenHeader(title = "Settings")

        // --- Sliders ---------------------------------------------------------
        AppCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SliderCard(
                    label = "Context length",
                    value = ui.contextLength.toString(),
                    onValueChange = { _ -> },
                )
                // powers-of-two stepped slider
                val ctxIndex = ui.contextOptions.indexOf(ui.contextLength).coerceAtLeast(0)
                Slider(
                    value = ctxIndex.toFloat(),
                    onValueChange = { index ->
                        viewModel.setContextLength(ui.contextOptions[index.toInt().coerceIn(0, ui.contextOptions.lastIndex)])
                    },
                    valueRange = 0f..(ui.contextOptions.lastIndex).toFloat(),
                    steps = ui.contextOptions.size - 2,
                    colors = sliderColors(),
                )
                ui.memoryWarn?.let { Text(it, style = AppType.caption, color = White) }

                SliderCard(
                    label = "CPU threads",
                    value = if (ui.threads == 0) "auto (${ui.maxThreads})" else ui.threads.toString(),
                    onValueChange = { _ -> },
                )
                Slider(
                    value = ui.threads.coerceIn(1, ui.maxThreads).toFloat(),
                    onValueChange = { v -> viewModel.setThreads(v.toInt().coerceAtLeast(1)) },
                    valueRange = 1f..ui.maxThreads.toFloat(),
                    steps = ui.maxThreads - 2,
                    colors = sliderColors(),
                )

                SliderCard(
                    label = "Temperature",
                    value = String.format("%.2f", ui.temperature),
                    onValueChange = { _ -> },
                )
                Slider(
                    value = ui.temperature.coerceIn(0f, 2f),
                    onValueChange = { v -> viewModel.setTemperature(v) },
                    valueRange = 0f..2f,
                    steps = 39,
                    colors = sliderColors(),
                )
            }
        }

        // --- Toggles ---------------------------------------------------------
        AppCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LabelValueRow("Backend", "CPU")
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("GPU acceleration", style = AppType.body)
                        Text("Experimental — not used by the current engine.", style = AppType.caption)
                    }
                    Switch(
                        checked = ui.gpuAcceleration,
                        onCheckedChange = { viewModel.setGpuAcceleration(it) },
                        colors = SwitchDefaults.colors(
                            checkedTrackColor = Blue,
                            checkedThumbColor = White,
                            uncheckedTrackColor = Border,
                            uncheckedThumbColor = Muted,
                        ),
                    )
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Reduce effects", style = AppType.body)
                        Text("Disable animated orbs and progress shimmer.", style = AppType.caption)
                    }
                    Switch(
                        checked = ui.reduceEffects,
                        onCheckedChange = { viewModel.setReduceEffects(it) },
                        colors = SwitchDefaults.colors(
                            checkedTrackColor = Blue,
                            checkedThumbColor = White,
                            uncheckedTrackColor = Border,
                            uncheckedThumbColor = Muted,
                        ),
                    )
                }
            }
        }

        // --- Rows ------------------------------------------------------------
        AppCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LabelValueRow("Model storage", "${formatBytes(ui.storageUsedBytes)} used")
                LabelValueRow("Default port", ui.port.toString())
                LabelValueRow("Keep-alive", "${ui.keepAliveMinutes} min")
                LabelValueRow("Use mmap", if (ui.useMmap) "on" else "off")
            }
        }

        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            AppButton(
                "Licenses",
                onClick = { showLicenses = true },
                variant = dev.ollamobile.app.ui.components.ButtonVariant.OUTLINED,
            )
        }

        Text(
            "Higher context uses more memory. A warning shows before loads that may not fit.",
            style = AppType.caption,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Text(
            "Model storage: ${formatBytes(ui.storageTotalBytes)} total",
            style = AppType.caption,
            modifier = Modifier.padding(horizontal = 16.dp),
        )

        Box(Modifier.padding(top = 8.dp))
    }

    if (showLicenses) {
        val context = androidx.compose.ui.platform.LocalContext.current
        val notices = androidx.compose.runtime.remember {
            runCatching { context.assets.open("THIRD_PARTY_NOTICES.txt").bufferedReader().use { it.readText() } }
                .getOrDefault("Notices unavailable.")
        }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showLicenses = false },
            containerColor = dev.ollamobile.app.ui.theme.Surface,
            titleContentColor = White,
            textContentColor = White,
            title = { Text("Third-party notices", style = AppType.subtitle) },
            text = {
                androidx.compose.foundation.verticalScroll(androidx.compose.foundation.rememberScrollState())
                    .let { mod ->
                        Text(notices, style = AppType.log, color = White, modifier = mod)
                    }
            },
            confirmButton = {
                AppButton("Close", onClick = { showLicenses = false })
            },
        )
    }
}

@Composable
private fun SliderCard(
    label: String,
    value: String,
    onValueChange: (Float) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = AppType.body, modifier = Modifier.weight(1f))
        Text(value, style = AppType.body.copy(color = BlueLight))
    }
}

@Composable
private fun sliderColors() = SliderDefaults.colors(
    thumbColor = BlueLight,
    activeTrackColor = Blue,
    inactiveTrackColor = Border,
    activeTickColor = BlueLight,
    inactiveTickColor = BlueDeep,
)
