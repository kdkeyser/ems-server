package io.konektis

import io.konektis.devices.World
import io.konektis.devices.Watt
import io.konektis.devices.battery.Battery
import io.konektis.devices.smartConsumers.ConsumeMode
import io.konektis.devices.smartConsumers.SmartConsumer
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class HandBackTest {
    private val log = mutableListOf<String>()
    private val battery = mockk<Battery>(relaxed = true).also {
        coEvery { it.setChargingPower(any()) } answers { log += "steer" }
        coEvery { it.releaseToInverter() } answers { log += "release"; true }
    }
    private val heatPump = mockk<SmartConsumer>(relaxed = true)
    private val world = World(mockk(relaxed = true), null, emptyMap(), heatPump, battery)

    @Test fun `after the hand-back no cycle steers the battery again`() = runTest {
        val cycles = Mutex()
        val loop = launch { while (true) { cycles.withLock { battery.setChargingPower(Watt(1000)) }; delay(5_000) } }
        advanceTimeBy(12_000)
        handBack(cycles) { world }
        advanceTimeBy(60_000)
        assertEquals("release", log.last())
        assertEquals(1, log.count { it == "release" })
        coVerify { heatPump.setConsumeMode(ConsumeMode.Normal) }
        loop.cancelAndJoin()
    }

    @Test fun `a cycle that hangs does not keep the battery from being released`() = runTest {
        val cycles = Mutex(locked = true)
        handBack(cycles) { world }
        assertEquals(listOf("release"), log)
    }
}
