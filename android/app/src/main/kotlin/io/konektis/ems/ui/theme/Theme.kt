package io.konektis.ems.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider

@Composable
fun EmsTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColors else LightColors
    val emsColors = if (darkTheme) DarkEmsColors else LightEmsColors
    CompositionLocalProvider(LocalEmsColors provides emsColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = EmsTypography,
            shapes = EmsShapes,
            content = content
        )
    }
}
