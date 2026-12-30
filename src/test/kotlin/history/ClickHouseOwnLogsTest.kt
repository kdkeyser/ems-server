package io.konektis.history

import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import org.testcontainers.utility.MountableFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What ClickHouse writes about itself, with the file that is deployed. By default it keeps all of it forever. */
class ClickHouseOwnLogsTest {
    @Test fun `ClickHouse keeps few logs about itself, and not for long`() = withClickHouse({
        withCopyFileToContainer(MountableFile.forHostPath("deploy/clickhouse/config.d/own-logs.xml"), "/etc/clickhouse-server/config.d/own-logs.xml")
    }) { clickhouse ->
        val client = clickHouseClient()
        suspend fun query(sql: String): String =
            client.post("http://${clickhouse.host}:${clickhouse.port}/") { setBody(sql) }.bodyAsText().trim()

        query("INSERT INTO ems.power_raw (ts, grid_power) VALUES (now(), 1)")
        assertTrue("DB::Exception" in query("SELECT nothing_like_this"), "an error, for error_log")
        Thread.sleep(1500) // error_log collects once a second
        assertEquals("", query("SYSTEM FLUSH LOGS"))

        // The flush also makes tables for things that never happen here; those stay empty.
        val tables = query("SELECT name, engine_full LIKE '%TTL event_date + toIntervalDay(7)%' FROM system.tables WHERE database = 'system' AND total_rows > 0 ORDER BY name FORMAT CSV")
        assertEquals("\"error_log\",1\n\"query_log\",1", tables)
    }
}
