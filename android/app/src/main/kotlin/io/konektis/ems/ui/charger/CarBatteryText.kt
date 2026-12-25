package io.konektis.ems.ui.charger

import androidx.annotation.PluralsRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.konektis.ems.R
import io.konektis.ems.data.model.CarBattery
import kotlinx.coroutines.delay

enum class AgeUnit(@PluralsRes val text: Int) {
    MINUTES(R.plurals.age_minutes),
    HOURS(R.plurals.age_hours),
    DAYS(R.plurals.age_days),
}

data class CarBatteryAge(val count: Int, val unit: AgeUnit)

/** How old a level is, or null when it is current (under 5 minutes) or its time is unknown. */
fun carBatteryAge(updatedAt: Long?, now: Long): CarBatteryAge? {
    val minutes = (now - (updatedAt ?: return null)) / 60_000
    return when {
        minutes < 5 -> null
        minutes < 60 -> CarBatteryAge(minutes.toInt(), AgeUnit.MINUTES)
        minutes < 24 * 60 -> CarBatteryAge((minutes / 60).toInt(), AgeUnit.HOURS)
        else -> CarBatteryAge((minutes / (24 * 60)).toInt(), AgeUnit.DAYS)
    }
}

/** "Car battery: 64% (3 hours ago)"; the age keeps counting while the screen is open. */
@Composable
fun carBatteryText(battery: CarBattery): String {
    val age by produceState(carBatteryAge(battery.updatedAt, System.currentTimeMillis()), battery) {
        while (true) {
            value = carBatteryAge(battery.updatedAt, System.currentTimeMillis())
            delay(30_000)
        }
    }
    return age?.let { stringResource(R.string.charger_car_soc_age, battery.soc, pluralStringResource(it.unit.text, it.count, it.count)) }
        ?: stringResource(R.string.charger_car_soc, battery.soc)
}
