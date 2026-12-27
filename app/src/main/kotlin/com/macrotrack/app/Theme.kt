package com.macrotrack.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Colors to pick from under Goals: a strong and a pale shade for light screens, then the same for dark ones. */
enum class Accent(val label: String, val strong: Color, val pale: Color, val deep: Color, val darkStrong: Color, val darkPale: Color, val darkDeep: Color) {
    BLUE("Blue", Color(0xFF1D5BD6), Color(0xFFDCE7FF), Color(0xFF0B2A6B), Color(0xFF8AB4FF), Color(0xFF1E3A70), Color(0xFF08214F)),
    PURPLE("Purple", Color(0xFF6D3FD1), Color(0xFFEAE1FF), Color(0xFF321272), Color(0xFFC0A6FF), Color(0xFF44307A), Color(0xFF2A1160)),
    PINK("Pink", Color(0xFFC2247A), Color(0xFFFFDDEC), Color(0xFF5E0A37), Color(0xFFFF9CC8), Color(0xFF6B2347), Color(0xFF4A0A2B)),
    ORANGE("Orange", Color(0xFFB84A00), Color(0xFFFFE3D1), Color(0xFF552100), Color(0xFFFFB07A), Color(0xFF6A3412), Color(0xFF451B00)),
    GREEN("Green", Color(0xFF117637), Color(0xFFD6F5DF), Color(0xFF073D1B), Color(0xFF7ADB98), Color(0xFF1B5230), Color(0xFF03300F)),
}

enum class Brightness(val label: String) { PHONE("Same as phone"), LIGHT("Light"), DARK("Dark") }

private fun light(a: Accent) = lightColorScheme(
    primary = a.strong, onPrimary = Color.White, primaryContainer = a.pale, onPrimaryContainer = a.deep, inversePrimary = a.darkStrong,
    secondary = a.strong, onSecondary = Color.White, secondaryContainer = a.pale, onSecondaryContainer = a.deep,
    tertiary = a.strong, onTertiary = Color.White, tertiaryContainer = a.pale, onTertiaryContainer = a.deep,
    background = Color.White, onBackground = Color(0xFF16181D), surface = Color.White, onSurface = Color(0xFF16181D),
    surfaceVariant = Color(0xFFE6E8EC), onSurfaceVariant = Color(0xFF555A64), outline = Color(0xFF7D828D), outlineVariant = Color(0xFFD9DCE1),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF6F7F9), surfaceContainer = Color(0xFFF6F7F9), surfaceContainerHigh = Color(0xFFF0F1F4), surfaceContainerHighest = Color(0xFFE9EBEF),
    inverseSurface = Color(0xFF2B2E35), inverseOnSurface = Color(0xFFF3F4F6), surfaceTint = a.strong, error = Color(0xFFC62020),
)

private fun dark(a: Accent) = darkColorScheme(
    primary = a.darkStrong, onPrimary = a.darkDeep, primaryContainer = a.darkPale, onPrimaryContainer = a.pale, inversePrimary = a.strong,
    secondary = a.darkStrong, onSecondary = a.darkDeep, secondaryContainer = a.darkPale, onSecondaryContainer = a.pale,
    tertiary = a.darkStrong, onTertiary = a.darkDeep, tertiaryContainer = a.darkPale, onTertiaryContainer = a.pale,
    background = Color(0xFF111318), onBackground = Color(0xFFEDEEF1), surface = Color(0xFF111318), onSurface = Color(0xFFEDEEF1),
    surfaceVariant = Color(0xFF2E323A), onSurfaceVariant = Color(0xFFB4B9C3), outline = Color(0xFF8A909B), outlineVariant = Color(0xFF373C45),
    surfaceContainerLowest = Color(0xFF0C0E12), surfaceContainerLow = Color(0xFF1A1D23), surfaceContainer = Color(0xFF1A1D23), surfaceContainerHigh = Color(0xFF24282F), surfaceContainerHighest = Color(0xFF2E323A),
    inverseSurface = Color(0xFFF3F4F6), inverseOnSurface = Color(0xFF24272D), surfaceTint = a.darkStrong, error = Color(0xFFFF9D94), onError = Color(0xFF5C0B06),
)

fun scheme(accent: Accent, dark: Boolean): ColorScheme = if (dark) dark(accent) else light(accent)

/** One color per nutrient, used everywhere that nutrient appears. */
object NutrientColors {
    val carbs = Color(0xFFE59A0C)
    val fat = Color(0xFFE5484D)
    val protein = Color(0xFF12A594)
}

@Composable
fun isDark(b: Brightness) = when (b) { Brightness.PHONE -> isSystemInDarkTheme(); Brightness.LIGHT -> false; Brightness.DARK -> true }

@Composable
fun MacroTheme(accent: Accent, brightness: Brightness, content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = scheme(accent, isDark(brightness)), content = content)
