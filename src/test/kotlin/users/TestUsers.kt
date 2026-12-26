package io.konektis.users

import io.konektis.ocpp.freshTestDb
import io.konektis.configureSecurity
import io.ktor.server.application.Application
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.jdbc.Database

/** A UserService on its own database, with cheap hashing and no failure delay. */
fun testUserService(db: Database = freshTestDb(), failureDelayMs: Long = 0): UserService =
    UserService(db, PasswordHasher(iterations = 1), failureDelayMs).also { it.init() }

/** The accounts most route tests need: admin `admin`/`secret` and normal user `family`/`family-pw`. */
class TestAccounts(db: Database = freshTestDb(), now: () -> Long = System::currentTimeMillis) {
    val users = testUserService(db)
    val sessions = SessionService(db, now)
    val admin = runBlocking { users.ensureFirstAdmin("admin", "secret"); users.find("admin")!! }
    val family = runBlocking { users.add("family", "family-pw", Role.USER) }
}

fun Application.testSecurity(accounts: TestAccounts = TestAccounts()) = configureSecurity(accounts.users, accounts.sessions)
