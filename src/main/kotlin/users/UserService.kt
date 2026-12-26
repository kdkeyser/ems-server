package io.konektis.users

import io.klogging.Klogging
import io.konektis.ocpp.db.dbQuery
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.text.Normalizer
import java.util.Locale

const val MIN_PASSWORD_LENGTH = 8
private const val MAX_PASSWORD_LENGTH = 1024
private const val MAX_USERNAME_LENGTH = 64

data class User(
    val id: Int,
    val username: String,
    val role: Role,
    val createdAt: Long,
    val credentialVersion: Int,
)

/** [explanation] is for the command line; the web app has its own texts. */
enum class UserError(val explanation: String) {
    InvalidUsername("invalid username (1 to $MAX_USERNAME_LENGTH characters)"),
    PasswordTooShort("password too short (at least $MIN_PASSWORD_LENGTH characters)"),
    PasswordTooLong("password too long"),
    UsernameTaken("username taken"),
    WrongPassword("wrong password"),
    CannotRemoveSelf("you can't remove yourself"),
    LastAdmin("the last admin can't be removed"),
    NotFound("user not found"),
    TooBusy("too many passwords are being checked, try again in a moment"),
}

class UserException(val error: UserError) : Exception(error.explanation)

/**
 * The accounts that may use the EMS. Owns every change to them, so the rules (unique names, always at
 * least one admin) are checked and applied in one place, one change at a time.
 */
