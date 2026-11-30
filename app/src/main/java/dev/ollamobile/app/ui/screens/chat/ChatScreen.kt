package dev.ollamobile.app.ui.screens.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.ollamobile.app.ui.components.AiOrb
import dev.ollamobile.app.ui.components.AppButton
import dev.ollamobile.app.ui.components.AppCard
import dev.ollamobile.app.ui.components.ButtonVariant
import dev.ollamobile.app.ui.components.ScreenHeader
import dev.ollamobile.app.ui.components.StatusDot
import dev.ollamobile.app.ui.components.StreamingCursor
import dev.ollamobile.app.ui.components.MarkdownText
import dev.ollamobile.app.ui.theme.AppType
import dev.ollamobile.app.ui.theme.Blue
import dev.ollamobile.app.ui.theme.BlueDeep
import dev.ollamobile.app.ui.theme.Border
import dev.ollamobile.app.ui.theme.Muted
import dev.ollamobile.app.ui.theme.Surface
import dev.ollamobile.app.ui.theme.White
import dev.ollamobile.core.db.MessageEntity

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(viewModel: ChatViewModel, animateEffects: Boolean) {
    val ui by viewModel.ui.collectAsState()
    val clipboard = LocalClipboard.current
    fun copyText(text: String) {
        clipboard.setClipEntry(ClipEntry(AnnotatedString(text)))
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            title = "Chat",
            subtitle = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusDot(active = ui.isGenerating || ui.loadedModelName != null)
                    Text(
                        ui.loadedModelName?.let { "$it · ${ui.loadedQuant ?: "?"}" } ?: "no model loaded",
                        style = AppType.caption,
                        modifier = Modifier.clickable { viewModel.showModelPicker() },
                    )
                }
            },
            action = {
                AppButton("New chat", onClick = { viewModel.newChat() }, variant = ButtonVariant.OUTLINED)
            },
        )

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(ui.messages, key = { it.id }) { msg ->
                MessageItem(
                    message = msg,
                    generating = false,
                    tokenRate = 0.0,
                    onCopy = { copyText(msg.content) },
                    onRegenerate = { viewModel.regenerate() },
                    isLast = msg.id == ui.messages.lastOrNull()?.id,
                )
            }
            if (ui.isGenerating) {
                item(key = "draft") {
                    DraftItem(
                        text = ui.draftText,
                        tokenRate = ui.tokenRate,
                        onStop = { viewModel.stop() },
                    )
                }
            }
        }

        ui.lastError?.let { err ->
            Text(
                err,
                style = AppType.caption,
                color = White,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .border(1.dp, Blue, RoundedCornerShape(10.dp))
                    .padding(10.dp),
            )
        }

        InputRow(
            value = ui.input,
            generating = ui.isGenerating,
            onValueChange = viewModel::setInput,
            onSend = { viewModel.send() },
            onStop = { viewModel.stop() },
        )
    }

    if (ui.showModelPicker) {
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { viewModel.dismissModelPicker() }) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Select model", style = AppType.subtitle)
                ui.downloadedModels.forEach { name ->
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (name == ui.loadedModelName) BlueDeep else Surface)
                            .border(1.dp, if (name == ui.loadedModelName) Blue else Border, RoundedCornerShape(10.dp))
                            .clickable { viewModel.selectModel(name) }
                            .padding(12.dp),
                    ) {
                        Text(name, style = AppType.body.copy(color = if (name == ui.loadedModelName) White else Muted))
                    }
                }
                if (ui.downloadedModels.isEmpty()) {
                    Text("No models installed yet.", style = AppType.caption)
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun MessageItem(
    message: MessageEntity,
    generating: Boolean,
    tokenRate: Double,
    onCopy: () -> Unit,
    onRegenerate: () -> Unit,
    isLast: Boolean,
) {
    if (message.role == "user") {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Box(
                Modifier
                    .widthIn(max = 300.dp)
                    .clip(
                        RoundedCornerShape(
                            topStart = 14.dp, topEnd = 14.dp,
                            bottomStart = 14.dp, bottomEnd = 4.dp,
                        ),
                    )
                    .background(BlueDeep)
                    .border(1.dp, Blue, RoundedCornerShape(14.dp, 14.dp, 14.dp, 4.dp))
                    .padding(12.dp),
            ) {
                Text(message.content, style = AppType.body, color = White)
            }
        }
    } else {
        AppCard(modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    MarkdownText(message.content)
                    Row(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            formatFooter(tokenRate, message.completionTokens),
                            style = AppType.caption,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppButton("Copy", onClick = onCopy, variant = ButtonVariant.OUTLINED)
                            AppButton("Regenerate", onClick = onRegenerate, variant = ButtonVariant.OUTLINED)
                        }
                    }
                }
                Box(Modifier.padding(start = 8.dp, top = 4.dp)) {
                    AiOrb(size = 28.dp, active = generating)
                }
            }
        }
    }
}

@Composable
private fun DraftItem(
    text: String,
    tokenRate: Double,
    onStop: () -> Unit,
) {
    AppCard(modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                if (text.isEmpty()) {
                    Text("…", style = AppType.body, color = Muted)
                } else {
                    MarkdownText(text)
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(formatFooter(tokenRate, null), style = AppType.caption)
                    AppButton("Stop", onClick = onStop, variant = ButtonVariant.INVERSE)
                }
            }
            Box(Modifier.padding(start = 8.dp, top = 4.dp)) {
                AiOrb(size = 28.dp, active = true)
            }
        }
        Box(Modifier.fillMaxWidth()) {
            StreamingCursor(visible = true, modifier = Modifier.align(Alignment.CenterStart).padding(start = 4.dp))
        }
    }
}

@Composable
private fun InputRow(
    value: String,
    generating: Boolean,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .weight(1f)
                .heightIn(min = 44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Surface)
                .border(1.dp, Border, RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            androidx.compose.foundation.text.BasicTextField(
                value = value,
                onValueChange = onValueChange,
                textStyle = AppType.body,
                cursorBrush = androidx.compose.ui.graphics.SolidColor(dev.ollamobile.app.ui.theme.BlueLight),
                modifier = Modifier.fillMaxSize(),
                decorationBox = { inner ->
                    if (value.isEmpty()) {
                        Text("Message the model", style = AppType.caption)
                    }
                    inner()
                },
            )
        }
        AppButton(
            text = if (generating) "Stop" else "Send",
            onClick = if (generating) onStop else onSend,
            variant = if (generating) ButtonVariant.INVERSE else ButtonVariant.PRIMARY,
            enabled = generating || value.isNotBlank(),
        )
    }
}

private fun formatFooter(tokenRate: Double, tokens: Int?): String {
    val tps = if (tokenRate > 0) String.format("%.1f tok/s", tokenRate) else "— tok/s"
    val n = tokens?.let { "$it tokens" } ?: "— tokens"
    return "$tps · $n"
}
