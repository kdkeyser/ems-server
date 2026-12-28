package io.konektis.ems.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.konektis.ems.data.model.DayItem
import io.konektis.ems.ui.theme.LocalEmsColors

/** An icon in a ring that tells whether it uses power or brings it. The name is always next to it. */
@Composable
fun ItemIcon(item: DayItem?, size: Dp, sign: PowerSign) = Ring(size, sign, width = 2.dp) {
    Icon(item?.let(::iconOf) ?: EmsIcons.UnknownDevice, contentDescription = null, modifier = Modifier.size(size * 0.45f))
}

@Composable
fun Ring(size: Dp, sign: PowerSign, width: Dp, content: @Composable () -> Unit) = Surface(
    modifier = Modifier.size(size),
    shape = CircleShape,
    color = MaterialTheme.colorScheme.surfaceContainer,
    contentColor = MaterialTheme.colorScheme.onSurface,
    border = BorderStroke(width, if (sign == PowerSign.IDLE) MaterialTheme.colorScheme.outlineVariant else LocalEmsColors.current.of(sign)),
) {
    Box(contentAlignment = Alignment.Center) { content() }
}
