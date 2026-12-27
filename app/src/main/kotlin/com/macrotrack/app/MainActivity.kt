package com.macrotrack.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels

class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { MacroTheme { App(model) } }
        // Turning the phone recreates the screen with the same intent, which shouldn't load the recipe again.
        if (savedInstanceState == null) shared(intent)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); shared(intent) }

    private fun shared(intent: Intent) {
        val reopened = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (intent.action == Intent.ACTION_SEND && !reopened) intent.getStringExtra(Intent.EXTRA_TEXT)?.let { model.onShared(it) }
    }

    override fun onResume() { super.onResume(); model.onResume() }
}
