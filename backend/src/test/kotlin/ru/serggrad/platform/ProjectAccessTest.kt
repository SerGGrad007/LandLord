package ru.serggrad.platform

import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.server.testing.testApplication
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.io.TempDir
import ru.serggrad.platform.api.*
import ru.serggrad.platform.auth.AuthService
import ru.serggrad.platform.publishing.*
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.test.*

class ProjectAccessTest {
    @TempDir lateinit var root: Path

    @Test
    fun `only owner can read manage and publish while the website remains public`() {
        val projects = MemoryProjectRepository()
        val fixture = Fixture(root)
        val service = PublishingService(projects, fixture.deployments, fixture.service.storage, "http://localhost:8081")
        var publication: Publication? = null
        testApplication {
            val auth = AuthService(MemoryAuthRepository())
            application { module(projects, service, auth) }
            val alice = auth.register(CredentialsRequest("alice", "alice long password"))
            val bob = auth.register(CredentialsRequest("bob", "bob long password"))
            val created = client.post("/api/projects") {
                bearerAuth(alice.token)
                contentType(ContentType.Application.Json)
                setBody(Json.encodeToString(CreateProjectRequest("Private project")))
            }
            assertEquals(HttpStatusCode.Created, created.status)
            val project = Json.decodeFromString<Project>(created.bodyAsText())
            assertEquals(alice.user.id, project.ownerId)
            assertEquals(
                HttpStatusCode.BadRequest,
                client.post("/api/projects") {
                    bearerAuth(bob.token)
                    contentType(ContentType.Application.Json)
                    setBody("""{"name":"Forged owner","ownerId":"${alice.user.id}"}""")
                }.status,
            )
            val path = "/api/projects/${project.id}"
            val uploaded = client.post("$path/deployments") {
                bearerAuth(alice.token)
                contentType(ContentType("application", "zip"))
                setBody(zipBytes("index.html" to "public website"))
            }
            assertEquals(HttpStatusCode.Created, uploaded.status)
            publication = Json.decodeFromString<Publication>(uploaded.bodyAsText())
            assertEquals("[]", client.get("/api/projects") { bearerAuth(bob.token) }.bodyAsText())
            assertEquals(HttpStatusCode.OK, client.get(path) { bearerAuth(alice.token) }.status)
            val before = Files.walk(root).use { it.count() }
            val operations = listOf(
                HttpMethod.Get to path,
                HttpMethod.Patch to path,
                HttpMethod.Delete to path,
                HttpMethod.Delete to "$path/deployments/${publication!!.deployment.id}",
                HttpMethod.Get to "$path/deployments",
                HttpMethod.Get to "$path/publication",
                HttpMethod.Post to "$path/deployments",
                HttpMethod.Put to "$path/publication",
            )
            for ((method, url) in operations) {
                val denied = client.request(url) {
                    this.method = method
                    bearerAuth(bob.token)
                    if (method == HttpMethod.Patch) {
                        contentType(ContentType.Application.Json)
                        setBody(Json.encodeToString(RenameProjectRequest("Unauthorized rename")))
                    }
                    if (method == HttpMethod.Post) {
                        contentType(ContentType("application", "zip"))
                        setBody(zipBytes("index.html" to "unauthorized replacement"))
                    }
                    if (method == HttpMethod.Put) {
                        contentType(ContentType.Application.Json)
                        setBody(Json.encodeToString(ActivatePublicationRequest(publication!!.deployment.id)))
                    }
                }
                assertEquals(HttpStatusCode.NotFound, denied.status, "$method $url")
                assertEquals("PROJECT_NOT_FOUND", Json.decodeFromString<ApiError>(denied.bodyAsText()).code)
                assertEquals(HttpStatusCode.Unauthorized, client.request(url) { this.method = method }.status)
            }
            assertEquals(before, Files.walk(root).use { it.count() })
            assertEquals(publication, service.current(project.id))
            assertEquals(HttpStatusCode.Unauthorized, client.get("/api/projects").status)
            assertEquals(HttpStatusCode.Unauthorized, client.post("/api/projects").status)
            val unknown = client.get("/api/projects/${UUID.randomUUID()}") { bearerAuth(bob.token) }
            val foreign = client.get(path) { bearerAuth(bob.token) }
            assertEquals(unknown.bodyAsText(), foreign.bodyAsText())
            assertEquals(HttpStatusCode.Unauthorized, client.get(path) { bearerAuth("forged-token") }.status)
            assertEquals(
                HttpStatusCode.OK,
                client.put("$path/publication") {
                    bearerAuth(alice.token)
                    contentType(ContentType.Application.Json)
                    setBody(Json.encodeToString(ActivatePublicationRequest(publication!!.deployment.id)))
                }.status,
            )
        }
        testApplication {
            application { siteModule(service) }
            val page = client.get("/sites/${publication!!.deployment.projectId}/")
            assertEquals(HttpStatusCode.OK, page.status)
            assertEquals("public website", page.bodyAsText())
        }
    }
}
