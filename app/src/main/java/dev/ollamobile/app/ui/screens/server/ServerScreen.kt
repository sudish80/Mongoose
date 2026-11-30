package dev.ollamobile.app.ui.screens.server

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.ollamobile.app.ui.components.AppButton
import dev.ollamobile.app.ui.components.AppCard
import dev.ollamobile.app.ui.components.AppCardAccent
import dev.ollamobile.app.ui.components.ButtonVariant
import dev.ollamobile.app.ui.components.LabelValueRow
import dev.ollamobile.app.ui.components.ScreenHeader
import dev.ollamobile.app.ui.components.StatusDot
import dev.ollamobile.app.ui.theme.AppType
import dev.ollamobile.app.ui.theme.BlueLight
import dev.ollamobile.app.ui.theme.White

@Composable
fun ServerScreen(viewModel: ServerViewModel, animateEffects: Boolean) {
    val ui by viewModel.ui.collectAsState()

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenHeader(
            title = "Server",
            subtitle = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusDot(active = ui.running)
                    Text(if (ui.running) "Running" else "Stopped", style = AppType.caption, color = White)
                }
            },
        )

        // Local endpoint card
        AppCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Local endpoint", style = AppType.caption)
                Text(
                    if (ui.running) "http://127.0.0.1:${ui.port}" else "http://127.0.0.1:${ui.port}",
                    style = AppType.body.copy(fontFamily = FontFamily.Monospace, color = White),
                )
                LabelValueRow("Port", ui.port.toString())
                LabelValueRow("Connected clients", ui.clients.toString())
            }
        }

        // LAN card
        if (ui.lanEnabled) {
            AppCardAccent(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("LAN access", style = AppType.subtitle)
                        Text("On", style = AppType.caption, color = BlueLight)
                    }
                    Text(
                        "Exposes the API on your network. Requests require the bearer token below.",
                        style = AppType.caption,
                    )
                    Text(
                        ui.lanToken ?: "—",
                        style = AppType.body.copy(fontFamily = FontFamily.Monospace, color = White),
                        modifier = Modifier.fillMaxWidth().background(dev.ollamobile.app.ui.theme.Black)
                            .padding(10.dp),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppButton("Regenerate token", onClick = { viewModel.regenerateToken() }, variant = ButtonVariant.OUTLINED)
                        AppButton("Disable", onClick = { viewModel.disableLan() }, variant = ButtonVariant.OUTLINED)
                    }
                }
            }
        } else {
            AppCardAccent(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("LAN access", style = AppType.subtitle)
                        Text("Off", style = AppType.caption)
                    }
                    Text(
                        "Off by default. Enabling exposes the API to the network and requires a bearer token for every request.",
                        style = AppType.caption,
                    )
                    AppButton(
                        "Enable LAN access",
                        onClick = { viewModel.requestLanEnable() },
                        variant = ButtonVariant.OUTLINED,
                        fillMaxWidth = true,
                    )
                }
            }
        }

        // Request log
        AppCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Request log", style = AppType.caption)
                if (ui.log.isEmpty()) {
                    Text("No requests yet", style = AppType.log)
                } else {
                    ui.log.take(30).forEach { entry ->
                        val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                            .format(java.util.Date(entry.timestampMs))
                        Text(
                            "$time ${entry.method} ${entry.path} ${entry.status} ${entry.durationMs}ms",
                            style = AppType.log,
                        )
                    }
                }
            }
        }

        ui.lastError?.let { err ->
            Text(
                err,
                style = AppType.caption,
                color = White,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
        }

        // Bottom actions
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AppButton("API docs", onClick = {}, variant = ButtonVariant.OUTLINED, modifier = Modifier.weight(1f))
            if (ui.running) {
                AppButton("Stop server", onClick = { viewModel.stopServer() }, variant = ButtonVariant.INVERSE, modifier = Modifier.weight(1f))
            } else {
                AppButton("Start server", onClick = { viewModel.startServer() }, modifier = Modifier.weight(1f))
            }
        }

        Box(Modifier.padding(top = 8.dp))
    }

    if (ui.showLanConfirm) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { viewModel.cancelLanConfirm() },
            containerColor = dev.ollamobile.app.ui.theme.Surface,
            titleContentColor = White,
            textContentColor = White,
            title = { Text("Enable LAN access?", style = AppType.subtitle) },
            text = {
                Text(
                    "The API will listen on all network interfaces. Every non-local request must include: Authorization: Bearer <token>. You can regenerate the token any time.",
                    style = AppType.body,
                )
            },
            confirmButton = {
                AppButton("Enable", onClick = { viewModel.confirmLanEnable() })
            },
            dismissButton = {
                AppButton("Cancel", onClick = { viewModel.cancelLanConfirm() }, variant = ButtonVariant.OUTLINED)
            },
        )
    }
}
