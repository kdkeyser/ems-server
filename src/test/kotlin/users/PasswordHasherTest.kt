package io.konektis.users

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

class PasswordHasherTest {
    private val hasher = PasswordHasher(iterations = 2)

    @Test fun `accepts the right password and rejects a wrong one`() = runBlocking {
        val hash = hasher.hash("correct horse")
        assertTrue(hasher.verify("correct horse", hash))
        assertFalse(hasher.verify("correct horsE", hash))
    }

    @Test fun `stores algorithm and iterations, and salts every hash`() = runBlocking {
        val a = hasher.hash("same")
        assertTrue(a.startsWith("pbkdf2-sha256$2$"), a)
        assertNotEquals(a, hasher.hash("same"))
    }

    @Test fun `verifies a hash made with a different iteration count`() = runBlocking {
        assertTrue(PasswordHasher(iterations = 5).verify("pw", hasher.hash("pw")))
    }

    @Test fun `defaults to 600000 iterations`() = runBlocking {
        assertTrue(PasswordHasher().hash("pw").startsWith("pbkdf2-sha256$600000$"))
    }

    @Test fun `composed and decomposed accents are the same password`() = runBlocking {
        assertTrue(hasher.verify("caf\u0065\u0301", hasher.hash("caf\u00e9")))
    }

    @Test fun `runs at most two checks at once`() = runBlocking {
        val running = AtomicInteger(); val peak = AtomicInteger()
        val slow = PasswordHasher(iterations = 1) { _, _, _ ->
            peak.accumulateAndGet(running.incrementAndGet(), ::maxOf)
            Thread.sleep(20)
            running.decrementAndGet()
            ByteArray(32)
        }
        List(10) { async { slow.hash("x") } }.awaitAll()
        assertEquals(2, peak.get())
    }
}