class UserService(
    private val db: Database,
    private val hasher: PasswordHasher = PasswordHasher(),
    private val failureDelayMs: Long = 1_000,
) : Klogging {
    private val changes = Mutex()
    private val accessEnded = EndListeners<Int>()

    fun init() = transaction(db) { SchemaUtils.create(Users, UserSessions) }

    suspend fun isEmpty(): Boolean = dbQuery(db) { Users.selectAll().empty() }

    suspend fun list(): List<User> = dbQuery(db) { Users.selectAll().orderBy(Users.usernameKey).map(::toUser) }

    suspend fun find(username: String): User? =
        dbQuery(db) { Users.selectAll().where { Users.usernameKey eq keyOf(username) }.singleOrNull()?.let(::toUser) }

    /**
     * The user these credentials belong to, or null after a delay that slows down guessing.
     * Throws [UserError.TooBusy] when too many passwords are being checked: that says nothing about these.
     */
    suspend fun verify(username: String, password: String): User? {
        val row = dbQuery(db) { Users.selectAll().where { Users.usernameKey eq keyOf(username) }.singleOrNull() }
        val matches = password.length <= MAX_PASSWORD_LENGTH &&
            hasher.verify(password, row?.get(Users.passwordHash) ?: hasher.unknownUserHash)
        if (row != null && matches) return toUser(row)
        logger.warn("Failed login")
        delay(failureDelayMs)
        return null
    }

    /** False once the user was removed or their password changed after [user] was read. */
    suspend fun isCurrent(user: User): Boolean = dbQuery(db) { isCurrentInTransaction(user) }

    suspend fun add(username: String, password: String, role: Role): User {
        checkPassword(password)
        return insert(username, password, role)
    }

    /**
     * Seeds the first admin from the config file, only when there are no users at all. The password
     * is taken as is: a short one that worked before must keep working.
     */
    suspend fun ensureFirstAdmin(username: String, password: String): Boolean {
        if (!isEmpty()) return false
        insert(username, password, Role.ADMIN)
        return true
    }

    suspend fun remove(actorId: Int, id: Int) {
        if (actorId == id) throw UserException(UserError.CannotRemoveSelf)
        val removed = changes.withLock {
            dbQuery(db) {
                val user = findById(id) ?: throw UserException(UserError.NotFound)
                val otherAdmins = Users.selectAll().where { Users.role eq Role.ADMIN }.count { it[Users.id] != id }
                if (user.role == Role.ADMIN && otherAdmins == 0) throw UserException(UserError.LastAdmin)
                UserSessions.deleteWhere { userId eq id }
                Users.deleteWhere { Users.id eq id }
                user
            }
        }
        logger.info("User ${removed.username} removed by user id $actorId")
        endAccess(id)
    }

    /** Ends all of the user's access, except the web session [keepSession]. */
    suspend fun setPassword(id: Int, password: String, keepSession: SessionHash? = null) = replacePassword(id, password, keepSession)

    /** Only when the password is still the one of [basedOn], if given. */
    private suspend fun replacePassword(id: Int, password: String, keepSession: SessionHash?, basedOn: User? = null) {
        checkPassword(password)
        val hash = hasher.hash(password)
        changes.withLock {
            dbQuery(db) {
                val user = findById(id) ?: throw UserException(UserError.NotFound)
                if (basedOn != null && !isCurrentInTransaction(basedOn)) throw UserException(UserError.WrongPassword)
                Users.update({ Users.id eq id }) {
                    it[passwordHash] = hash
                    it[credentialVersion] = user.credentialVersion + 1
                }
                UserSessions.deleteWhere { (userId eq id) and (tokenHash neq (keepSession?.hex ?: "")) }
            }
        }
        logger.info("Password changed for user id $id")
        endAccess(id)
    }

    suspend fun changeOwnPassword(id: Int, current: String, new: String, keepSession: SessionHash? = null) {
        val user = dbQuery(db) { findById(id) } ?: throw UserException(UserError.NotFound)
        val verified = verify(user.username, current) ?: throw UserException(UserError.WrongPassword)
        replacePassword(id, new, keepSession, basedOn = verified)
    }

    /**
     * Runs [callback] when the user is removed or their password changes. Register before checking
     * [isCurrent]: that order leaves no gap in which a change goes unnoticed. [callback] must not block.
     */
    fun onAccessEnded(userId: Int, callback: () -> Unit): AutoCloseable = accessEnded.add(userId, callback)

    private fun endAccess(userId: Int) = accessEnded.end(userId)

    private suspend fun insert(username: String, password: String, role: Role): User {
        val name = Normalizer.normalize(username.trim(), Normalizer.Form.NFC)
        if (name.isEmpty() || name.length > MAX_USERNAME_LENGTH || name.any { it.isISOControl() })
            throw UserException(UserError.InvalidUsername)
        val hash = hasher.hash(password)
        val user = changes.withLock {
            dbQuery(db) {
                val key = keyOf(name)
                if (!Users.selectAll().where { Users.usernameKey eq key }.empty())
                    throw UserException(UserError.UsernameTaken)
                val created = System.currentTimeMillis()
                val row = Users.insert {
                    it[Users.username] = name
                    it[usernameKey] = key
                    it[passwordHash] = hash
                    it[Users.role] = role
                    it[createdAt] = created
                }
                User(row[Users.id], name, role, created, row[Users.credentialVersion])
            }
        }
        logger.info("User ${user.username} added as ${role.name}")
        return user
    }

    private fun checkPassword(password: String) {
        if (password.length < MIN_PASSWORD_LENGTH) throw UserException(UserError.PasswordTooShort)
        if (password.length > MAX_PASSWORD_LENGTH) throw UserException(UserError.PasswordTooLong)
    }
}

internal fun isCurrentInTransaction(user: User): Boolean =
    !Users.selectAll().where { (Users.id eq user.id) and (Users.credentialVersion eq user.credentialVersion) }.empty()

internal fun toUser(row: ResultRow) = User(
    row[Users.id], row[Users.username], row[Users.role], row[Users.createdAt], row[Users.credentialVersion],
)

private fun findById(id: Int): User? = Users.selectAll().where { Users.id eq id }.singleOrNull()?.let(::toUser)

private fun keyOf(username: String): String =
    Normalizer.normalize(username.trim(), Normalizer.Form.NFC).lowercase(Locale.ROOT)
