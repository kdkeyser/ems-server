package io.konektis.cardata

import kotlin.test.*

class SocParserTest {
    private val desc = "vehicle.drivetrain.electricEngine.charging.soc"

    @Test
    fun extractsIntegerSoc() {
        val payload = """{"vin":"WBA1","data":{"$desc":{"value":73,"timestamp":"2026-06-06T10:00:00Z"}}}"""
        assertEquals(SocReading(73, java.time.Instant.parse("2026-06-06T10:00:00Z")), parseSocReading(payload, desc))
    }

    @Test
    fun acceptsABareValue() {
        assertEquals(SocReading(73, null), parseSocReading("""{"data":{"$desc":73}}""", desc))
    }

    @Test
    fun roundsDecimalSoc() {
        val payload = """{"vin":"WBA1","data":{"$desc":{"value":72.6,"timestamp":"t"}}}"""
        assertEquals(73, parseSocReading(payload, desc)?.soc)
    }

    @Test
    fun acceptsStringNumberValue() {
        val payload = """{"vin":"WBA1","data":{"$desc":{"value":"50","timestamp":"t"}}}"""
        assertEquals(50, parseSocReading(payload, desc)?.soc)
    }

    @Test
    fun returnsNullWhenDescriptorAbsent() {
        val payload = """{"vin":"WBA1","data":{"some.other.descriptor":{"value":10}}}"""
        assertNull(parseSocReading(payload, desc)?.soc)
    }

    @Test
    fun returnsNullOnMalformedJson() {
        assertNull(parseSocReading("not json", desc))
        assertNull(parseSocReading("""{"data":{"$desc":{"value":"NaN"}}}""", desc))
    }
}
