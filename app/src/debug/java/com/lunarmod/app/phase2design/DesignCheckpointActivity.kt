package com.lunarmod.app.phase2design

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent

class DesignCheckpointActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val initialScreen = intent.getStringExtra(EXTRA_SCREEN)
        setContent {
            Phase2DesignTheme {
                DesignCheckpointApp(initialScreen = initialScreen)
            }
        }
    }

    companion object {
        const val EXTRA_SCREEN = "screen"
    }
}
