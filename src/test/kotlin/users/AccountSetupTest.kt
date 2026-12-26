package io.konektis.users

import io.konektis.config.WebSocketConfig
import io.konektis.ocpp.freshTestDb
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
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

    // Releases before June 2026 created this table from the Ktor project template; it is still in live databases.
    @Test fun `upgrades a database that still has the template's users table`() = runBlocking {
        val old = freshTestDb()
        transaction(old) {
            exec("CREATE TABLE Users (id INTEGER PRIMARY KEY AUTOINCREMENT, name VARCHAR(50) NOT NULL, age INT NOT NULL, password VARCHAR(255) NOT NULL)")
            exec("INSERT INTO Users (name, age, password) VALUES ('template', 1, 'x')")
        }
        val upgraded = testUserService(old)
        assertEquals(emptyList(), prepareAccounts(upgraded, WebSocketConfig("koen", "s3cret"), deployed = true))
        assertEquals(listOf("koen"), upgraded.list().map { it.username })
        assertNotNull(upgraded.verify("koen", "s3cret"))
        assertEquals("template", transaction(old) { exec("SELECT name FROM Users") { it.next(); it.getString(1) } })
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

    @Test fun `a first username that can't be used is explained instead of crashing`() = runBlocking {
        val problem = prepareAccounts(users, WebSocketConfig("k".repeat(65), "s3cret-long"), deployed = true).single()
        assertContains(problem, "websocket.username")
        assertContains(problem, "64")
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
