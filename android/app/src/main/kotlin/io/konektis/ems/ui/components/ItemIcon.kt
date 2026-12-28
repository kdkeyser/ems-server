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

/** An icon in a ring of the item's own color, or a grey ring when nothing happens there. The name is always next to it. */
@Composable
fun ItemIcon(item: DayItem?, size: Dp, modifier: Modifier = Modifier, active: Boolean = true, ring: Dp = 2.dp) = Surface(
    modifier = modifier.size(size),
    shape = CircleShape,
    color = MaterialTheme.colorScheme.surfaceContainer,
    border = BorderStroke(ring, if (item != null && active) LocalEmsColors.current.of(item) else MaterialTheme.colorScheme.outlineVariant),
) {
    Box(contentAlignment = Alignment.Center) {
        Icon(item?.let(::iconOf) ?: EmsIcons.UnknownDevice, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(size * 0.45f))
    }
}
