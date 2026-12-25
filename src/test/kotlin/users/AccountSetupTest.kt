package io.konektis.users

import io.konektis.config.WebSocketConfig
import io.konektis.ocpp.freshTestDb
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import kotlin.test.*

class AccountSetupTest {
    private val db = freshTestDb()
    private val users = testUserService(db)
    private val output = mutableListOf<String>()

    private fun reset(vararg args: String, answers: List<String> = emptyList()): Int = runBlocking {
        val queue = ArrayDeque(answers)
        resetPasswordCommand(args.toList(), users, { queue.removeFirstOrNull() }, output::add)
    }

    @Test fun `the first start makes the config login an admin, even with a short password`() = runBlocking {
        assertEquals(emptyList(), prepareAccounts(users, WebSocketConfig("koen", "s3cret"), deployed = true))
        assertEquals(Role.ADMIN, users.verify("koen", "s3cret")?.role)
    }

    @Test fun `later starts ignore the config login`() = runBlocking {
        prepareAccounts(users, WebSocketConfig("koen", "s3cret"), deployed = true)
        assertEquals(emptyList(), prepareAccounts(users, WebSocketConfig("koen", "changed-in-yaml"), deployed = true))
        assertEquals(emptyList(), prepareAccounts(users, WebSocketConfig("other", "password"), deployed = true))
        assertEquals(listOf("koen"), users.list().map { it.username })
        assertNotNull(users.verify("koen", "s3cret"))
        Unit
    }

    @Test fun `a deployed server refuses to seed a default or blank login`() = runBlocking {
        for (bad in listOf(WebSocketConfig("user", "password"), WebSocketConfig("koen", " "), WebSocketConfig(" ", "s3cret-long")))
            assertTrue(prepareAccounts(users, bad, deployed = true).isNotEmpty(), "$bad accepted")
        assertTrue(users.isEmpty())
    }

    @Test fun `local development still gets the bundled login`() = runBlocking {
        assertEquals(emptyList(), prepareAccounts(users, WebSocketConfig("user", "password"), deployed = false))
        assertNotNull(users.verify("user", "password"))
        Unit
    }

    @Test fun `reset sets the password and ends that user's sessions`() = runBlocking {
        val koen = users.add("Koen", "password1", Role.ADMIN)
        transaction(db) {
            UserSessions.insert { it[tokenHash] = "t"; it[userId] = koen.id; it[createdAt] = 0; it[lastUsedAt] = 0 }
        }
        assertEquals(0, reset("koen", answers = listOf("new password", "new password")))
        assertNotNull(users.verify("koen", "new password"))
        assertTrue(transaction(db) { UserSessions.selectAll().empty() })
    }

    @Test fun `reset changes nothing when it cannot finish`() = runBlocking {
        users.add("koen", "password1", Role.ADMIN)
        assertEquals(1, reset("nobody", answers = listOf("password2", "password2")))
        assertEquals(1, reset("koen", answers = listOf("password2", "different")))
        assertEquals(1, reset("koen", answers = listOf("short", "short")))
        assertEquals(1, reset("koen"))
        assertEquals(2, reset())
        assertEquals(2, reset("koen", "a-password-as-argument"))
        assertNotNull(users.verify("koen", "password1"))
        assertFalse(output.any { "password2" in it || "a-password-as-argument" in it })
    }
}
