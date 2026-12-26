package io.konektis.users

import io.konektis.ocpp.freshTestDb
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

class UserServiceTest {
    private val users = testUserService()

    private suspend fun assertCode(code: UserError, block: suspend () -> Unit) =
        assertEquals(code, assertFailsWith<UserException> { block() }.error)

    @Test fun `verifies a user, ignoring username case and surrounding space`() = runBlocking {
        val koen = users.add(" Koen ", "password1", Role.ADMIN)
        assertEquals("Koen", koen.username)
        assertEquals(koen, users.verify("koEN ", "password1"))
        assertNull(users.verify("Koen", "wrong"))
        assertNull(users.verify("nobody", "password1"))
    }

    @Test fun `refuses a username that differs only by case`() = runBlocking {
        users.add("Koen", "password1", Role.ADMIN)
        assertCode(UserError.UsernameTaken) { users.add("KOEN", "password2", Role.USER) }
    }

    @Test fun `adding the same name at the same time creates one user`() = runBlocking {
        val results = List(6) { async { runCatching { users.add("Dup", "password1", Role.USER) } } }.awaitAll()
        assertEquals(1, results.count { it.isSuccess })
        assertTrue(results.mapNotNull { it.exceptionOrNull() }.all { (it as UserException).error == UserError.UsernameTaken })
    }

    @Test fun `validates usernames and passwords`() = runBlocking {
        assertCode(UserError.InvalidUsername) { users.add("  ", "password1", Role.USER) }
        assertCode(UserError.InvalidUsername) { users.add("x".repeat(65), "password1", Role.USER) }
        assertCode(UserError.PasswordTooShort) { users.add("a", "1234567", Role.USER) }
        users.add("x".repeat(64), "12345678", Role.USER)
        Unit
    }

    @Test fun `you cannot remove yourself`() = runBlocking {
        val a = users.add("a", "password1", Role.ADMIN)
        users.add("b", "password1", Role.ADMIN)
        assertCode(UserError.CannotRemoveSelf) { users.remove(a.id, a.id) }
    }

    @Test fun `two admins removing each other leaves one`() = runBlocking {
        val a = users.add("a", "password1", Role.ADMIN)
        val b = users.add("b", "password1", Role.ADMIN)
        listOf(async { runCatching { users.remove(a.id, b.id) } }, async { runCatching { users.remove(b.id, a.id) } }).awaitAll()
        assertEquals(1, users.list().size)
    }

    @Test fun `removing an unknown user is not found`() = runBlocking {
        assertCode(UserError.NotFound) { users.remove(1, 999) }
    }

    @Test fun `ids are never reused`() = runBlocking {
        val a = users.add("a", "password1", Role.ADMIN)
        val b = users.add("b", "password1", Role.USER)
        users.remove(a.id, b.id)
        assertTrue(users.add("c", "password1", Role.USER).id > b.id)
    }

    @Test fun `setting a password replaces the old one`() = runBlocking {
        val a = users.add("a", "password1", Role.USER)
        users.setPassword(a.id, "password2")
        assertNull(users.verify("a", "password1"))
        assertNotNull(users.verify("a", "password2"))
        assertCode(UserError.PasswordTooShort) { users.setPassword(a.id, "short") }
        assertCode(UserError.NotFound) { users.setPassword(999, "password2") }
    }

    @Test fun `changing your own password needs the current one`() = runBlocking {
        val a = users.add("a", "password1", Role.USER)
        assertCode(UserError.WrongPassword) { users.changeOwnPassword(a.id, "nope", "password2") }
        users.changeOwnPassword(a.id, "password1", "password2")
        assertNotNull(users.verify("a", "password2"))
        Unit
    }

