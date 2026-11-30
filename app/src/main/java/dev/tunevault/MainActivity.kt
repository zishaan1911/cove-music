package dev.tunevault

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import dev.tunevault.data.Account
import kotlinx.coroutines.launch
import dev.tunevault.ui.AppRoot
import dev.tunevault.ui.TuneVaultTheme
import dev.tunevault.widget.FunWidgets

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Status/navigation bar icons follow the phone's light or dark mode, like the app does.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        // Demo mode (made-up songs, nothing saved) can only be switched on by a developer over USB:
        //   adb shell am start -n dev.tunevault/.MainActivity --ez tv_demo true
        if (intent?.getBooleanExtra("tv_demo", false) == true) {
            app.library.startDemo()
            app.player.startDemo(app.library.songs.value)
        } else if (savedInstanceState == null && app.settings.config.value.isConfigured && !app.library.demo) {
            // Pick up anything new in your library each time the app opens.
            app.library.refresh()
        }

        setContent {
            TuneVaultTheme {
                // Base layer: every screen (including first-run onboarding, which isn't inside the
                // main Scaffold) gets the dark background and light text colour by default.
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                    contentColor = MaterialTheme.colorScheme.onBackground,
                ) {
                    AppRoot()
                }
            }
        }
        FunWidgets.handle(this, intent) // opened from a widget: play its song or a surprise mix
        dev.tunevault.ui.Share.handle(this, intent) // opened from a shared song link
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        FunWidgets.handle(this, intent)
        dev.tunevault.ui.Share.handle(this, intent)
    }

    override fun onStart() {
        super.onStart()
        app.player.connect()
        // Signed in? Pick up likes and playlists changed on other devices.
        lifecycleScope.launch { Account.sync() }
    }

    override fun onStop() {
        // Music keeps playing in PlaybackService; only the UI's connection is released.
        app.player.disconnect()
        super.onStop()
    }
}
