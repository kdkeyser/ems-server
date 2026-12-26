package io.konektis.dashboards

import java.io.File
import kotlin.test.*

class IsolationTest {
    @Test fun `only Application knows this feature, so that it can be removed`() {
        val files = listOf("src/main/kotlin", "src/test/kotlin").flatMap { File(it).walk().filter { f -> f.extension == "kt" } }
            .filterNot { it.parentFile.name == "dashboards" }
        assertTrue(files.size > 50)
        assertEquals(listOf("src/main/kotlin/Application.kt"), files.filter { "io.konektis.dashboards" in it.readText() }.map { it.path })
    }
}
