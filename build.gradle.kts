import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.ktor)
    alias(libs.plugins.kotlin.plugin.serialization)
    alias(libs.plugins.shadow)
    alias(libs.plugins.ksp)
}

group = "io.konektis"
version = "0.0.1"

// The Java version of the images in Dockerfile and Dockerfile.package. Set for Java and Kotlin both, so that
// the build also works, with the same result, on a newer JDK.
java {
    sourceCompatibility = JavaVersion.VERSION_25
    targetCompatibility = JavaVersion.VERSION_25
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_25
    }
}

application {
    mainClass = "io.konektis.ApplicationKt"
}

tasks {
    shadowJar {
        mergeServiceFiles()
        // SQLite is a native library; Java warns about loading one unless it is allowed.
        manifest { attributes("Enable-Native-Access" to "ALL-UNNAMED") }
    }
}

// ---- Web app ----
// web/ (TypeScript + MUI) is compiled to static files and packed into the jar. Node is needed only
// here, at build time. -PwebDist=<dir> uses an already compiled copy instead (see Dockerfile).
val webInstall = tasks.register<Exec>("webInstall") {
    workingDir = file("web")
    commandLine("npm", "ci", "--no-audit", "--no-fund")
    inputs.files("web/package.json", "web/package-lock.json")
    outputs.file("web/node_modules/.package-lock.json")
}

fun Exec.fromWebSources() {
    dependsOn(webInstall)
    workingDir = file("web")
    inputs.dir("web/src")
    inputs.files("web/index.html", "web/package-lock.json", "web/package.json", "web/tsconfig.json", "web/vite.config.ts")
}

val webBuild = tasks.register<Exec>("webBuild") {
    fromWebSources()
    commandLine("npm", "run", "build")
    outputs.dir("web/dist")
}

val webTest = tasks.register<Exec>("webTest") {
    group = "verification"
    description = "Runs the web app's tests."
    fromWebSources()
    commandLine("npm", "test")
    outputs.upToDateWhen { true }
}

val webDist = providers.gradleProperty("webDist").orNull

tasks.processResources {
    if (webDist != null) from(webDist) { into("web") } else from(webBuild) { into("web") }
}

tasks.check {
    if (webDist == null) dependsOn(webTest)
}

dependencies {
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.ktor.server.auth)
    implementation(libs.ktor.server.websockets)
    implementation(libs.exposed.core)
    implementation(libs.exposed.jdbc)
    implementation(libs.sqlite.jdbc)
    implementation(libs.ktor.server.call.logging)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.cio)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.modbus.tcp)
    implementation(libs.hivemq.mqtt.client)
    implementation(libs.endian)
    implementation(libs.hoplite.core)
    implementation(libs.hoplite.yaml)
    implementation(libs.klogging.sl4j)
    testImplementation(libs.kaml)
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.ktor.client.websockets)
    testImplementation(libs.testcontainers)
    implementation(libs.kotlin.inject.runtime)
    ksp(libs.kotlin.inject.compiler)
}

configurations.all {
    exclude("ch.qos.logback")
}

tasks.withType<Test> {
    // Compared with the server by WireNamesTest and ConfigSchemaTest.
    inputs.files("web/src/wire.ts", "web/src/test/schema.json", fileTree("android/app/src/main/kotlin/io/konektis/ems/data/model"))
    // Fixtures that tests here compare with what the server sends: for the phone app (wire/) and the web app.
    inputs.files(fileTree("wire"), "web/src/test/historyWire.ts", "web/src/dashboards/test/wire.ts", fileTree("deploy/grafana"), "deploy/clickhouse-init.sql", fileTree("deploy/clickhouse"))
    // REQUIRE_DOCKER=1 makes the SQL tests fail instead of skip when no container can be started.
    inputs.property("requireDocker", System.getenv("REQUIRE_DOCKER") ?: "")
    inputs.property("updateFixtures", System.getenv("UPDATE_FIXTURES") ?: "")
    // MockK/ByteBuddy must self-attach to instrument final classes on JDK 21+; allow it explicitly.
    jvmArgs("-XX:+EnableDynamicAgentLoading", "-Dnet.bytebuddy.experimental=true")
}
