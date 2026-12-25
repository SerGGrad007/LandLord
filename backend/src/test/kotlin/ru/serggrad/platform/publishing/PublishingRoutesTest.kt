package ru.serggrad.platform.publishing

import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.io.TempDir
import ru.serggrad.platform.TEST_USER_ID
import ru.serggrad.platform.api.Deployment
import ru.serggrad.platform.api.Project
import ru.serggrad.platform.api.Publication
import ru.serggrad.platform.module
import ru.serggrad.platform.signedInClient
import ru.serggrad.platform.testAuth
import java.nio.file.Path
import java.time.Instant
import java.util.UUID
import kotlin.test.*

class PublishingRoutesTest {
    @TempDir lateinit var root: Path

    @Test
    fun `upload serves HTML and assets and failed replacement keeps old publication`() {
        val fixture = Fixture(root)
        testApplication {
            val signedIn = signedInClient()
            application { module(fixture.projects, fixture.service, testAuth()) }
            assertEquals(HttpStatusCode.NotFound, signedIn.get("/api/projects/${fixture.id}/publication").status)
            val upload = signedIn.post("/api/projects/${fixture.id}/deployments") {
                contentType(ContentType("application", "zip"))
                setBody(zipBytes("index.html" to "<h1>Version one</h1>", "assets/style.css" to "body{color:red}"))
            }
            assertEquals(HttpStatusCode.Created, upload.status, upload.bodyAsText())
            val publication = Json.decodeFromString<Publication>(upload.bodyAsText())
            assertEquals("http://localhost:8081/sites/${fixture.id}/", publication.url)
            assertEquals(2, publication.deployment.fileCount)
            val failed = signedIn.post("/api/projects/${fixture.id}/deployments") {
                contentType(ContentType("application", "zip"))
                setBody(zipBytes("index.html" to "bad", "../escape" to "bad"))
            }
            assertEquals(HttpStatusCode.BadRequest, failed.status)
            assertEquals(publication, Json.decodeFromString<Publication>(signedIn.get("/api/projects/${fixture.id}/publication").bodyAsText()))
            assertEquals(HttpStatusCode.NotFound, signedIn.get("/sites/${fixture.id}/").status)
        }
        testApplication {
            application { siteModule(fixture.service) }
            val html = client.get("/sites/${fixture.id}/")
            assertEquals(HttpStatusCode.OK, html.status)
            assertEquals("<h1>Version one</h1>", html.bodyAsText())
            assertTrue(html.headers[HttpHeaders.ContentType].orEmpty().startsWith("text/html"))
            assertEquals("sandbox allow-scripts", html.headers["Content-Security-Policy"])
            assertEquals("no-store", html.headers[HttpHeaders.CacheControl])
            assertEquals("body{color:red}", client.get("/sites/${fixture.id}/assets/style.css").bodyAsText())
            assertEquals(HttpStatusCode.NotFound, client.get("/sites/${fixture.id}/missing").status)
            assertEquals(HttpStatusCode.NotFound, client.get("/api/projects").status)
            assertEquals(HttpStatusCode.NotFound, client.get("/sites/${fixture.id}/%2e%2e/README.md").status)
        }
    }

    @Test
    fun `new upload switches active site and request validation rejects bad inputs`() = testApplication {
        val signedIn = signedInClient()
        val fixture = Fixture(root)
        application { module(fixture.projects, fixture.service, testAuth()) }
        val ids = mutableListOf<String>()
        repeat(2) { version ->
            val response = signedIn.post("/api/projects/${fixture.id}/deployments") {
                contentType(ContentType("application", "zip"))
                setBody(zipBytes("index.html" to "version$version"))
            }
            assertEquals(HttpStatusCode.Created, response.status)
            ids += Json.decodeFromString<Publication>(response.bodyAsText()).deployment.id
        }
        assertNotEquals(ids[0], ids[1])
        assertEquals(ids[1], fixture.deployments.active(fixture.id)?.id)
        assertEquals("version1", java.nio.file.Files.readString(fixture.service.storage.file(ids[1], "")!!))
        assertEquals("version0", java.nio.file.Files.readString(fixture.service.storage.file(ids[0], "")!!))
        assertEquals(
            HttpStatusCode.UnsupportedMediaType,
            signedIn.post("/api/projects/${fixture.id}/deployments") {
                contentType(ContentType.Text.Plain)
                setBody("not ZIP")
            }.status,
        )
        assertEquals(
            HttpStatusCode.NotFound,
            signedIn.post("/api/projects/${UUID.randomUUID()}/deployments") {
                contentType(ContentType("application", "zip"))
                setBody(zipBytes("index.html" to "hi"))
            }.status,
        )
        assertEquals(
            HttpStatusCode.BadRequest,
            signedIn.post("/api/projects/invalid/deployments") {
                contentType(ContentType("application", "zip"))
                setBody(byteArrayOf())
            }.status,
        )
    }

    @Test
    fun `HTTP upload enforces actual body size`() = testApplication {
        val signedIn = signedInClient()
        val fixture = Fixture(root, UploadLimits(archiveBytes = 64))
        application { module(fixture.projects, fixture.service, testAuth()) }
        val response = signedIn.post("/api/projects/${fixture.id}/deployments") {
            contentType(ContentType("application", "zip"))
            setBody(zipBytes("index.html" to "hello"))
        }
        assertEquals(HttpStatusCode.PayloadTooLarge, response.status)
        assertNull(fixture.deployments.active(fixture.id))
    }
}

internal class Fixture(root: Path, limits: UploadLimits = UploadLimits()) {
    val id = UUID.randomUUID().toString()
    val project = Project(id, "Demo", Instant.now().toString(), TEST_USER_ID)
    val projects = ru.serggrad.platform.MemoryProjectRepository().apply { seed(project) }
    val deployments = CachedDeploymentRepository(object : DeploymentRepository {
        private val active = mutableMapOf<String, Deployment>()
        private val versions = mutableMapOf<String, Deployment>()
        override suspend fun publish(deployment: Deployment) {
            versions[deployment.id] = deployment
            active[deployment.projectId] = deployment
        }
        override suspend fun active(projectId: String) = active[projectId]
        override suspend fun history(projectId: String) = versions.values
            .filter { it.projectId == projectId }
            .sortedWith(compareByDescending<Deployment> { Instant.parse(it.createdAt) }.thenByDescending { it.id })
            .map { it.version(active[projectId]?.id == it.id) }
        override suspend fun findById(projectId: String, deploymentId: String) = versions[deploymentId]?.takeIf { it.projectId == projectId }
        override suspend fun activate(projectId: String, deploymentId: String): Deployment? {
            val selected = findById(projectId, deploymentId) ?: return null
            active[projectId] = selected
            return selected
        }
        override suspend fun storedIds() = versions.keys.toSet()
        override suspend fun deleteVersion(projectId: String, deploymentId: String): Boolean {
            if (active[projectId]?.id == deploymentId) throw PublishingException(409, "ACTIVE_DEPLOYMENT", "Active version")
            if (findById(projectId, deploymentId) == null) return false
            return versions.remove(deploymentId) != null
        }
        override suspend fun deleteProject(projectId: String): Boolean {
            if (!projects.remove(projectId)) return false
            active.remove(projectId)
            versions.entries.removeIf { it.value.projectId == projectId }
            return true
        }
    })
    val service = PublishingService(projects, deployments, SiteStorage(root, limits), "http://localhost:8081")
}
