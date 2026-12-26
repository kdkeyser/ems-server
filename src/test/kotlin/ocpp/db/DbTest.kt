package io.konektis.ocpp.db

import io.konektis.db.dbQuery
import io.konektis.db.openDatabase

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.io.File
import kotlin.test.*

class DbTest {
    private object Counter : Table("counter") { val value = integer("value") }

    /** Reading first and writing after is what two transactions can't do at once, however long they wait. */
    @Test fun `simultaneous changes wait for each other instead of failing`() = runBlocking {
        val db = openDatabase(File.createTempFile("db-test-", ".db").apply { deleteOnExit() }.absolutePath)
        transaction(db) { SchemaUtils.create(Counter); Counter.insert { it[value] = 0 } }
        List(16) {
            async(Dispatchers.IO) {
                repeat(10) {
                    dbQuery(db) {
                        val now = Counter.selectAll().single()[Counter.value]
                        Thread.sleep(1)
                        Counter.update { it[value] = now + 1 }
                    }
                }
            }
        }.awaitAll()
        assertEquals(160, dbQuery(db) { Counter.selectAll().single()[Counter.value] })
    }
}
