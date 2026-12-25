package io.konektis.users

import io.konektis.ocpp.freshTestDb
import org.jetbrains.exposed.sql.Database

/** A UserService on its own database, with cheap hashing and no failure delay. */
fun testUserService(db: Database = freshTestDb(), failureDelayMs: Long = 0): UserService =
    UserService(db, PasswordHasher(iterations = 1), failureDelayMs).also { it.init() }
