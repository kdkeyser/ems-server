package io.konektis.ems.ui

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Where a day starts and ends, wherever the phone is: the server counts in days at home. */
val HOME_ZONE: ZoneId = ZoneId.of("Europe/Brussels")

/** The parts of a date or time named in [skeleton], in the order and the words of the phone's language. */
@Composable
fun homeTimeFormat(skeleton: String): DateTimeFormatter {
    val locale = LocalConfiguration.current.locales[0]
    return DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale).withZone(HOME_ZONE)
}

/** The same for a pattern that looks alike in every language, such as the name of a day. */
@Composable
fun homeDateFormat(pattern: String): DateTimeFormatter = DateTimeFormatter.ofPattern(pattern, LocalConfiguration.current.locales[0])
