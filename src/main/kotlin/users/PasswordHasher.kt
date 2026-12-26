package io.konektis.users

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.Normalizer
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

private const val ALGORITHM = "pbkdf2-sha256"
private const val KEY_BYTES = 32
private const val SALT_BYTES = 16

/**
 * Salted PBKDF2 password hashes, stored as `algorithm$iterations$salt$hash` so the cost can be raised
 * without invalidating existing hashes.
 *
 * Hashing is deliberately slow, so it runs on two low-priority threads of its own: a burst of logins
 * queues here instead of competing with the 5-second control loop. At most [maxPending] wait or run at
 * once; more are refused with [UserError.TooBusy], so that guessing can't build a queue of minutes.
 */
class PasswordHasher(
    private val iterations: Int = 600_000,
    private val maxPending: Int = 16,
    private val derive: (CharArray, ByteArray, Int) -> ByteArray = Companion::pbkdf2,
) {
    private val dispatcher = Executors.newFixedThreadPool(2) { task ->
        Thread(task, "password-hash").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }.asCoroutineDispatcher()
    private val random = SecureRandom()
    private val waitingOrRunning = AtomicInteger()

    /** How many hashes are waiting or being computed. */
    val pending: Int get() = waitingOrRunning.get()

    private suspend fun <T> queued(work: () -> T): T {
        if (waitingOrRunning.incrementAndGet() > maxPending) {
            waitingOrRunning.decrementAndGet()
            throw UserException(UserError.TooBusy)
        }
        try {
            return withContext(dispatcher) { work() }
        } finally {
            waitingOrRunning.decrementAndGet()
        }
    }

    /** Matches no password, but costs as much to check as a real hash. */
    val unknownUserHash: String = encode(iterations, randomBytes(SALT_BYTES), randomBytes(KEY_BYTES))

    suspend fun hash(password: String): String = queued {
        val salt = randomBytes(SALT_BYTES)
        encode(iterations, salt, derive(password.normalized(), salt, iterations))
    }

    suspend fun verify(password: String, encoded: String): Boolean = queued {
        val (algorithm, iterations, salt, hash) = encoded.split('$')
        check(algorithm == ALGORITHM) { "Unknown password hash algorithm: $algorithm" }
        val decoder = Base64.getDecoder()
        MessageDigest.isEqual(
            decoder.decode(hash),
            derive(password.normalized(), decoder.decode(salt), iterations.toInt()),
        )
    }

    private fun randomBytes(size: Int) = ByteArray(size).also(random::nextBytes)

    private fun encode(iterations: Int, salt: ByteArray, hash: ByteArray): String {
        val encoder = Base64.getEncoder()
        return listOf(ALGORITHM, iterations, encoder.encodeToString(salt), encoder.encodeToString(hash)).joinToString("$")
    }

    companion object {
        fun pbkdf2(password: CharArray, salt: ByteArray, iterations: Int): ByteArray =
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(PBEKeySpec(password, salt, iterations, KEY_BYTES * 8)).encoded
    }
}

/** Keyboards differ in how they encode accents; NFC makes the same visible password the same bytes. */
private fun String.normalized(): CharArray = Normalizer.normalize(this, Normalizer.Form.NFC).toCharArray()
