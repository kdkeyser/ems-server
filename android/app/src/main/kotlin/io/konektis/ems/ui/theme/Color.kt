package io.konektis.ems.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// ---- Material 3 base schemes: green as accent, everything not listed (backgrounds, cards, bars) is Material's default ----

val LightColors = lightColorScheme(
    primary            = Color(0xFF1E6C45),
    onPrimary          = Color(0xFFFFFFFF),
    primaryContainer   = Color(0xFFA6F2C2),
    onPrimaryContainer = Color(0xFF00210F),
    secondary          = Color(0xFF4E6355),
    onSecondary        = Color(0xFFFFFFFF),
    error              = Color(0xFFBA1A1A),
    onError            = Color(0xFFFFFFFF),
)

val DarkColors = darkColorScheme(
    primary            = Color(0xFF8AD6A7),
    onPrimary          = Color(0xFF00391E),
    primaryContainer   = Color(0xFF02522F),
    onPrimaryContainer = Color(0xFFA6F2C2),
    secondary          = Color(0xFFB4CCBB),
    onSecondary        = Color(0xFF203528),
    error              = Color(0xFFFFB4AB),
    onError            = Color(0xFF690005),
)

// ---- Semantic energy palette (not expressible as M3 roles) ----

data class EmsColors(
    val production: Color,    // green: producing / favorable
    val consumption: Color,   // red: consuming / unfavorable
    val idle: Color,          // neutral grey
    val online: Color,        // status dot when online
    val tileBg: Color,        // default icon-tile background
    val houseTileBg: Color,   // house anchor tile background
    val onTile: Color,        // default icon color on a tile
    // Behind the drawing. Production, consumption and idle must stay readable on each (contrast 4.5).
    val excessBg: Color,      // solar power to spare
    val balancedBg: Color,    // about as much solar power as use
    val shortBg: Color,       // more use than solar power
)

val LightEmsColors = EmsColors(
    production  = Color(0xFF166534),
    consumption = Color(0xFFB91C1C),
    idle        = Color(0xFF5B6472),
    online      = Color(0xFF15803D),
    tileBg      = Color(0xFFE6EFE7),
    houseTileBg = Color(0xFFD6E6F5),
    onTile      = Color(0xFF374151),
    excessBg    = Color(0xFFCDF3D8),
    balancedBg  = Color(0xFFE6E5E9),
    shortBg     = Color(0xFFFBD9D7),
)

val DarkEmsColors = EmsColors(
    production  = Color(0xFF34D399),
    consumption = Color(0xFFF87171),
    idle        = Color(0xFF94A3B3),
    online      = Color(0xFF4ADE80),
    tileBg      = Color(0xFF1A2230),
    houseTileBg = Color(0xFF173049),
    onTile      = Color(0xFFCBD5E1),
    excessBg    = Color(0xFF113A22),
    balancedBg  = Color(0xFF2B2A2E),
    shortBg     = Color(0xFF451B1D),
)

/** Provides the active EmsColors. Defaults to dark; EmsTheme overrides per system setting. */
val LocalEmsColors = staticCompositionLocalOf { DarkEmsColors }
