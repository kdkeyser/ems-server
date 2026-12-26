package io.konektis.users

import org.jetbrains.exposed.v1.core.Table

/** Not "users": older databases still hold an unrelated table of that name from the Ktor template. */
object Users : Table("ems_users") {
    /** AUTOINCREMENT: SQLite never hands out a removed user's id again. */
    val id = integer("id").autoIncrement()
    val username = varchar("username", 64)
    /** Case-folded username; what uniqueness and login compare. */
    val usernameKey = varchar("username_key", 128).uniqueIndex()
    val passwordHash = varchar("password_hash", 256)
    val role = enumerationByName<Role>("role", 16)
    /** Bumped on every password change, so a login that raced one can be detected. */
    val credentialVersion = integer("credential_version").default(1)
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(id)
}

object UserSessions : Table("ems_user_sessions") {
    val tokenHash = varchar("token_hash", 64)
    val userId = integer("user_id").index()
    val createdAt = long("created_at")
    val lastUsedAt = long("last_used_at")
    override val primaryKey = PrimaryKey(tokenHash)
}
