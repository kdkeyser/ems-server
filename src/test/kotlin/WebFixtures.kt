package io.konektis

import java.io.File
import kotlin.test.assertEquals

/** One answer of the server, as JSON, and the type the web app reads it as. */
class WebFixture(val name: String, val type: String, val json: String)

/**
 * Keeps a TypeScript file in the web app's tests equal to what the server sends today. Those tests answer with it
 * instead of with something made up, and `tsc` checks it against the types of the web app (`satisfies`), so a field
 * that changes here fails there. [imports] are the lines that import those types.
 *
 * After a change, run the test with UPDATE_FIXTURES=1 to rewrite the file, then run the web app's tests.
 */
fun assertWebFixtures(path: String, writtenBy: String, imports: List<String>, fixtures: List<WebFixture>) {
    val text = buildString {
        appendLine("// What the server sends, written by $writtenBy: don't edit. UPDATE_FIXTURES=1 on that test renews it.")
        imports.forEach(::appendLine)
        for (fixture in fixtures) appendLine("\nexport const ${fixture.name} = ${fixture.json} satisfies Wire<${fixture.type}>;")
    }
    val file = File(path)
    if (System.getenv("UPDATE_FIXTURES") == "1") file.writeText(text)
    assertEquals(text, if (file.exists()) file.readText() else "", "$path is not what the server sends now; see assertWebFixtures")
}
