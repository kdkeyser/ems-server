package io.konektis.ems.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import io.konektis.ems.data.model.DayItem
import io.konektis.ems.ui.components.PowerSign

// ---- Material's roles. All that the app uses are named, as the defaults are lilac. ----

val LightColors = lightColorScheme(
    primary = Color(0xFF0F5B46), onPrimary = Color.White,
    primaryContainer = Color(0xFFD6EBE2), onPrimaryContainer = Color(0xFF13221C),
    secondary = Color(0xFF4B5B54), onSecondary = Color.White,
    secondaryContainer = Color(0xFFD6EBE2), onSecondaryContainer = Color(0xFF13221C),
    background = Color(0xFFF3F6F4), onBackground = Color(0xFF13221C),
    surface = Color(0xFFF3F6F4), onSurface = Color(0xFF13221C),
    surfaceVariant = Color(0xFFE4E9E6), onSurfaceVariant = Color(0xFF4B5B54),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White, surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White, surfaceContainerHighest = Color.White,
    outline = Color(0xFF6E7D76), outlineVariant = Color(0xFFD9E1DD),
    error = Color(0xFFA32A1A), onError = Color.White,
)

val DarkColors = darkColorScheme(
    primary = Color(0xFF7FD6B4), onPrimary = Color(0xFF06281D),
    primaryContainer = Color(0xFF1D4537), onPrimaryContainer = Color(0xFFE9F1ED),
    secondary = Color(0xFFA9B8B1), onSecondary = Color(0xFF18211E),
    secondaryContainer = Color(0xFF1D4537), onSecondaryContainer = Color(0xFFE9F1ED),
    background = Color(0xFF0D1412), onBackground = Color(0xFFE9F1ED),
    surface = Color(0xFF0D1412), onSurface = Color(0xFFE9F1ED),
    surfaceVariant = Color(0xFF222B28), onSurfaceVariant = Color(0xFFA9B8B1),
    surfaceContainerLowest = Color(0xFF18211E), surfaceContainerLow = Color(0xFF18211E), surfaceContainer = Color(0xFF18211E),
    surfaceContainerHigh = Color(0xFF18211E), surfaceContainerHighest = Color(0xFF18211E),
    outline = Color(0xFF84948D), outlineVariant = Color(0xFF2C3834),
    error = Color(0xFFFFB4A6), onError = Color(0xFF3A0F08),
)

// ---- What Material has no role for ----

data class EmsColors(
    // What a device does with power: bring it or use it. Readable as text on each background below (contrast 4.5).
    val producing: Color, val consuming: Color,
    // One for each device, close to those of the web app's charts. For the chart of its day only.
    val solar: Color, val grid: Color, val battery: Color, val house: Color, val charger: Color, val heatPump: Color,
    /** Text that explains, next to text that tells. */
    val quiet: Color,
    // Behind the drawing: whether it is a good moment to start a machine. Text must stay readable on each (contrast 4.5).
    val excessBg: Color, val balancedBg: Color, val shortBg: Color,
) {
    fun of(sign: PowerSign): Color = when (sign) {
        PowerSign.PRODUCING -> producing
        PowerSign.CONSUMING -> consuming
        PowerSign.IDLE -> quiet
    }

    fun of(item: DayItem): Color = when (item) {
        DayItem.SOLAR -> solar
        DayItem.GRID -> grid
        DayItem.BATTERY -> battery
        DayItem.HOUSE -> house
        DayItem.CHARGER -> charger
        DayItem.HEAT_PUMP -> heatPump
    }
}

val LightEmsColors = EmsColors(
    producing = Color(0xFF166534), consuming = Color(0xFFB91C1C),
    solar = Color(0xFFE59A00), grid = Color(0xFF257DE0), battery = Color(0xFF00A684),
    house = Color(0xFF6A4CE2), charger = Color(0xFFD9559A), heatPump = Color(0xFFEC6A2C),
    quiet = Color(0xFF4B5B54),
    excessBg = Color(0xFFD9F1E1), balancedBg = Color(0xFFE4E9E6), shortBg = Color(0xFFFADFD8),
)

val DarkEmsColors = EmsColors(
    producing = Color(0xFF34D399), consuming = Color(0xFFFF8A80),
    solar = Color(0xFFF2B233), grid = Color(0xFF5AA5F5), battery = Color(0xFF2CCBA6),
    house = Color(0xFFA897F5), charger = Color(0xFFEE7FAC), heatPump = Color(0xFFF58A54),
    quiet = Color(0xFFA9B8B1),
    excessBg = Color(0xFF143A28), balancedBg = Color(0xFF222B28), shortBg = Color(0xFF43211B),
)

/** Provides the active EmsColors. Defaults to dark; EmsTheme overrides per system setting. */
val LocalEmsColors = staticCompositionLocalOf { DarkEmsColors }
