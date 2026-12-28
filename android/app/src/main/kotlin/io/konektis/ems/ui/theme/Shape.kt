package io.konektis.ems.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

val EmsShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp), // cards
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp), // the drawing, dialogs
)
