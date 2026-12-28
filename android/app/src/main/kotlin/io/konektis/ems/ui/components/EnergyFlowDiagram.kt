package io.konektis.ems.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.konektis.ems.R
import io.konektis.ems.data.model.DayItem
import io.konektis.ems.data.model.DeviceCategory
import io.konektis.ems.data.model.DeviceHealth
import io.konektis.ems.data.model.StatusState
import io.konektis.ems.ui.theme.LocalEmsColors
import io.konektis.ems.ui.theme.powerColor
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

// Tile centers: x from the left-most (0) to the right-most place (1), and y as a height from the top. Solar is above the house, what it feeds is
// below, and grid - house - battery share the row in between.
private const val MIDDLE = 0.50f
private const val LEFT = 0f
private const val RIGHT = 1f
private const val CHARGER_X = 0.2f
private const val HEAT_PUMP_X = 0.8f
private val SOLAR_Y = 38.dp
private val ROW_Y = 194.dp
private val BELOW_Y = 344.dp
private val HEIGHT = 412.dp

// Rounded tile holds icon + name. House is a touch larger.
private val NODE = DpSize(86.dp, 74.dp)
private val HOUSE = DpSize(96.dp, 82.dp)
private val VALUE_BLOCK = 22.dp   // power value text below the tile
private val LABEL_GAP = 4.dp      // tile bottom → power value
private val EDGE_GAP = 5.dp       // gap between an arrow end and a tile
/** Larger text wouldn't fit the tiles. The same numbers are on the Devices tab, in any size. */
private const val LARGEST_FONT_SCALE = 1.3f

/** One box of the drawing: all devices of a [category] together. */
private class Node(
    val category: DeviceCategory, val item: DayItem, val icon: ImageVector, val caption: String,
    val watts: Int?, val positiveIsConsumption: Boolean, val x: Float, val y: Dp,
)

/**
 * Where power comes from and goes to right now, with one box for each kind of device the house has. The
 * house's own number is everything it uses, charger and heat pump included. A tap on a box, the house too, calls [onOpen].
 */
@Composable
fun EnergyFlowDiagram(state: StatusState, onOpen: (DayItem) -> Unit, modifier: Modifier = Modifier) {
    val ems = LocalEmsColors.current
    val nodes = listOf(
        Node(DeviceCategory.SOLAR, DayItem.SOLAR, EmsIcons.Solar, stringResource(R.string.flow_solar),
            state.totalSolarW, positiveIsConsumption = false, MIDDLE, SOLAR_Y),
        Node(DeviceCategory.GRID, DayItem.GRID, EmsIcons.Grid,
            stringResource(if ((state.gridW ?: 0) < 0) R.string.flow_grid_export else R.string.flow_grid_import),
            state.gridW, positiveIsConsumption = true, LEFT, ROW_Y),
        Node(DeviceCategory.BATTERY, DayItem.BATTERY, EmsIcons.Battery,
            state.batteryCharge?.let { stringResource(R.string.flow_battery_soc, it) } ?: stringResource(R.string.flow_battery),
            state.batteryW, positiveIsConsumption = true, RIGHT, ROW_Y),
        Node(DeviceCategory.CHARGER, DayItem.CHARGER, EmsIcons.Charger, stringResource(R.string.flow_charger),
            state.chargerW, positiveIsConsumption = true, CHARGER_X, BELOW_Y),
        Node(DeviceCategory.HEAT_PUMP, DayItem.HEAT_PUMP, EmsIcons.HeatPump, stringResource(R.string.flow_heatpump),
            state.heatpumpW, positiveIsConsumption = true, HEAT_PUMP_X, BELOW_Y),
    ).filter { node -> state.devices.any { it.category == node.category } }
    val colors = nodes.associateWith { powerColor(powerSign(it.watts, it.positiveIsConsumption)) }

    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(LARGEST_FONT_SCALE))) {
        BoxWithConstraints(modifier.widthIn(max = 480.dp).fillMaxWidth().height(HEIGHT)) {
            val width = maxWidth
            fun centerX(x: Float): Dp = NODE.width / 2 + (width - NODE.width) * x

            Canvas(Modifier.matchParentSize()) {
                val house = Offset(centerX(MIDDLE).toPx(), ROW_Y.toPx())
                for (node in nodes) {
                    val at = Offset(centerX(node.x).toPx(), node.y.toPx())
                    // Numbers are below their tiles: solar's is on the way to the house, and the house's on the way down.
                    val number = (VALUE_BLOCK + LABEL_GAP).toPx()
                    val belowSolar = if (node.y < ROW_Y) number else 0f
                    val houseSize = HOUSE.toSize().let { if (node.y > ROW_Y) it.copy(height = it.height + 2 * number) else it }
                    drawFlow(
                        house, at, flowFromHouse(node.category, node.watts), colors.getValue(node),
                        fromRadius = edgeDistance(house, at, houseSize) + EDGE_GAP.toPx(),
                        toRadius = edgeDistance(at, house, NODE.toSize()) + belowSolar + EDGE_GAP.toPx(),
                    )
                }
            }

            NodeTile(EmsIcons.House, stringResource(R.string.flow_home), HOUSE, ems.houseTileBg, centerX(MIDDLE), ROW_Y, onClick = { onOpen(DayItem.HOUSE) })
            ValueLabel(formatWatts(houseLoadW(state)), ems.onTile, centerX(MIDDLE), ROW_Y, HOUSE)

            for (node in nodes) {
                val x = centerX(node.x)
                val devices = state.devices.filter { it.category == node.category }
                val offline = devices.filter { it.health is DeviceHealth.Offline }
                NodeTile(node.icon, node.caption, NODE, MaterialTheme.colorScheme.surface, x, node.y, onClick = { onOpen(node.item) })
                if (offline.size == devices.size) {
                    ValueLabel(stringResource(R.string.status_offline), ems.consumption, x, node.y, NODE)
                } else {
                    ValueLabel(formatWatts(node.watts), colors.getValue(node), x, node.y, NODE)
                    // Only inverters come in numbers, and there is room next to theirs.
                    if (offline.isNotEmpty()) Text(
                        stringResource(R.string.flow_offline, offline.joinToString { it.name }),
                        color = ems.consumption, fontSize = 12.sp, lineHeight = 14.sp, maxLines = 4, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .offset(x = x + NODE.width / 2 + EDGE_GAP, y = node.y - NODE.height / 2)
                            .width(width - x - NODE.width / 2 - EDGE_GAP),
                    )
                }
            }
        }
    }
}

