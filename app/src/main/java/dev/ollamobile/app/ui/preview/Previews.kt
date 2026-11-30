package dev.ollamobile.app.ui.preview

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import dev.ollamobile.app.OllamaApp
import dev.ollamobile.app.ui.screens.chat.ChatScreen
import dev.ollamobile.app.ui.screens.chat.ChatViewModel
import dev.ollamobile.app.ui.screens.models.ModelsScreen
import dev.ollamobile.app.ui.screens.models.ModelsViewModel
import dev.ollamobile.app.ui.screens.runtime.RuntimeScreen
import dev.ollamobile.app.ui.screens.runtime.RuntimeViewModel
import dev.ollamobile.app.ui.screens.server.ServerScreen
import dev.ollamobile.app.ui.screens.server.ServerViewModel
import dev.ollamobile.app.ui.screens.settings.SettingsScreen
import dev.ollamobile.app.ui.screens.settings.SettingsViewModel
import dev.ollamobile.app.ui.theme.OllamaTheme

/**
 * Design previews with fake *state* (never fake runtime values in the real
 * app — previews exist so the design can be inspected without running a
 * model). The ViewModels still read real app state, so previews render the
 * empty/default states.
 */

@Preview(showBackground = true, backgroundColor = 0xFF000000, widthDp = 390, heightDp = 844)
@Composable
fun ChatPreview() {
    OllamaTheme {
        val app = rememberPreviewApp()
        ChatScreen(ChatViewModel(app), animateEffects = false)
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000, widthDp = 390, heightDp = 844)
@Composable
fun ModelsPreview() {
    OllamaTheme {
        val app = rememberPreviewApp()
        ModelsScreen(ModelsViewModel(app), animateEffects = false)
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000, widthDp = 390, heightDp = 844)
@Composable
fun RuntimePreview() {
    OllamaTheme {
        val app = rememberPreviewApp()
        RuntimeScreen(RuntimeViewModel(app), animateEffects = false)
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000, widthDp = 390, heightDp = 844)
@Composable
fun ServerPreview() {
    OllamaTheme {
        val app = rememberPreviewApp()
        ServerScreen(ServerViewModel(app), animateEffects = false)
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000, widthDp = 390, heightDp = 844)
@Composable
fun SettingsPreview() {
    OllamaTheme {
        val app = rememberPreviewApp()
        SettingsScreen(SettingsViewModel(app), animateEffects = false)
    }
}

@Composable
private fun rememberPreviewApp(): OllamaApp {
    // Previews don't have a real application instance; constructing plain
    // objects here would crash (uninitialized lateinit fields). Instead we
    // provide a light no-op instance via preview-only path.
    return androidx.compose.runtime.remember {
        object : OllamaApp() {
            override fun onCreate() {
                // no-op for previews
            }
        }
    }
}
