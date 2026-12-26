package io.konektis.ems

import io.konektis.devices.Watt
import io.konektis.devices.smartConsumers.ConsumeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class HeatStorageTest {
    private val time = TestTimeSource()
    private val storage = HeatStorage(time)

    /** The answer after these readings have lasted for [lasting], asked every 5 s. */
    private fun after(lasting: Duration, leftOver: Int?, charge: Int? = 95): ConsumeMode {
        var answer = storage.decide(leftOver?.let(::Watt), charge, Watt(2_000))
        repeat((lasting / 5.seconds).toInt()) {
            time += 5.seconds
            answer = storage.decide(leftOver?.let(::Watt), charge, Watt(2_000))
        }
        return answer
    }
    private fun store(watts: Int) = ConsumeMode.StoreHeat(Watt(watts))

    @Test fun `starts after five minutes of enough sun`() {
        assertEquals(ConsumeMode.Normal, after(4.minutes + 55.seconds, 2_500))
        assertEquals(store(2_500), after(5.seconds, 2_500))
    }

    @Test fun `a cloud in between starts the five minutes again`() {
        after(4.minutes, 2_500)
        after(5.seconds, 1_900)
        assertEquals(ConsumeMode.Normal, after(4.minutes, 2_500))
    }

    @Test fun `waits until the battery is 90 percent full`() {
        assertEquals(ConsumeMode.Normal, after(20.minutes, 5_000, charge = 89))
        assertEquals(ConsumeMode.Normal, after(20.minutes, 5_000, charge = null))
        assertEquals(store(5_000), after(5.minutes, 5_000, charge = 90))
    }

    @Test fun `the limit follows the sun, but not every flicker, and never below half the threshold`() {
        after(5.minutes, 2_500)
        assertEquals(store(2_500), after(5.seconds, 2_610))
        assertEquals(store(3_400), after(5.seconds, 3_480))
        assertEquals(store(1_000), after(5.seconds, -800))
        assertEquals(store(20_000), after(5.seconds, 30_000))
    }

    @Test fun `stops after five minutes of too little sun, and then waits again`() {
        after(5.minutes, 2_500)
        assertEquals(store(1_000), after(4.minutes + 55.seconds, 900))
        assertEquals(ConsumeMode.Normal, after(5.seconds, 900))
        assertEquals(ConsumeMode.Normal, after(4.minutes, 2_500))
    }

    @Test fun `a short cloud doesn't stop it`() {
        after(5.minutes, 2_500)
        after(4.minutes, 0)
        after(5.seconds, 1_500)
        assertEquals(store(1_000), after(4.minutes, 0))
    }

    @Test fun `stops at once when the battery drops below 80 percent`() {
        after(5.minutes, 2_500)
        assertEquals(store(2_500), after(5.seconds, 2_500, charge = 80))
        assertEquals(ConsumeMode.Normal, after(0.seconds, 2_500, charge = 79))
    }

    @Test fun `survives a short gap in the readings, but not a long one`() {
        after(5.minutes, 2_500)
        assertEquals(store(2_500), after(25.seconds, null))
        assertEquals(store(2_500), after(0.seconds, 2_500))
        assertEquals(store(2_500), after(25.seconds, null))
        assertEquals(ConsumeMode.Normal, after(5.seconds, null))
    }

    @Test fun `reset ends it and forgets the sun so far`() {
        after(5.minutes, 2_500)
        storage.reset()
        assertEquals(ConsumeMode.Normal, after(4.minutes, 2_500))
    }
}
