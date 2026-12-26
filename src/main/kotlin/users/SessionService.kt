package io.konektis.users

import io.konektis.ocpp.db.dbQuery
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.JoinType
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.less
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

/** How long a web login lasts after it was last used. */
val SESSION_LIFETIME = 30.days

/** Recording every single request would be a database write each; once an hour is precise enough. */
private val RENEW_AFTER = 1.hours

/** [renewed]: last-use was just recorded, so the browser's cookie should be extended too. */
data class Session(val user: User, val tokenHash: String, val renewed: Boolean)

/**
 * Web logins. The browser holds a random token; the database only its hash, so a copy of the database
 * can't be used to sign in. [UserService] deletes a user's sessions when their access ends.
 */
class SessionService(private val db: Database, private val now: () -> Long = System::currentTimeMillis) {
    private val random = SecureRandom()
    private val ended = EndListeners<String>()

    /** A token for a new session, or null if the user was removed or changed password since [user] was read. */
    suspend fun create(user: User): String? {
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
        val time = now()
        val created = dbQuery(db) {
            UserSessions.deleteWhere { lastUsedAt less (time - SESSION_LIFETIME.inWholeMilliseconds) }
            if (!isCurrentInTransaction(user)) return@dbQuery false
            UserSessions.insert {
                it[tokenHash] = hashOf(token)
                it[userId] = user.id
                it[createdAt] = time
                it[lastUsedAt] = time
            }
            true
        }
        return token.takeIf { created }
    }

    suspend fun use(token: String): Session? {
        val hash = hashOf(token)
        val time = now()
        return dbQuery(db) {
            val row = UserSessions.join(Users, JoinType.INNER, UserSessions.userId, Users.id).selectAll()
                .where { UserSessions.tokenHash eq hash }.singleOrNull() ?: return@dbQuery null
            val idle = time - row[UserSessions.lastUsedAt]
            if (idle > SESSION_LIFETIME.inWholeMilliseconds) return@dbQuery null
            val renew = idle > RENEW_AFTER.inWholeMilliseconds
            if (renew) UserSessions.update({ UserSessions.tokenHash eq hash }) { it[lastUsedAt] = time }
            Session(toUser(row), hash, renew)
        }
    }

    suspend fun end(tokenHash: String) {
        dbQuery(db) { UserSessions.deleteWhere { UserSessions.tokenHash eq tokenHash } }
        ended.end(tokenHash)
    }

    /**
     * Runs [callback] when this session is signed out. An ended account is reported by
     * [UserService.onAccessEnded] instead. Register before checking [exists]. [callback] must not block.
     */
    fun onEnded(tokenHash: String, callback: () -> Unit): AutoCloseable = ended.add(tokenHash, callback)

    suspend fun exists(tokenHash: String): Boolean =
        dbQuery(db) { !UserSessions.selectAll().where { UserSessions.tokenHash eq tokenHash }.empty() }

    fun hashOf(token: String): String =
        MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).toHexString()
}
