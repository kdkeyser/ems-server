package io.konektis.ems

import io.konektis.devices.Watt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class SparePowerTest {
    private val time = TestTimeSource()
    private val spare = SparePower(time)
    private val limit = Watt(1_000)
    private var last: Spare = Spare.Unknown

    /** One reading every 5 seconds. The answer is that of the last one. */
    private fun pass(duration: Duration, watts: Int?): Spare {
        repeat((duration / 5.seconds).toInt()) {
            last = spare.learn(watts?.let(::Watt), limit)
            time += 5.seconds
        }
        return last
    }

    @Test fun `unknown in the first minute`() {
        assertEquals(Spare.Unknown, pass(1.minutes, 2_000))
        assertEquals(Spare.Known(Watt(2_000), SpareLevel.EXCESS), pass(5.seconds, 2_000))
    }

    @Test fun `a short cloud changes nothing`() {
        pass(5.minutes, 2_000)
        assertEquals(Spare.Known(Watt(1_600), SpareLevel.EXCESS), pass(1.minutes, 0))
    }

    @Test fun `nor does a kettle that stops for a minute`() {
        pass(5.minutes, 500)
        assertEquals(Spare.Known(Watt(900), SpareLevel.BALANCED), pass(1.minutes, 2_500))
    }

    @Test fun `the average covers five minutes`() {
        pass(5.minutes, 2_000)
        assertEquals(Spare.Known(Watt.ZERO, SpareLevel.BALANCED), pass(5.minutes, 0))
    }

    @Test fun `exactly the limit is enough`() {
        assertEquals(Spare.Known(Watt(1_000), SpareLevel.EXCESS), pass(2.minutes, 1_000))
        assertEquals(Spare.Known(Watt(999), SpareLevel.BALANCED), pass(5.minutes, 999))
    }

    @Test fun `short by the limit is too little, and anything in between is about the same`() {
        assertEquals(Spare.Known(Watt(-999), SpareLevel.BALANCED), pass(2.minutes, -999))
        assertEquals(Spare.Known(Watt(-1_000), SpareLevel.SHORT), pass(5.minutes, -1_000))
    }

    @Test fun `a changed limit counts at once`() {
        pass(2.minutes, 1_500)
        assertEquals(Spare.Known(Watt(1_500), SpareLevel.BALANCED), spare.learn(Watt(1_500), Watt(1_501)))
        assertEquals(Spare.Known(Watt(1_500), SpareLevel.EXCESS), spare.learn(null, Watt(1_500)))
    }

    @Test fun `a short gap keeps the answer, a longer one doesn't`() {
        pass(5.minutes, 2_000)
        assertEquals(Spare.Known(Watt(2_000), SpareLevel.EXCESS), pass(30.seconds, null))
        assertEquals(Spare.Unknown, pass(5.seconds, null))
    }

    @Test fun `it starts anew after a reset`() {
        pass(5.minutes, 2_000)
        spare.reset()
        assertEquals(Spare.Unknown, pass(1.minutes, 100))
        assertEquals(Spare.Known(Watt(100), SpareLevel.BALANCED), pass(5.seconds, 100))
    }

    @Test fun `nothing from before a long gap counts`() {
        pass(5.minutes, 2_000)
        pass(1.minutes, null)
        assertEquals(Spare.Unknown, pass(1.minutes, 100))
        assertEquals(Spare.Known(Watt(100), SpareLevel.BALANCED), pass(5.seconds, 100))
    }
}
