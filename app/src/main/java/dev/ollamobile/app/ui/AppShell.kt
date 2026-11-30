package dev.ollamobile.app

import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dev.ollamobile.app.ui.components.OrbBackground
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
import dev.ollamobile.app.ui.theme.Black
import dev.ollamobile.app.ui.theme.BlueDeep
import dev.ollamobile.app.ui.theme.BlueLight
import dev.ollamobile.app.ui.theme.Border
import dev.ollamobile.app.ui.theme.Muted
import dev.ollamobile.core.runtime.SettingsStore
import kotlinx.coroutines.delay

private val tabs = listOf("Chat" to "chat", "Models" to "models", "Runtime" to "runtime", "Server" to "server", "Settings" to "settings")

@Composable
fun AppShell(app: OllamaApp) {
    val navController = rememberNavController()
    val context = LocalContext.current
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route ?: "chat"

    var effectsEnabled by remember { mutableStateOf(true) }
    var reduceEffects by remember { mutableStateOf(false) }
    var lanOn by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        app.database.settingsDao().observeAll().collect { rows ->
            reduceEffects = rows.firstOrNull { it.key == SettingsStore.KEY_REDUCE_EFFECTS }
                ?.value?.toBooleanStrictOrNull() ?: false
            lanOn = rows.firstOrNull { it.key == SettingsStore.KEY_LAN_ENABLED }
                ?.value?.toBooleanStrictOrNull() ?: false
        }
    }

    LaunchedEffect(reduceEffects) {
        while (true) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            val powerSave = pm.isPowerSaveMode
            val animScale = runCatching {
                Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            }.getOrDefault(1f)
            effectsEnabled = !reduceEffects && !powerSave && animScale > 0f
            delay(2000)
        }
    }

    OrbBackground(animate = effectsEnabled) {
        Box(Modifier.fillMaxSize()) {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = Black,
                bottomBar = {
                    BottomBar(currentRoute = currentRoute, onSelect = { route ->
                        navController.navigate(route) {
                            popUpTo(navController.graph.startDestinationId) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    })
                },
            ) { padding ->
                Box(Modifier.padding(padding).fillMaxSize()) {
                    NavHost(navController = navController, startDestination = "chat") {
                        composable("chat") {
                            val vm = remember(app) { ChatViewModel(app) }
                            ChatScreen(vm, effectsEnabled)
                        }
                        composable("models") {
                            val vm = remember(app) { ModelsViewModel(app) }
                            ModelsScreen(vm, effectsEnabled)
                        }
                        composable("runtime") {
                            val vm = remember(app) { RuntimeViewModel(app) }
                            RuntimeScreen(vm, effectsEnabled)
                        }
                        composable("server") {
                            val vm = remember(app) { ServerViewModel(app) }
                            ServerScreen(vm, effectsEnabled)
                        }
                        composable("settings") {
                            val vm = remember(app) { SettingsViewModel(app) }
                            SettingsScreen(vm, effectsEnabled)
                        }
                    }
                }
            }

            // Persistent LAN banner while LAN access is enabled and the server runs.
            if (lanOn && app.apiServer.isRunning) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(BlueDeep)
                        .border(1.dp, BlueLight, RoundedCornerShape(10.dp))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text("LAN access on — API exposed on your network", style = dev.ollamobile.app.ui.theme.AppType.caption.copy(color = BlueLight))
                }
            }
        }
    }
}

@Composable
private fun BottomBar(currentRoute: String, onSelect: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Black)
            .border(1.dp, Border)
            .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEach { (label, route) ->
            val selected = route == currentRoute
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) BlueDeep else Black)
                    .clickable { onSelect(route) }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = if (selected) {
                        dev.ollamobile.app.ui.theme.AppType.button.copy(color = BlueLight)
                    } else {
                        dev.ollamobile.app.ui.theme.AppType.button.copy(color = Muted)
                    },
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
