package io.konektis.history

import io.konektis.config.ClickHouseConfig
import io.konektis.ems.EMSState
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.testcontainers.DockerClientFactory
import org.testcontainers.containers.GenericContainer
import org.testcontainers.containers.wait.strategy.Wait
import org.testcontainers.utility.MountableFile
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * All real SQL is only tested against a real ClickHouse, which needs a container socket. Without one those
 * tests are skipped, unless REQUIRE_DOCKER=1 says that they must run: then they fail. For podman:
 *
 *     export DOCKER_HOST="unix:///run/user/$(id -u)/podman/podman.sock" TESTCONTAINERS_RYUK_DISABLED=true
 */
fun skipOrFailWithoutDocker(
    available: Boolean = runCatching { DockerClientFactory.instance().isDockerAvailable }.getOrDefault(false),
    required: Boolean = System.getenv("REQUIRE_DOCKER") == "1",
) {
    if (required) assertTrue(available, "REQUIRE_DOCKER=1, but no container socket is reachable (DOCKER_HOST)")
    else assumeTrue("No container socket: skipped. REQUIRE_DOCKER=1 makes that a failure.", available)
}

/**
 * A ClickHouse with the tables of deploy/clickhouse-init.sql, for as long as [test] runs. The image applies that
 * file before it answers /ping. Our code only talks HTTP to it, so no JDBC is involved.
 */
fun withClickHouse(configure: GenericContainer<*>.() -> Unit = {}, test: suspend (ClickHouseConfig) -> Unit) {
    skipOrFailWithoutDocker()
    GenericContainer("clickhouse/clickhouse-server:24.8").apply {
        withExposedPorts(8123)
        withCopyFileToContainer(MountableFile.forHostPath("deploy/clickhouse-init.sql"), "/docker-entrypoint-initdb.d/init.sql")
        configure()
        waitingFor(Wait.forHttp("/ping").forPort(8123).forStatusCode(200))
    }.use { container ->
        container.start()
        runBlocking { test(ClickHouseConfig(enabled = true, host = container.host, port = container.getMappedPort(8123))) }
    }
}

/** A reading of [state] in every minute from [from]. */
suspend fun HistoryWriter.writeMinutes(from: Instant, minutes: Int, state: (minute: Int) -> EMSState) {
    for (m in 0 until minutes) enqueue(TimestampedEmsState(from.plusSeconds(60L * m), state(m)))
    flushOnce()
}

class TestClickHouseTest {
    @Test fun `without a container socket the SQL tests are skipped, or fail where they are required`() {
        skipOrFailWithoutDocker(available = true, required = true)
        skipOrFailWithoutDocker(available = true, required = false)
        assertFailsWith<org.junit.AssumptionViolatedException> { skipOrFailWithoutDocker(available = false, required = false) }
        assertFailsWith<AssertionError> { skipOrFailWithoutDocker(available = false, required = true) }
    }
}
