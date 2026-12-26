package io.konektis

import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** A Modbus TCP device on 127.0.0.1. Answers reads with registers holding [value] (32 bits in the last two) and accepts every write. */
class FakeModbusDevice(port: Int = 0, private val value: Int = 42) : AutoCloseable {
    private val server = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress("127.0.0.1", port)) }
    private val connections = CopyOnWriteArrayList<Socket>()
    val port = server.localPort

    /** What happened, in order: `write 40151=803`, `closed`. */
    val events = CopyOnWriteArrayList<String>()

    init {
        thread(isDaemon = true) {
            runCatching {
                while (true) {
                    val socket = server.accept().also(connections::add)
                    thread(isDaemon = true) {
                        runCatching { answer(socket) }
                        events += "closed"
                    }
                }
            }
        }
    }

    private fun answer(socket: Socket) {
        while (true) {
            val header = socket.inputStream.readNBytes(7)
            if (header.size < 7) return
            val pdu = ByteBuffer.wrap(socket.inputStream.readNBytes(ByteBuffer.wrap(header).getShort(4) - 1))
            val function = pdu.get(0).toInt()
            val register = pdu.getShort(1).toInt() and 0xFFFF
            val reply = when (function) {
                3, 4 -> {
                    val count = pdu.getShort(3).toInt()
                    ByteBuffer.allocate(2 + 2 * count).put(function.toByte()).put((2 * count).toByte())
                        .apply { if (count >= 2) putInt(2 * count - 2, value) else putShort(2, value.toShort()) }.array()
                }
                6 -> pdu.array().also { events += "write $register=${pdu.getShort(3)}" }
                16 -> pdu.array().copyOf(5).also { events += "write $register=${pdu.getInt(6)}" }
                else -> return
            }
            socket.outputStream.write(
                ByteBuffer.allocate(7 + reply.size).put(header, 0, 4).putShort((reply.size + 1).toShort())
                    .put(header[6]).put(reply).array()
            )
        }
    }

    override fun close() {
        server.close()
        connections.forEach { it.close() }
    }
}
