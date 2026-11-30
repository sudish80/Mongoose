package dev.ollamobile.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import dev.ollamobile.app.ui.AppShell
import dev.ollamobile.app.ui.theme.OllamaTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as OllamaApp
        setContent {
            OllamaTheme {
                AppShell(app)
            }
        }
    }
}
