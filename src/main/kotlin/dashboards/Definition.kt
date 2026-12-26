package io.konektis.dashboards

import io.ktor.http.HttpStatusCode
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.time.DateTimeException
import java.time.LocalDate

/*
 * What a dashboard is. The names are stored in the database and known to the web app
 * (web/src/dashboards/types.ts; DefinitionTest compares the two): add to them, don't rename.
 */

/** Every refusal of this feature, kept out of the shared ApiError so that the feature can be removed. */
@Suppress("EnumEntryName")
enum class DashboardError(val status: HttpStatusCode) {
    invalid_input(HttpStatusCode.UnprocessableEntity),
    name_required(HttpStatusCode.UnprocessableEntity),
    text_too_long(HttpStatusCode.UnprocessableEntity),
    no_measurements(HttpStatusCode.UnprocessableEntity),
    too_many_measurements(HttpStatusCode.UnprocessableEntity),
    duplicate_measurement(HttpStatusCode.UnprocessableEntity),
    mixed_units(HttpStatusCode.UnprocessableEntity),
    level_has_no_energy(HttpStatusCode.UnprocessableEntity),
    cannot_stack(HttpStatusCode.UnprocessableEntity),
    bad_period(HttpStatusCode.UnprocessableEntity),
    too_many_steps(HttpStatusCode.UnprocessableEntity),
    too_many_charts(HttpStatusCode.UnprocessableEntity),
    too_many_dashboards(HttpStatusCode.Conflict),
    dashboard_not_found(HttpStatusCode.NotFound),
    not_yours(HttpStatusCode.Forbidden),
    dashboard_changed(HttpStatusCode.Conflict),
    unreadable(HttpStatusCode.InternalServerError),
    history_off(HttpStatusCode.ServiceUnavailable),
    history_unavailable(HttpStatusCode.BadGateway),
}

class DashboardException(val error: DashboardError) : Exception(error.name)

private fun refuseIf(wrong: Boolean, error: DashboardError) { if (wrong) throw DashboardException(error) }

/** [net] ones are negative in one direction, so a stack of them says nothing. */
@Serializable
enum class Measurement(val net: Boolean = false) {
    @SerialName("solar") SOLAR,
    /** Everything the house used, charger and heat pump included. */
    @SerialName("house") HOUSE,
    @SerialName("charger") CHARGER,
    @SerialName("heatpump") HEATPUMP,
    @SerialName("grid") GRID(net = true),
    @SerialName("grid_import") GRID_IMPORT,
    @SerialName("grid_export") GRID_EXPORT,
    @SerialName("battery") BATTERY(net = true),
    @SerialName("battery_charged") BATTERY_CHARGED,
    @SerialName("battery_discharged") BATTERY_DISCHARGED,
    /** In %, all others in watts. */
    @SerialName("battery_level") BATTERY_LEVEL,
}

/** Over the averages per minute. */
@Serializable
enum class Calculation {
    @SerialName("average") AVERAGE, @SerialName("lowest") LOWEST, @SerialName("highest") HIGHEST, @SerialName("energy") ENERGY,
}

@Serializable
enum class Style { @SerialName("lines") LINES, @SerialName("area") AREA, @SerialName("bars") BARS }

@Serializable
sealed interface ChartContent {
    @Serializable @SerialName("over_time")
    data class OverTime(
        val measurements: List<Measurement>, val calculation: Calculation, val step: Step, val style: Style, val stacked: Boolean,
    ) : ChartContent

    /** Hour of the day by day of the week. */
    @Serializable @SerialName("heatmap")
    data class Heatmap(val measurement: Measurement, val calculation: Calculation) : ChartContent
}

