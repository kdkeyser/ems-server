package io.konektis.dashboards

import io.konektis.addressesWithoutSignIn
import io.konektis.config.ClickHouseConfig
import io.konektis.ocpp.freshTestDb
import io.konektis.users.TestAccounts
import io.konektis.users.testSecurity
import io.ktor.server.routing.RoutingNode
import io.ktor.server.routing.getAllRoutes
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The dashboards' part of OpenRoutesTest, which may not know this feature. */
class DashboardRoutesTest {
    @Test fun `every dashboard route needs a sign-in`() = testApplication {
        lateinit var routes: List<RoutingNode>
        application {
            val db = freshTestDb()
            testSecurity(TestAccounts(db))
            configureDashboards(db, ClickHouseConfig())
            routes = routing {}.getAllRoutes()
        }
        startApplication()
        assertTrue(routes.size > 3, "$routes")
        assertEquals(emptySet(), routes.addressesWithoutSignIn())
    }
}
