package io.konektis

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ControlLoopTest {
    @Test fun `a cycle that fails is not the last one`() = runTest {
        var count = 0
        val cycles = Mutex()
        val loop = launch {
            controlLoop(cycles, { 5_000 }) {
                assertTrue(cycles.isLocked, "nothing else may change the devices meanwhile")
                if (++count == 2) throw IllegalStateException("unexpected")
            }
        }
        advanceTimeBy(15_001)
        assertEquals(4, count)
        loop.cancelAndJoin()
        assertFalse(cycles.isLocked)
        assertEquals(4, count, "ends when told to")
    }
}