fun ChartContent.check() {
    val measurements = when (this) {
        is ChartContent.OverTime -> measurements
        is ChartContent.Heatmap -> listOf(measurement)
    }
    val calculation = when (this) {
        is ChartContent.OverTime -> calculation
        is ChartContent.Heatmap -> calculation
    }
    val hasLevel = Measurement.BATTERY_LEVEL in measurements
    refuseIf(measurements.isEmpty(), DashboardError.no_measurements)
    refuseIf(measurements.size > MAX_MEASUREMENTS, DashboardError.too_many_measurements)
    refuseIf(measurements.distinct().size != measurements.size, DashboardError.duplicate_measurement)
    refuseIf(hasLevel && measurements.size > 1, DashboardError.mixed_units)
    refuseIf(hasLevel && calculation == Calculation.ENERGY, DashboardError.level_has_no_energy)
    when (this) {
        is ChartContent.Heatmap -> Unit
        // Only amounts that add up to something: not highest values, percentages or what can be negative.
        is ChartContent.OverTime -> refuseIf(
            stacked && (style == Style.LINES || hasLevel || measurements.any { it.net } ||
                calculation == Calculation.LOWEST || calculation == Calculation.HIGHEST),
            DashboardError.cannot_stack,
        )
    }
}

@Serializable
sealed interface Period {
    @Serializable @SerialName("relative")
    data class Relative(val range: Range) : Period

    /** Whole days, [to] included. */
    @Serializable @SerialName("fixed")
    data class Fixed(
        @Serializable(with = DateSerializer::class) val from: LocalDate,
        @Serializable(with = DateSerializer::class) val to: LocalDate,
    ) : Period

    /** From one moment to another, in seconds since 1970, [to] not included. For zooming in; never saved. */
    @Serializable @SerialName("exact")
    data class Exact(val from: Long, val to: Long) : Period
}

fun Period.check() = when (this) {
    is Period.Relative -> Unit
    is Period.Fixed -> refuseIf(from > to || from < FIRST_DAY || to > LAST_DAY, DashboardError.bad_period)
    is Period.Exact -> refuseIf(from >= to || from < FIRST_DAY.toEpochDay() * 86_400 || to > LAST_DAY.toEpochDay() * 86_400, DashboardError.bad_period)
}

/** [id] only tells the charts of one dashboard apart. Without a [period], that of the dashboard counts. */
@Serializable
data class Chart(val id: Int, val title: String, val wide: Boolean, val period: Period?, val content: ChartContent)

/** What a user makes and saves. */
@Serializable
data class DashboardBody(val name: String, val shared: Boolean, val period: Period, val charts: List<Chart>)

fun DashboardBody.check() {
    refuseIf(name.isBlank(), DashboardError.name_required)
    refuseIf(name.length > MAX_TEXT || charts.any { it.title.length > MAX_TEXT }, DashboardError.text_too_long)
    refuseIf(charts.size > MAX_CHARTS, DashboardError.too_many_charts)
    refuseIf(charts.distinctBy { it.id }.size != charts.size, DashboardError.invalid_input)
    refuseIf((charts.map { it.period } + period).any { it is Period.Exact }, DashboardError.bad_period)
    period.check()
    for (chart in charts) {
        chart.period?.check()
        chart.content.check()
    }
}

const val MAX_MEASUREMENTS = 8
const val MAX_CHARTS = 12
const val MAX_DASHBOARDS = 50
const val MAX_STEPS = 2_000
private const val MAX_TEXT = 80

/** The database's times only go from 1970 to 2106. */
private val FIRST_DAY = LocalDate.of(2000, 1, 1)
private val LAST_DAY = LocalDate.of(2099, 12, 31)

private object DateSerializer : KSerializer<LocalDate> {
    override val descriptor = PrimitiveSerialDescriptor("Date", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: LocalDate) = encoder.encodeString("$value")
    override fun deserialize(decoder: Decoder): LocalDate = try {
        LocalDate.parse(decoder.decodeString())
    } catch (e: DateTimeException) {
        throw kotlinx.serialization.SerializationException(e)
    }
}
