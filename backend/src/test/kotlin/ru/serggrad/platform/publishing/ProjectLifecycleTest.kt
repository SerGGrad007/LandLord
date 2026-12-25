package ru.serggrad.platform.publishing

import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.server.testing.testApplication
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.io.TempDir
import ru.serggrad.platform.api.*
import ru.serggrad.platform.module
import ru.serggrad.platform.signedInClient
import ru.serggrad.platform.testAuth
import java.nio.file.Files
import java.nio.file.Path
import java.sql.SQLException
import kotlin.test.*

class ProjectLifecycleTest {
    @TempDir lateinit var root: Path

    @Test
    fun `owner can rename and delete while the active version is protected`() {
        val fixture = Fixture(root)
        testApplication {
            val owner = signedInClient()
            application { module(fixture.projects, fixture.service, testAuth()) }
            val path = "/api/projects/${fixture.id}"
            val first = fixture.service.publish(fixture.id, archive("first"))
            val second = fixture.service.publish(fixture.id, archive("second"))
            assertEquals(second, fixture.service.current(fixture.id))
            val renamed = owner.patch(path) {
                contentType(ContentType.Application.Json)
                setBody(Json.encodeToString(RenameProjectRequest("  New name  ")))
            }
            assertEquals(HttpStatusCode.OK, renamed.status)
            assertEquals(fixture.project.copy(name = "New name"), Json.decodeFromString<Project>(renamed.bodyAsText()))
            assertEquals(second.url, fixture.service.current(fixture.id)?.url)
            for (name in listOf(" ", "x".repeat(81))) {
                assertEquals(
                    HttpStatusCode.BadRequest,
                    owner.patch(path) {
                        contentType(ContentType.Application.Json)
                        setBody(Json.encodeToString(RenameProjectRequest(name)))
                    }.status,
                )
            }
            val active = owner.delete("$path/deployments/${second.deployment.id}")
            assertEquals(HttpStatusCode.Conflict, active.status)
            assertEquals("ACTIVE_DEPLOYMENT", Json.decodeFromString<ApiError>(active.bodyAsText()).code)
            assertEquals(HttpStatusCode.NoContent, owner.delete("$path/deployments/${first.deployment.id}").status)
            assertNull(fixture.service.storage.file(first.deployment.id, ""))
            assertNotNull(fixture.service.storage.file(second.deployment.id, ""))
            assertEquals(HttpStatusCode.NotFound, owner.delete("$path/deployments/${first.deployment.id}").status)
            assertEquals(HttpStatusCode.NoContent, owner.delete(path).status)
            assertNull(fixture.service.current(fixture.id))
            assertNull(fixture.projects.findById(fixture.id))
            assertEquals(emptySet(), fixture.service.storage.deploymentIds())
            assertEquals(HttpStatusCode.NotFound, owner.delete(path).status)
        }
        testApplication {
            application { siteModule(fixture.service) }
            assertEquals(HttpStatusCode.NotFound, client.get("/sites/${fixture.id}/").status)
        }
    }

    @Test
    fun `failed publication removes files but an uncertain committed publication keeps them`() = runBlocking {
        val fixture = Fixture(root)
        var commit = false
        val failing = object : DeploymentRepository by fixture.deployments {
            override suspend fun publish(deployment: Deployment) {
                if (commit) fixture.deployments.publish(deployment)
                throw SQLException("Simulated persistence failure")
            }
        }
        val service = PublishingService(fixture.projects, failing, fixture.service.storage, "http://localhost:8081")
        assertFailsWith<SQLException> { service.publish(fixture.id, archive("failed")) }
        assertEquals(emptySet(), fixture.service.storage.deploymentIds())
        commit = true
        assertFailsWith<SQLException> { service.publish(fixture.id, archive("committed")) }
        val saved = checkNotNull(fixture.deployments.active(fixture.id))
        assertEquals("committed", Files.readString(checkNotNull(fixture.service.storage.file(saved.id, ""))))
    }

    @Test
    fun `database outage defers cleanup and recovery preserves registered versions`() = runBlocking {
        val fixture = Fixture(root)
        val registered = fixture.service.publish(fixture.id, archive("registered"))
        val unavailable = object : DeploymentRepository by fixture.deployments {
            override suspend fun publish(deployment: Deployment): Unit = throw SQLException("Offline")
            override suspend fun storedIds(): Set<String> = throw SQLException("Offline")
        }
        val service = PublishingService(fixture.projects, unavailable, fixture.service.storage, "http://localhost:8081")
        assertFailsWith<SQLException> { service.publish(fixture.id, archive("orphan")) }
        assertEquals(2, fixture.service.storage.deploymentIds().size)
        Files.createDirectory(root.resolve("staging/upload-abandoned"))
        fixture.service.cleanup()
        assertEquals(setOf(registered.deployment.id), fixture.service.storage.deploymentIds())
        assertFalse(Files.exists(root.resolve("staging/upload-abandoned")))
    }

    @Test
    fun `cancelled publication is cleaned without deleting a committed version`() = runBlocking {
        val fixture = Fixture(root)
        for (commit in listOf(false, true)) {
            val cancelled = object : DeploymentRepository by fixture.deployments {
                override suspend fun publish(deployment: Deployment) {
                    if (commit) fixture.deployments.publish(deployment)
                    throw CancellationException("Request cancelled")
                }
            }
            val service = PublishingService(fixture.projects, cancelled, fixture.service.storage, "http://localhost:8081")
            assertFailsWith<CancellationException> { service.publish(fixture.id, archive("cancelled")) }
            assertEquals(if (commit) 1 else 0, fixture.service.storage.deploymentIds().size)
        }
    }

    @Test
    fun `maintenance waits until publication has finished`() = runBlocking {
        withTimeout(5_000) {
            val fixture = Fixture(root)
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val delayed = object : DeploymentRepository by fixture.deployments {
                override suspend fun publish(deployment: Deployment) {
                    entered.complete(Unit)
                    release.await()
                    fixture.deployments.publish(deployment)
                }
            }
            val service = PublishingService(fixture.projects, delayed, fixture.service.storage, "http://localhost:8081")
            val publication = async { service.publish(fixture.id, archive("in flight")) }
            entered.await()
            val maintenance = async(start = CoroutineStart.UNDISPATCHED) { service.cleanup() }
            assertFalse(maintenance.isCompleted)
            release.complete(Unit)
            val saved = publication.await()
            maintenance.await()
            assertTrue(service.storage.file(saved.deployment.id, "") != null)
        }
    }

    @Test
    fun `storage removal rejects paths outside managed deployment directories`() {
        val storage = SiteStorage(root.resolve("data"))
        val sentinel = Files.writeString(root.resolve("keep.txt"), "keep")
        for (id in listOf("..", "../keep.txt", "", root.toString())) {
            assertFailsWith<IllegalArgumentException> { storage.removeDeployment(id) }
        }
        assertEquals("keep", Files.readString(sentinel))
    }

    @Test
    fun `storage lease rejects a second process and can be reopened after release`() {
        StorageLease(root).use {
            assertFailsWith<IllegalStateException> { StorageLease(root) }
        }
        StorageLease(root).use { assertTrue(Files.exists(root.resolve(".landlord.lock"))) }
    }

    private fun archive(text: String) = ByteReadChannel(zipBytes("index.html" to text))
}
