package dev.ysntrkc.focusflow.android

import android.Manifest
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.ysntrkc.focusflow.timer.isActive
import dev.ysntrkc.focusflow.ui.FocusFlowApp
import dev.ysntrkc.focusflow.ui.theme.isDark
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val app get() = application as FocusFlowApplication

    private val askForNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { app.phone.refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            // The bar icons follow the theme chosen in the app, which can differ from the system's.
            val theme by app.preferences.theme.collectAsState()
            val dark = theme.isDark()
            LaunchedEffect(dark) {
                val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(style, style)
            }
            FocusFlowApp(app.graph, app.preferences, BuildConfig.VERSION_NAME, app.phone)
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                // At the first focus, when it is clear what the notification is for.
                app.timer.view.first { it.timer?.isActive == true }
                if (app.phone.shouldAskForNotifications()) askForNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        app.setVisible(true)
    }

    override fun onStop() {
        app.setVisible(false)
        super.onStop()
    }
}
