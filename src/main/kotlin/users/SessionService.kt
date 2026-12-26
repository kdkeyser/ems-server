package io.konektis.users

import io.konektis.ocpp.db.dbQuery
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

/** How long a web login lasts after it was last used. */
val SESSION_LIFETIME = 30.days

/** Recording every single request would be a database write each; once an hour is precise enough. */
private val RENEW_AFTER = 1.hours

/** What the database knows of a web login: the hash of the token in the browser's cookie. Not the token, which signs in. */
@JvmInline
value class SessionHash(val hex: String)

/** [renewed]: last-use was just recorded, so the browser's cookie should be extended too. */
data class Session(val user: User, val hash: SessionHash, val renewed: Boolean)

/**
 * Web logins. The browser holds a random token; the database only its hash, so a copy of the database
 * can't be used to sign in. [UserService] deletes a user's sessions when their access ends.
 */
class SessionService(private val db: Database, private val now: () -> Long = System::currentTimeMillis) {
    private val random = SecureRandom()
    private val ended = EndListeners<SessionHash>()

    /** A token for a new session, or null if the user was removed or changed password since [user] was read. */
    suspend fun create(user: User): String? {
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
        val time = now()
        val created = dbQuery(db) {
            UserSessions.deleteWhere { lastUsedAt less (time - SESSION_LIFETIME.inWholeMilliseconds) }
            if (!isCurrentInTransaction(user)) return@dbQuery false
            UserSessions.insert {
                it[tokenHash] = hashOf(token).hex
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
                .where { UserSessions.tokenHash eq hash.hex }.singleOrNull() ?: return@dbQuery null
            val idle = time - row[UserSessions.lastUsedAt]
            if (idle > SESSION_LIFETIME.inWholeMilliseconds) return@dbQuery null
            val renew = idle > RENEW_AFTER.inWholeMilliseconds
            if (renew) UserSessions.update({ UserSessions.tokenHash eq hash.hex }) { it[lastUsedAt] = time }
            Session(toUser(row), hash, renew)
        }
    }

    suspend fun end(session: SessionHash) {
        dbQuery(db) { UserSessions.deleteWhere { tokenHash eq session.hex } }
        ended.end(session)
    }

    /**
     * Runs [callback] when this session is signed out. An ended account is reported by
     * [UserService.onAccessEnded] instead, and nothing reports a session that expires: for that, ask
     * [isLive] now and then. Register before the first [isLive]. [callback] must not block.
     */
    fun onEnded(session: SessionHash, callback: () -> Unit): AutoCloseable = ended.add(session, callback)

    /** False once the session was signed out, removed with its user, or not used for [SESSION_LIFETIME]. */
    suspend fun isLive(session: SessionHash): Boolean {
        val oldest = now() - SESSION_LIFETIME.inWholeMilliseconds
        return dbQuery(db) {
            !UserSessions.selectAll().where { (UserSessions.tokenHash eq session.hex) and (UserSessions.lastUsedAt greaterEq oldest) }.empty()
        }
    }

    fun hashOf(token: String): SessionHash =
        SessionHash(MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).toHexString())
}
