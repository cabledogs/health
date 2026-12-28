package com.macrotrack.app

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect

class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = isDark(model.brightness)
            // Keeps the clock and battery icons readable when the app is lighter or darker than the phone.
            LaunchedEffect(dark) {
                val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(bars, bars)
            }
            MacroTheme(model.accent, model.brightness) { App(model) }
        }
        // Turning the phone recreates the screen with the same intent, which shouldn't load the recipe again.
        if (savedInstanceState == null) shared(intent)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); shared(intent) }

    private fun shared(intent: Intent) {
        val reopened = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (intent.action == "androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE" || intent.action == Intent.ACTION_VIEW_PERMISSION_USAGE) model.showHealthUse = true
        if (intent.action == Intent.ACTION_SEND && !reopened) intent.getStringExtra(Intent.EXTRA_TEXT)?.let { model.onShared(it) }
    }

    override fun onResume() { super.onResume(); model.onResume() }
}
