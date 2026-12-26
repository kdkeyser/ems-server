package io.konektis.dashboards

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import kotlin.test.*

class DefinitionTest {
    private val lines = ChartContent.OverTime(listOf(Measurement.SOLAR, Measurement.GRID), Calculation.AVERAGE, Step.AUTO, Style.LINES, stacked = false)
    private val today = Period.Relative(Range.TODAY)
    private fun chart(id: Int = 1, content: ChartContent = lines, title: String = "", period: Period? = null) = Chart(id, title, wide = false, period, content)
    private fun body(vararg charts: Chart, name: String = "Winter") = DashboardBody(name, shared = false, today, charts.toList())

    private fun assertRefused(error: DashboardError, check: () -> Unit) = assertEquals(error, assertFailsWith<DashboardException> { check() }.error)

    @Test fun `what makes sense is allowed`() {
        body().check()
        body(
            chart(1), chart(2, lines.copy(calculation = Calculation.ENERGY, style = Style.BARS)),
            chart(3, lines.copy(measurements = listOf(Measurement.BATTERY_LEVEL), calculation = Calculation.LOWEST)),
            chart(4, lines.copy(measurements = listOf(Measurement.CHARGER, Measurement.HEATPUMP), style = Style.AREA, stacked = true)),
            chart(5, ChartContent.Heatmap(Measurement.HEATPUMP, Calculation.ENERGY), period = Period.Fixed(LocalDate.parse("2026-01-01"), LocalDate.parse("2026-12-31"))),
        ).check()
    }

    @Test fun `every rule is checked`() {
        fun refused(error: DashboardError, content: ChartContent) = assertRefused(error) { content.check() }
        refused(DashboardError.no_measurements, lines.copy(measurements = emptyList()))
        refused(DashboardError.too_many_measurements, lines.copy(measurements = Measurement.entries.filter { it != Measurement.BATTERY_LEVEL }.take(9)))
        refused(DashboardError.duplicate_measurement, lines.copy(measurements = listOf(Measurement.SOLAR, Measurement.SOLAR)))
        refused(DashboardError.mixed_units, lines.copy(measurements = listOf(Measurement.SOLAR, Measurement.BATTERY_LEVEL)))
        refused(DashboardError.level_has_no_energy, lines.copy(measurements = listOf(Measurement.BATTERY_LEVEL), calculation = Calculation.ENERGY))
        refused(DashboardError.level_has_no_energy, ChartContent.Heatmap(Measurement.BATTERY_LEVEL, Calculation.ENERGY))
        refused(DashboardError.cannot_stack, lines.copy(style = Style.AREA, stacked = true)) // net grid goes both ways
        val stack = lines.copy(measurements = listOf(Measurement.SOLAR, Measurement.CHARGER), style = Style.BARS, stacked = true)
        stack.check()
        refused(DashboardError.cannot_stack, stack.copy(style = Style.LINES))
        refused(DashboardError.cannot_stack, stack.copy(calculation = Calculation.HIGHEST))
        refused(DashboardError.cannot_stack, stack.copy(measurements = listOf(Measurement.BATTERY_LEVEL)))

        assertRefused(DashboardError.name_required) { body(name = "  ").check() }
        assertRefused(DashboardError.text_too_long) { body(name = "x".repeat(81)).check() }
        assertRefused(DashboardError.text_too_long) { body(chart(title = "x".repeat(81))).check() }
        assertRefused(DashboardError.too_many_charts) { body(*Array(13) { chart(it) }).check() }
        assertRefused(DashboardError.invalid_input) { body(chart(1), chart(1)).check() }
        for ((from, to) in listOf("2026-02-02" to "2026-02-01", "1999-12-31" to "2026-01-01", "2026-01-01" to "2100-01-01"))
            assertRefused(DashboardError.bad_period) { Period.Fixed(LocalDate.parse(from), LocalDate.parse(to)).check() }
        assertRefused(DashboardError.bad_period) { body(chart(period = Period.Fixed(LocalDate.MAX, LocalDate.MIN))).check() }
    }

    @Test fun `an exact range can be asked for, but not saved`() {
        assertEquals(Period.Exact(1798239600, 1798243200), Json.decodeFromString<Period>("""{"type":"exact","from":1798239600,"to":1798243200}"""))
        val hour = Period.Exact(1798239600, 1798243200)
        hour.check()
        for (wrong in listOf(hour.copy(to = hour.from), hour.copy(from = -1), hour.copy(to = Long.MAX_VALUE), hour.copy(from = Long.MIN_VALUE)))
            assertRefused(DashboardError.bad_period) { wrong.check() }
        assertRefused(DashboardError.bad_period) { body(chart(period = hour)).check() }
        assertRefused(DashboardError.bad_period) { body().copy(period = hour).check() }
    }

    /** Saved dashboards are stored like this, so it may only be extended. */
    @Test fun `the format of a saved dashboard`() {
        val text = """{"name":"Winter","shared":false,"period":{"type":"relative","range":"last_7_days"},"charts":[""" +
            """{"id":1,"title":"Mine","wide":true,"period":{"type":"fixed","from":"2026-01-01","to":"2026-01-31"},"content":{"type":"over_time","measurements":["solar","grid_import"],"calculation":"energy","step":"day","style":"bars","stacked":true}},""" +
            """{"id":2,"title":"","wide":false,"period":null,"content":{"type":"heatmap","measurement":"battery_level","calculation":"average"}}]}"""
        val body = Json.decodeFromString<DashboardBody>(text)
        body.check()
        assertEquals(text, Json.encodeToString(body))
    }

    @Test fun `the web app knows every value`() {
        val source = File("web/src/dashboards/types.ts").readText()
        fun web(list: String) = Regex("'([\\w]+)'").findAll(assertNotNull(Regex("export const $list = \\[(.*?)] as const", RegexOption.DOT_MATCHES_ALL).find(source), list).groupValues[1])
            .map { it.groupValues[1] }.toList()
        fun names(serializer: KSerializer<*>) = serializer.descriptor.let { d -> (0 until d.elementsCount).map(d::getElementName) }
        assertEquals(names(Measurement.serializer()), web("measurements"))
        assertEquals(names(Calculation.serializer()), web("calculations"))
        assertEquals(names(Step.serializer()), web("steps"))
        assertEquals(names(Style.serializer()), web("styles"))
        assertEquals(names(Range.serializer()), web("ranges"))
        assertEquals(DashboardError.entries.map { it.name }, web("errorCodes"))
    }
}
