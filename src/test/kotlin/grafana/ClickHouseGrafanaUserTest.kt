package io.konektis.grafana

import io.konektis.history.clickHouseClient
import io.konektis.history.withClickHouse
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import org.testcontainers.utility.MountableFile
import kotlin.test.*

/** The user Grafana signs in as, from the file that is deployed. */
class ClickHouseGrafanaUserTest {
    @Test fun grafanaUserCanReadButNotWrite() = withClickHouse({
        withEnv("GRAFANA_CH_PASSWORD", "testpass")
        withCopyFileToContainer(MountableFile.forHostPath("deploy/clickhouse/users.d/grafana.xml"), "/etc/clickhouse-server/users.d/grafana.xml")
    }) { clickhouse ->
        val client = clickHouseClient()
        suspend fun query(sql: String, vararg settings: Pair<String, Int>): String =
            client.post("http://${clickhouse.host}:${clickhouse.port}/") {
                parameter("user", "grafana")
                parameter("password", "testpass")
                for ((name, value) in settings) parameter(name, value)
                setBody(sql)
            }.bodyAsText()

        assertEquals("0", query("SELECT count() FROM ems.power_raw FORMAT TabSeparated").trim(), "grafana user must be able to SELECT")
        // Grafana's datasource sets this on every query; a plain read-only profile refuses it.
        assertEquals("0", query("SELECT count() FROM ems.power_1m FORMAT TabSeparated", "max_execution_time" to 30).trim())

        val write = query("INSERT INTO ems.power_raw (ts, grid_power) VALUES (now(), 1)")
        assertTrue(
            write.contains("readonly", ignoreCase = true) || write.contains("Cannot", ignoreCase = true),
            "INSERT should be rejected for the read-only user, got: $write",
        )
    }
}
