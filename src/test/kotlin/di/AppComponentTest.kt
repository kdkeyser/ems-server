package io.konektis.di

import io.konektis.config.ConfigService
import io.konektis.config.ConfigStore
import io.konektis.config.loadConfig
import io.konektis.ocpp.db.openDatabase
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertSame

class AppComponentTest {
    /** A second connection to the same file would have its own locks: all of the server shares one. */
    @Test fun `the component uses the database it is given, and opens none of its own`() {
        val database = openDatabase(Files.createTempFile("ems", ".db").toString())
        val config = loadConfig("/config.yaml", filePath = null)
        val component = AppComponent::class.create(config, ConfigService(config, ConfigStore(database)), database)
        assertSame(database, component.database)
    }
}