    @Test fun `removal and password change notify that user's connections only`() = runBlocking {
        val a = users.add("a", "password1", Role.ADMIN)
        val b = users.add("b", "password1", Role.USER)
        val forA = AtomicInteger(); val forB = AtomicInteger()
        users.onAccessEnded(a.id) { forA.incrementAndGet() }
        val closed = users.onAccessEnded(b.id) { fail("unregistered callback ran") }
        users.onAccessEnded(b.id) { forB.incrementAndGet() }
        closed.close()
        users.setPassword(b.id, "password2")
        assertEquals(1, forB.get())
        users.remove(a.id, b.id)
        assertEquals(2, forB.get())
        assertEquals(0, forA.get())
    }

    @Test fun `a verified user stops being current after a password change or removal`() = runBlocking {
        val a = users.add("a", "password1", Role.ADMIN)
        val b = users.add("b", "password1", Role.USER)
        assertTrue(users.isCurrent(b))
        users.setPassword(b.id, "password2")
        assertFalse(users.isCurrent(b))
        val again = users.verify("b", "password2")!!
        users.remove(a.id, b.id)
        assertFalse(users.isCurrent(again))
    }

    @Test fun `a burst of wrong logins leaves other work unaffected`() = runBlocking {
        val busy = UserService(io.konektis.ocpp.freshTestDb(), PasswordHasher(1) { _, _, _ -> Thread.sleep(100); ByteArray(32) }, 0)
            .also { it.init() }
        val logins = List(40) { async(kotlinx.coroutines.Dispatchers.Default) { runCatching { busy.verify("x", "y") } } }
        kotlinx.coroutines.delay(100)
        // Same dispatchers and database access as the control loop's tick.
        val tick = kotlin.time.measureTime {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {}
            busy.list()
        }
        assertTrue(logins.any { it.isActive }, "logins finished before the tick; the test proves nothing")
        assertTrue(tick.inWholeMilliseconds < 500, "took $tick")
        // Those beyond the queue were turned away instead of waiting.
        assertTrue(logins.awaitAll().any { (it.exceptionOrNull() as? UserException)?.error == UserError.TooBusy })
    }

    /** Otherwise the time a login takes tells whether the username exists. */
    @Test fun `a login with an unknown username costs a password check too`() = runBlocking {
        val checks = AtomicInteger()
        val counting = UserService(freshTestDb(), PasswordHasher(1) { password, salt, iterations ->
            checks.incrementAndGet()
            PasswordHasher.pbkdf2(password, salt, iterations)
        }, 0).also { it.init() }
        counting.add("koen", "password1", Role.ADMIN)
        for ((username, expected) in listOf("koen" to 1, "nobody" to 1)) {
            checks.set(0)
            assertNull(counting.verify(username, "wrong-password"))
            assertEquals(expected, checks.get(), username)
        }
    }

    @Test fun `only admins have permissions`() {
        assertEquals(setOf(Permission.MANAGE_USERS, Permission.MANAGE_SETUP, Permission.CHANGE_MODE, Permission.VIEW_LOGS), Role.ADMIN.permissions())
        assertEquals(emptySet(), Role.USER.permissions())
    }

    @Test fun `a password an admin sets meanwhile is not overwritten by the user's own change`() = runBlocking {
        val db = freshTestDb()
        val admin = testUserService(db)
        val anna = admin.add("anna", "old-password", Role.USER)
        // The admin is just faster: their change lands while the user's new password is being hashed.
        val hasher = PasswordHasher(iterations = 1) { password, salt, iterations ->
            if (String(password) == "annas-new-password") runBlocking { admin.setPassword(anna.id, "set-by-admin") }
            PasswordHasher.pbkdf2(password, salt, iterations)
        }
        val refused = assertFailsWith<UserException> {
            UserService(db, hasher, failureDelayMs = 0).changeOwnPassword(anna.id, "old-password", "annas-new-password")
        }
        assertEquals(UserError.WrongPassword, refused.error)
        assertNotNull(admin.verify("anna", "set-by-admin"))
        assertNull(admin.verify("anna", "annas-new-password"))
    }
}
