package ru.serggrad.platform.publishing

import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.server.testing.testApplication
import io.ktor.utils.io.ByteReadChannel
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.io.TempDir
import ru.serggrad.platform.api.ActivatePublicationRequest
import ru.serggrad.platform.api.ApiError
import ru.serggrad.platform.api.DeploymentVersion
import ru.serggrad.platform.api.Publication
import ru.serggrad.platform.module
import ru.serggrad.platform.signedInClient
import ru.serggrad.platform.testAuth
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.test.*

class VersionRoutesTest {
    @TempDir lateinit var root: Path

    @Test
    fun `history rollback and repeated activation preserve versions and restore website`() {
        val fixture = Fixture(root)
        testApplication {
            val signedIn = signedInClient()
            application { module(fixture.projects, fixture.service, testAuth()) }
            assertEquals("[]", signedIn.get("/api/projects/${fixture.id}/deployments").bodyAsText())
            val first = fixture.service.publish(fixture.id, ByteReadChannel(zipBytes("index.html" to "Version A")))
            val second = fixture.service.publish(fixture.id, ByteReadChannel(zipBytes("index.html" to "Version B")))
            val path = "/api/projects/${fixture.id}"
            val before = Json.decodeFromString<List<DeploymentVersion>>(signedIn.get("$path/deployments").bodyAsText())
            assertEquals(listOf(second.deployment.id, first.deployment.id), before.map { it.id })
            assertEquals(listOf(true, false), before.map { it.isActive })

            repeat(2) {
                val response = signedIn.put("$path/publication") {
                    contentType(ContentType.Application.Json)
                    setBody(Json.encodeToString(ActivatePublicationRequest(first.deployment.id)))
                }
                assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
                assertEquals(first, Json.decodeFromString<Publication>(response.bodyAsText()))
            }
            val after = Json.decodeFromString<List<DeploymentVersion>>(signedIn.get("$path/deployments").bodyAsText())
            assertEquals(before.map { it.id }, after.map { it.id })
            assertEquals(before.map { it.createdAt }, after.map { it.createdAt })
            assertEquals(listOf(false, true), after.map { it.isActive })
            assertEquals(first, Json.decodeFromString<Publication>(signedIn.get("$path/publication").bodyAsText()))
        }
        testApplication {
            application { siteModule(fixture.service) }
            assertEquals("Version A", client.get("/sites/${fixture.id}/").bodyAsText())
        }
    }

    @Test
    fun `foreign unknown and invalid versions never change active publication`() = testApplication {
        val signedIn = signedInClient()
        val fixture = Fixture(root)
        application { module(fixture.projects, fixture.service, testAuth()) }
        val current = fixture.service.publish(fixture.id, ByteReadChannel(zipBytes("index.html" to "current")))
        val foreign = current.deployment.copy(id = UUID.randomUUID().toString(), projectId = UUID.randomUUID().toString())
        fixture.deployments.publish(foreign)
        for (id in listOf(foreign.id, UUID.randomUUID().toString())) {
            val response = signedIn.put("/api/projects/${fixture.id}/publication") {
                contentType(ContentType.Application.Json)
                setBody(Json.encodeToString(ActivatePublicationRequest(id)))
            }
            assertEquals(HttpStatusCode.NotFound, response.status)
            assertEquals("DEPLOYMENT_NOT_FOUND", Json.decodeFromString<ApiError>(response.bodyAsText()).code)
        }
        val invalid = signedIn.put("/api/projects/${fixture.id}/publication") {
            contentType(ContentType.Application.Json)
            setBody("{\"deploymentId\":\"invalid\"}")
        }
        assertEquals(HttpStatusCode.BadRequest, invalid.status)
        assertEquals("INVALID_DEPLOYMENT_ID", Json.decodeFromString<ApiError>(invalid.bodyAsText()).code)
        assertEquals(
            HttpStatusCode.BadRequest,
            signedIn.put("/api/projects/${fixture.id}/publication") {
                contentType(ContentType.Application.Json)
                setBody("{}")
            }.status,
        )
        assertEquals(
            HttpStatusCode.UnsupportedMediaType,
            signedIn.put("/api/projects/${fixture.id}/publication") {
                contentType(ContentType.Text.Plain)
                setBody("{}")
            }.status,
        )
        assertEquals(HttpStatusCode.BadRequest, signedIn.get("/api/projects/invalid/deployments").status)
        assertEquals(HttpStatusCode.NotFound, signedIn.get("/api/projects/${UUID.randomUUID()}/deployments").status)
        assertEquals(
            HttpStatusCode.NotFound,
            signedIn.put("/api/projects/${UUID.randomUUID()}/publication") {
                contentType(ContentType.Application.Json)
                setBody(Json.encodeToString(ActivatePublicationRequest(current.deployment.id)))
            }.status,
        )
        assertEquals(current, fixture.service.current(fixture.id))
    }

    @Test
    fun `missing asset prevents activation even when index still exists`() = testApplication {
        val signedIn = signedInClient()
        val fixture = Fixture(root)
        application { module(fixture.projects, fixture.service, testAuth()) }
        val old = fixture.service.publish(fixture.id, ByteReadChannel(zipBytes("index.html" to "old", "style.css" to "body{}")))
        val current = fixture.service.publish(fixture.id, ByteReadChannel(zipBytes("index.html" to "current")))
        Files.delete(fixture.service.storage.file(old.deployment.id, "style.css")!!)
        val response = signedIn.put("/api/projects/${fixture.id}/publication") {
            contentType(ContentType.Application.Json)
            setBody(Json.encodeToString(ActivatePublicationRequest(old.deployment.id)))
        }
        assertEquals(HttpStatusCode.Conflict, response.status)
        assertEquals("DEPLOYMENT_FILES_UNAVAILABLE", Json.decodeFromString<ApiError>(response.bodyAsText()).code)
        assertEquals(current, fixture.service.current(fixture.id))
    }
}