/** From the center of a tile at [from] to its edge, in the direction of [to]. */
private fun edgeDistance(from: Offset, to: Offset, tile: Size): Float {
    val dx = abs(to.x - from.x)
    val dy = abs(to.y - from.y)
    val length = hypot(dx, dy)
    return minOf(if (dx == 0f) Float.MAX_VALUE else tile.width / 2 * length / dx, if (dy == 0f) Float.MAX_VALUE else tile.height / 2 * length / dy)
}

@Composable
private fun NodeTile(
    icon: ImageVector, caption: String, tile: DpSize, color: Color, x: Dp, y: Dp, onClick: () -> Unit,
) {
    val ems = LocalEmsColors.current
    val place = Modifier.offset(x = x - tile.width / 2, y = y - tile.height / 2).size(tile)
    val shape = RoundedCornerShape(18.dp)
    Surface(onClick, place, shape = shape, color = color) {
        Column(
            modifier = Modifier.padding(horizontal = 2.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(icon, contentDescription = null, tint = ems.onTile, modifier = Modifier.size(28.dp))
            Text(
                caption,
                color = ems.idle,
                fontSize = 10.sp,
                lineHeight = 12.sp,
                letterSpacing = 0.sp,
                maxLines = 2,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 4.dp).fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ValueLabel(value: String, valueColor: Color, x: Dp, y: Dp, tile: DpSize) {
    Text(
        value,
        color = valueColor,
        fontSize = 14.sp,
        fontWeight = FontWeight.Bold,
        lineHeight = 16.sp,
        maxLines = 1,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .offset(x = x - 60.dp, y = y + tile.height / 2 + LABEL_GAP)
            .width(120.dp),
    )
}

/** Draws one thin, solid arrow connecting two tile centers, inset to each end, filled tip. */
private fun DrawScope.drawFlow(
    from: Offset,
    to: Offset,
    dir: FlowDirection,
    color: Color,
    fromRadius: Float,
    toRadius: Float,
) {
    if (dir == FlowDirection.NONE) return
    // On a narrow phone, the tiles leave no room for one; the color of the number tells the direction too.
    if ((to - from).getDistance() - fromRadius - toRadius < 12.dp.toPx()) return
    val angle = atan2(to.y - from.y, to.x - from.x)
    val a = Offset(from.x + cos(angle) * fromRadius, from.y + sin(angle) * fromRadius)
    val b = Offset(to.x - cos(angle) * toRadius, to.y - sin(angle) * toRadius)
    val start = if (dir == FlowDirection.FORWARD) a else b
    val end = if (dir == FlowDirection.FORWARD) b else a
    val stroke = 2.dp.toPx()
    val headLen = 11.dp.toPx()
    val headHalfWidth = 6.dp.toPx()
    val headAngle = atan2(end.y - start.y, end.x - start.x)
    val shaftEnd = Offset(end.x - cos(headAngle) * headLen, end.y - sin(headAngle) * headLen)
    drawLine(color, start, shaftEnd, stroke, cap = StrokeCap.Round)

    val perpX = -sin(headAngle)
    val perpY = cos(headAngle)
    val baseLeft = Offset(shaftEnd.x + perpX * headHalfWidth, shaftEnd.y + perpY * headHalfWidth)
    val baseRight = Offset(shaftEnd.x - perpX * headHalfWidth, shaftEnd.y - perpY * headHalfWidth)
    val head = Path().apply {
        moveTo(end.x, end.y)
        lineTo(baseLeft.x, baseLeft.y)
        lineTo(baseRight.x, baseRight.y)
        close()
    }
    drawPath(head, color)
}
