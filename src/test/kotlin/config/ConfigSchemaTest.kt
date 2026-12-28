package io.konektis.config

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ConfigSchemaTest {
    private val schema = ConfigSchemaBuilder.build()
    private fun field(obj: ObjectSchema, name: String) = obj.fields.single { it.name == name }

    /** The web app checks its labels against this copy. UPDATE_FIXTURES=1 renews it. */
    @Test fun `the web app's tests use today's schema`() {
        val actual = Json { encodeDefaults = true; prettyPrint = true }.encodeToString(schema)
        val file = File("web/src/test/schema.json")
        if (System.getenv("UPDATE_FIXTURES") == "1") file.writeText(actual + "\n")
        assertEquals(actual, file.readText().trimEnd())
    }

    @Test fun `fields that are only stored for the previous version are not in the forms, but are stored`() {
        val ocpp = field(schema.settings, "ocpp").fields.orEmpty().map { it.name }
        assertTrue("heartbeatInterval" in ocpp)
        assertTrue(ocpp.none { it in setOf("enabled", "connectionTimeout") })
        val stored = ConfigService.DEFAULT_JSON.encodeToString(OcppConfig(300))
        assertTrue("\"enabled\":true" in stored && "\"connectionTimeout\":60" in stored, stored)
    }

    @Test fun `exposes every device kind`() {
        assertEquals(DeviceKind.entries.toSet(), schema.deviceKinds.keys)
    }

    @Test fun `enum fields carry their options`() {
        val type = field(schema.deviceKinds.getValue(DeviceKind.solar), "type")
        assertEquals(FieldType.enum, type.type)
        assertEquals(listOf("SMA_Sunny_Boy"), type.enumValues)
        assertTrue(type.required)
    }

    @Test fun `a charger is an OCPP charger, and has no address`() {
        val type = field(schema.deviceKinds.getValue(DeviceKind.charger), "type")
        assertEquals(listOf("OCPP"), type.enumValues)
        assertTrue(schema.deviceKinds.getValue(DeviceKind.charger).fields.none { it.name == "host" })
    }

    @Test fun `fields with a default are optional, fields without are required`() {
        val charger = schema.deviceKinds.getValue(DeviceKind.charger)
        assertTrue(field(charger, "name").required, "name has no default")
        assertTrue(field(charger, "chargePointId").required)
        // connectorId defaults to 1
        assertTrue(!field(charger, "connectorId").required)
    }

    @Test fun `nested objects are described recursively`() {
        val cc = field(schema.deviceKinds.getValue(DeviceKind.charger), "chargingCurrent")
        assertEquals(FieldType.`object`, cc.type)
        val nested = assertNotNull(cc.fields)
        assertEquals(setOf("min", "max"), nested.map { it.name }.toSet())
        assertEquals(FieldType.double, nested.single { it.name == "min" }.type)
    }

    @Test fun `field types map to primitives`() {
        val car = schema.deviceKinds.getValue(DeviceKind.car)
        assertEquals(FieldType.boolean, field(car, "enabled").type)
        assertEquals(FieldType.int, field(car, "brokerPort").type)
        assertEquals(FieldType.string, field(car, "vin").type)
    }

    @Test fun `grid is described too`() {
        assertEquals(setOf("type", "host"), schema.grid.fields.map { it.name }.toSet())
        assertEquals(FieldType.enum, field(schema.grid, "type").type)
    }

    @Test fun `settings are described too`() {
        assertEquals(setOf("ocpp", "strategy", "pollIntervalMs", "spareFromWatts", "peakFromWatts"), schema.settings.fields.map { it.name }.toSet())
        assertEquals(listOf("SurplusPriority", "SimpleGridCompensation"), field(schema.settings, "strategy").enumValues)
        assertTrue(field(schema.settings, "ocpp").fields!!.any { it.name == "acceptUnknownIdTags" && it.type == FieldType.boolean })
    }
}
