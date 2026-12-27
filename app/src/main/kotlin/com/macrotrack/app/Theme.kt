package com.macrotrack.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val light = lightColorScheme(
    primary = Color(0xFF0E5A47), onPrimary = Color.White, primaryContainer = Color(0xFFCFE8DD), onPrimaryContainer = Color(0xFF07382C),
    secondary = Color(0xFF4B635A), secondaryContainer = Color(0xFFDCE9E2), onSecondaryContainer = Color(0xFF183229),
    background = Color(0xFFF7F9F7), onBackground = Color(0xFF17201C), surface = Color(0xFFF7F9F7), onSurface = Color(0xFF17201C),
    surfaceVariant = Color(0xFFE3EAE6), onSurfaceVariant = Color(0xFF48544E), outline = Color(0xFF76827C), outlineVariant = Color(0xFFCBD5CF),
    surfaceContainer = Color(0xFFEEF3F0), surfaceContainerLow = Color(0xFFFFFFFF), surfaceContainerHigh = Color(0xFFE8EEEA), surfaceContainerHighest = Color(0xFFE2E9E5),
    error = Color(0xFFB3261E),
)
private val dark = darkColorScheme(
    primary = Color(0xFF86D3B8), onPrimary = Color(0xFF00382A), primaryContainer = Color(0xFF14503F), onPrimaryContainer = Color(0xFFCFE8DD),
    secondary = Color(0xFFB3CCC1), secondaryContainer = Color(0xFF2C443B), onSecondaryContainer = Color(0xFFDCE9E2),
    background = Color(0xFF101613), onBackground = Color(0xFFE1E8E4), surface = Color(0xFF101613), onSurface = Color(0xFFE1E8E4),
    surfaceVariant = Color(0xFF2A332F), onSurfaceVariant = Color(0xFFB6C2BC), outline = Color(0xFF85918B), outlineVariant = Color(0xFF39433E),
    surfaceContainer = Color(0xFF19211D), surfaceContainerLow = Color(0xFF171E1B), surfaceContainerHigh = Color(0xFF232C28), surfaceContainerHighest = Color(0xFF2D3732),
)

/** One color per nutrient, used everywhere that nutrient appears. */
object NutrientColors {
    val carbs = Color(0xFFD9971A)
    val fat = Color(0xFFD9633B)
    val protein = Color(0xFF3D84B8)
}

@Composable
fun MacroTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) dark else light, content = content)
