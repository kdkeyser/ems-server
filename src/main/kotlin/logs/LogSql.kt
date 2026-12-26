package io.konektis.logs

import io.konektis.history.HistoryQueryException
import io.konektis.history.longField
import io.konektis.history.parseRows
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

const val KEEP_LOG_DAYS = 30

/** The lines of at least [level]. [from] is included, [until] is not; both as [LogLine.at]. [search] is any text in the message or error. */
data class LogQuery(
    val level: LogLevel, val from: Long? = null, val until: Long? = null, val part: String? = null, val search: String? = null,
)

/** Made by the server and not by deploy/clickhouse-init.sql, which only runs in a new database. A part per day, so that old days go as a whole. */
internal fun createTableSql(database: String) = """
    CREATE TABLE IF NOT EXISTS $database.logs (
        time    DateTime64(6, 'UTC'),
        level   LowCardinality(String),
        part    LowCardinality(String),
        message String,
        details String
    ) ENGINE = MergeTree() PARTITION BY toDate(time) ORDER BY time
    TTL toDateTime(time) + INTERVAL $KEEP_LOG_DAYS DAY DELETE SETTINGS ttl_only_drop_parts = 1
""".trimIndent()

private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSSSSS").withZone(ZoneOffset.UTC)

internal fun instant(at: Long): Instant = Instant.ofEpochSecond(at / 1_000_000, at % 1_000_000 * 1_000)

@Serializable private data class Row(val time: String, val level: LogLevel, val part: String, val message: String, val details: String)

/** The values are JSON behind the statement, so nothing in them can become SQL. */
internal fun insertSql(database: String, lines: List<LogLine>) = lines.joinToString("\n", "INSERT INTO $database.logs FORMAT JSONEachRow\n") {
    Json.encodeToString(Row(TIME.format(instant(it.at)), it.level, it.part, it.message, it.details.orEmpty()))
}

/** With [LogQuery.part] and [LogQuery.search] as parameters: see [parameters]. A line that was sent twice counts once. */
internal fun selectSql(database: String, query: LogQuery, limit: Int): String {
    val conditions = listOfNotNull(
        "level IN (${LogLevel.entries.filter { it >= query.level }.joinToString(",") { "'$it'" }})",
        query.from?.let { "time >= fromUnixTimestamp64Micro(toInt64($it))" },
        query.until?.let { "time < fromUnixTimestamp64Micro(toInt64($it))" },
        query.part?.let { "part = {part:String}" },
        query.search?.let {
            "(positionCaseInsensitiveUTF8(message, {search:String}) > 0 OR positionCaseInsensitiveUTF8(details, {search:String}) > 0)"
        },
    )
    return "SELECT toUnixTimestamp64Micro(time) AS at, level, part, message, details FROM $database.logs " +
        "WHERE ${conditions.joinToString(" AND ")} ORDER BY time DESC LIMIT 1 BY time LIMIT $limit FORMAT JSONEachRow"
}

internal fun parameters(query: LogQuery): Map<String, String> = buildMap {
    query.part?.let { put("param_part", escaped(it)) }
    query.search?.let { put("param_search", escaped(it)) }
}

/** ClickHouse reads a parameter as a field of a tab-separated file. */
private fun escaped(text: String) = text.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r")

private fun JsonObject.text(name: String): String =
    this[name]?.jsonPrimitive?.contentOrNull ?: throw HistoryQueryException("ClickHouse sent a line without '$name'")

internal fun parseLines(body: String): List<LogLine> = parseRows(body) {
    LogLine(longField(it, "at"), LogLevel.valueOf(it.text("level")), it.text("part"), it.text("message"), it.text("details").ifEmpty { null })
}

internal fun parseParts(body: String): List<String> = parseRows(body) { it.text("part") }
