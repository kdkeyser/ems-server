package io.konektis.ems.ui.devices

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.konektis.ems.R
import io.konektis.ems.data.model.DeviceCategory
import io.konektis.ems.data.model.GridPeak
import io.konektis.ems.data.model.StatusState
import io.konektis.ems.ui.components.DeviceCard
import io.konektis.ems.ui.components.WaitingForData
import io.konektis.ems.ui.components.formatWatts
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Every device on its own. [modeCard] is on top, for those who can change the mode. */
@Composable
fun DevicesScreen(state: StatusState?, modeCard: (@Composable () -> Unit)?, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        modeCard?.invoke()
        val devices = state?.devices.orEmpty()
        if (devices.isEmpty()) WaitingForData() else devices.forEach { DeviceCard(it, note = if (it.category == DeviceCategory.GRID) monthPeak(state?.peak) else null) }
    }
}

@Composable
private fun monthPeak(peak: GridPeak?): String? {
    if (peak == null) return null
    val power = formatWatts(peak.monthW)
    return peak.monthAt?.let { stringResource(R.string.peak_month_at, power, dayAndTime(it)) } ?: stringResource(R.string.peak_month, power)
}

/** "8 December at 20:15" by the clock at home, in the way of the phone's language. */
@Composable
private fun dayAndTime(at: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    val pattern = DateFormat.getBestDateTimePattern(locale, "dMMMMHHmm")
    return DateTimeFormatter.ofPattern(pattern, locale).format(Instant.ofEpochMilli(at).atZone(ZoneId.of("Europe/Brussels")))
}
