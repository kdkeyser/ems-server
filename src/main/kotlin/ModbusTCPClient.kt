package io.konektis

import com.digitalpetri.modbus.client.ModbusTcpClient
import com.digitalpetri.modbus.tcp.client.NettyClientTransportConfig
import com.digitalpetri.modbus.tcp.client.NettyTcpClientTransport
import io.klogging.NoCoLogging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Duration

class ModbusTCPClient(private val host: String, private val port: Int = 502) : NoCoLogging {

    private var client = makeClient()
    private val lock = Any()
    private var closed = false

    private fun makeClient(): ModbusTcpClient {
        // Netty transport — Ktor network sockets don't have a compatible interface with the modbus library
        val transport = NettyTcpClientTransport.create { cfg: NettyClientTransportConfig.Builder ->
            cfg.hostname = host
            cfg.port = port
            // Every caller waits for the slowest device, and a blocking call can't be cut short: a
            // device that is off must fail fast, or stopping the charger waits for it too. By default
            // the library retries by itself with ever longer pauses, which connect() then waits for.
            // The poll loop already retries every cycle.
            cfg.connectPersistent = false
            cfg.connectTimeout = Duration.ofSeconds(2)
        }
        // No connect() here: withClient connects lazily, so constructing device drivers at startup
        // succeeds even while the device is offline.
        return ModbusTcpClient.create(transport)
    }

    /** Disconnects for good. Waits for a call that is still running. */
    fun close() = synchronized(lock) {
        closed = true
        try { client.disconnect() } catch (_: Exception) {}
    }

    suspend fun <T> withClient(f: (client: ModbusTcpClient) -> T): T = withContext(Dispatchers.IO) {
        synchronized(lock) {
            check(!closed) { "The connection to $host was closed" }
            if (!client.isConnected) client.connect()
            try {
                f(client)
            } catch (e: Exception) {
                logger.warn("Modbus connection error for $host, reconnecting: ${e.message}")
                try { client.disconnect() } catch (_: Exception) {} // release the broken transport before replacing it
                try { client = makeClient() } catch (_: Exception) { }
                throw e
            }
        }
    }
}
