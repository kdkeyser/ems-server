package io.konektis.dashboards

import io.konektis.ocpp.db.dbQuery
import io.konektis.users.Users
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.notInSubQuery
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.jdbc.andWhere
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update

object Dashboards : Table("ems_dashboards") {
    val id = integer("id").autoIncrement()
    val ownerId = integer("owner_id").index()
    val name = varchar("name", 80)
    val shared = bool("shared")
    val version = integer("version")
    /** The period and charts, as JSON. */
    val content = text("content")
    override val primaryKey = PrimaryKey(id)
}

@Serializable
data class DashboardSummary(val id: Int, val name: String, val owner: String, val mine: Boolean, val shared: Boolean)

@Serializable
data class Dashboard(
    val id: Int, val version: Int, val owner: String, val mine: Boolean,
    val name: String, val shared: Boolean, val period: Period, val charts: List<Chart>,
)

@Serializable private data class Content(val period: Period, val charts: List<Chart>)

/** Everyone's dashboards. [viewer] is a user id; a dashboard they may not see doesn't exist for them. */
class DashboardStore(private val db: Database) {
    /** Also clears up after removed users, whose dashboards nobody sees any more. */
    fun init() = transaction(db) {
        SchemaUtils.create(Dashboards)
        Dashboards.deleteWhere { ownerId notInSubQuery Users.select(Users.id) }
        Unit
    }

    suspend fun count(): Long = dbQuery(db) { Dashboards.selectAll().count() }

    /** The viewer's own first. */
    suspend fun list(viewer: Int): List<DashboardSummary> = dbQuery(db) {
        visibleTo(viewer).map { row ->
            DashboardSummary(row[Dashboards.id], row[Dashboards.name], row[Users.username], row[Dashboards.ownerId] == viewer, row[Dashboards.shared])
        }.sortedWith(compareBy({ !it.mine }, { it.name.lowercase() }, { it.id }))
    }

    suspend fun get(viewer: Int, id: Int): Dashboard = dbQuery(db) { find(viewer, id).toDashboard(viewer) }

    suspend fun add(owner: Int, body: DashboardBody): Dashboard {
        body.check()
        return dbQuery(db) {
            if (Dashboards.selectAll().where { Dashboards.ownerId eq owner }.count() >= MAX_DASHBOARDS)
                throw DashboardException(DashboardError.too_many_dashboards)
            val id = Dashboards.insert {
                it[ownerId] = owner
                it[name] = body.name.trim()
                it[shared] = body.shared
                it[version] = 1
                it[content] = body.content()
            }[Dashboards.id]
            find(owner, id).toDashboard(owner)
        }
    }

    /** Refused unless [basedOn] is still the current version, so that nobody undoes a change they haven't seen. */
    suspend fun replace(viewer: Int, id: Int, basedOn: Int, body: DashboardBody): Dashboard {
        body.check()
        return dbQuery(db) {
            findOwn(viewer, id)
            val updated = Dashboards.update({ (Dashboards.id eq id) and (Dashboards.version eq basedOn) }) {
                it[name] = body.name.trim()
                it[shared] = body.shared
                it[version] = basedOn + 1
                it[content] = body.content()
            }
            if (updated == 0) throw DashboardException(DashboardError.dashboard_changed)
            find(viewer, id).toDashboard(viewer)
        }
    }

    suspend fun remove(viewer: Int, id: Int) = dbQuery(db) {
        findOwn(viewer, id)
        Dashboards.deleteWhere { Dashboards.id eq id }
        Unit
    }

    /** The join leaves out those of removed users. */
    private fun visibleTo(viewer: Int) = Dashboards.join(Users, JoinType.INNER, Dashboards.ownerId, Users.id)
        .selectAll().where { (Dashboards.ownerId eq viewer) or (Dashboards.shared eq true) }

    private fun find(viewer: Int, id: Int): ResultRow = visibleTo(viewer).andWhere { Dashboards.id eq id }.singleOrNull()
        ?: throw DashboardException(DashboardError.dashboard_not_found)

    private fun findOwn(viewer: Int, id: Int) {
        if (find(viewer, id)[Dashboards.ownerId] != viewer) throw DashboardException(DashboardError.not_yours)
    }

    private fun DashboardBody.content() = Json.encodeToString(Content(period, charts))

    private fun ResultRow.toDashboard(viewer: Int): Dashboard {
        val saved = try {
            Json.decodeFromString<Content>(this[Dashboards.content])
        } catch (_: IllegalArgumentException) { // written by a newer version
            throw DashboardException(DashboardError.unreadable)
        }
        return Dashboard(
            this[Dashboards.id], this[Dashboards.version], this[Users.username], this[Dashboards.ownerId] == viewer,
            this[Dashboards.name], this[Dashboards.shared], saved.period, saved.charts,
        )
    }
}
