package dev.ysntrkc.focusflow.android

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import dev.ysntrkc.focusflow.ui.FocusFlowApp
import dev.ysntrkc.focusflow.ui.theme.isDark

class MainActivity : ComponentActivity() {
    private val app get() = application as FocusFlowApplication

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
            FocusFlowApp(app.graph, app.preferences, BuildConfig.VERSION_NAME)
        }
    }

    override fun onStart() {
        super.onStart()
        app.graph.setForeground(true)
    }

    override fun onStop() {
        app.graph.setForeground(false)
        super.onStop()
    }
}
