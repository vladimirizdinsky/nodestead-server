package io.github.vladimirizdinsky.nodestead.server

import io.github.vladimirizdinsky.nodestead.device.DeviceRegistry
import io.github.vladimirizdinsky.nodestead.device.fake.FakeDeviceDriver
import io.github.vladimirizdinsky.nodestead.server.status.API_VERSION
import io.github.vladimirizdinsky.nodestead.server.status.StatusResponse
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import org.yaml.snakeyaml.Yaml
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StatusRouteTest {
    private val config = ServerConfig(
        minAppVersion = "0.1.0",
        latestAppVersion = "0.2.0",
        maintenance = ServerConfig.MaintenanceConfig(active = false, message = null, until = null),
    )

    private fun ApplicationTestBuilder.setUp(config: ServerConfig) {
        application { nodesteadModule(config, DeviceRegistry(listOf(FakeDeviceDriver()))) }
    }

    private fun ApplicationTestBuilder.jsonClient() = createClient {
        install(ContentNegotiation) { json() }
    }

    @Test
    fun statusReturnsVersions() = testApplication {
        setUp(config)
        val response = jsonClient().get("/api/status")

        assertEquals(HttpStatusCode.OK, response.status)
        val body = response.body<StatusResponse>()
        assertEquals(API_VERSION, body.apiVersion)
        assertEquals("0.1.0", body.minAppVersion)
        assertEquals("0.2.0", body.latestAppVersion)
        assertFalse(body.maintenance.active)
    }

    @Test
    fun statusReportsMaintenance() = testApplication {
        setUp(config.copy(maintenance = ServerConfig.MaintenanceConfig(true, "Updating", null)))
        val body = jsonClient().get("/api/status").body<StatusResponse>()

        assertTrue(body.maintenance.active)
        assertEquals("Updating", body.maintenance.message)
    }

    @Test
    fun apiVersionMatchesOpenApiContract() {
        assertEquals(loadSpec().child("info")["version"], API_VERSION)
    }

    @Test
    fun contractDefinesMaintenanceResponseForStatus() {
        val spec = loadSpec()
        val responses = spec.child("paths").child("/api/status").child("get").child("responses")
        assertEquals("#/components/responses/Maintenance", responses.child("503")["\$ref"])

        val maintenance = spec.child("components").child("responses").child("Maintenance")
        val schema = maintenance.child("content").child("application/json").child("schema")
        assertEquals("#/components/schemas/MaintenanceStatus", schema["\$ref"])
        assertTrue(maintenance.child("headers").containsKey("Retry-After"))

        val maintenanceStatus = spec.child("components").child("schemas").child("MaintenanceStatus")
        assertEquals(listOf("maintenance"), maintenanceStatus["required"])
        assertEquals(
            "#/components/schemas/Maintenance",
            maintenanceStatus.child("properties").child("maintenance")["\$ref"],
        )
    }

    private fun loadSpec(): Map<String, Any> {
        val stream = checkNotNull(javaClass.classLoader.getResourceAsStream("openapi.yaml"))
        return stream.use { Yaml().load(it) }
    }

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any>.child(key: String): Map<String, Any> =
        checkNotNull(this[key]) { "missing key '$key'" } as Map<String, Any>
}
