package io.konektis.ems.ui.history

import io.konektis.ems.data.model.DayPower

/** The step with the most power above zero, or below it. Null when there was none. */
fun DayPower.highest(below: Boolean = false): Int? {
    val watts = watts.map { w -> (w ?: 0).let { if (below) -it else it } }
    return watts.indices.maxByOrNull { watts[it] }?.takeIf { watts[it] > 0 }
}

/** The step with the least power, of those with a reading. */
fun DayPower.lowest(): Int? = watts.indices.filter { watts[it] != null }.minByOrNull { watts[it]!! }

/** The first and last step with power. */
fun DayPower.active(): IntRange? {
    val first = watts.indexOfFirst { (it ?: 0) > 0 }
    return if (first < 0) null else first..watts.indexOfLast { (it ?: 0) > 0 }
}

/** How long there was power, in minutes. */
fun DayPower.activeMinutes(): Int = watts.count { (it ?: 0) > 0 } * stepSeconds / 60
