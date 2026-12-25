package ru.serggrad.platform.publishing

import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.io.TempDir
import ru.serggrad.platform.auth.PostgresAuthRepository
import ru.serggrad.platform.database.DatabaseConfig
import ru.serggrad.platform.project.PostgresProjectRepository
import java.nio.file.Files
import java.nio.file.Path
import java.sql.SQLException
import java.util.UUID
import kotlin.test.*

@Tag("database")
class PostgresPublishingTest {
    @TempDir lateinit var root: Path

    @Test
    fun `publication survives reopening and failed transaction preserves active version`() = runBlocking {
        val config = DatabaseConfig.fromEnvironment()
        val schemaName = "test_publish_" + UUID.randomUUID().toString().replace("-", "")
        config.openConnection().use { connection ->
            connection.createStatement().use { it.executeUpdate("CREATE SCHEMA $schemaName") }
        }
        try {
            config.createDataSource().use { database ->
                val connect = { database.connection.apply { schema = schemaName } }
                val projects = PostgresProjectRepository(connect).also { it.initialize() }
                val repository = PostgresDeploymentRepository(connect).also { it.initialize() }
                val storage = SiteStorage(root)
                val service = PublishingService(projects, repository, storage, "http://localhost:8081")
                val owner = checkNotNull(PostgresAuthRepository(connect).create("owner", "unused-in-repository-test"))
                val project = projects.create("Persistent site", owner.id)
                val first = service.publish(project.id, ByteReadChannel(zipBytes("index.html" to "first")))
                val second = service.publish(project.id, ByteReadChannel(zipBytes("index.html" to "second")))
                assertNotEquals(first.deployment.id, second.deployment.id)
                val reopened = PostgresDeploymentRepository(connect).also { it.initialize() }
                assertEquals(second.deployment.id, reopened.active(project.id)?.id)
                assertEquals(second.deployment, reopened.active(project.id))
                assertEquals("second", Files.readString(SiteStorage(root).file(second.deployment.id, "")!!))

                assertFailsWith<SQLException> { reopened.publish(first.deployment) }
                assertEquals(second.deployment.id, reopened.active(project.id)?.id)
                assertFailsWith<PublishingException> {
                    service.publish(project.id, ByteReadChannel(zipBytes("index.html" to "bad", "../escape" to "bad")))
                }
                assertEquals(second.deployment.id, reopened.active(project.id)?.id)
                assertEquals("first", Files.readString(storage.file(first.deployment.id, "")!!))

                val beforeRollback = reopened.history(project.id)
                assertEquals(listOf(second.deployment.id, first.deployment.id), beforeRollback.map { it.id })
                assertEquals(listOf(true, false), beforeRollback.map { it.isActive })
                val rollbackService = PublishingService(projects, reopened, SiteStorage(root), "http://localhost:8081")
                repeat(2) { assertEquals(first, rollbackService.activate(project.id, first.deployment.id)) }
                val afterRestart = PostgresDeploymentRepository(connect)
                assertEquals(first.deployment, afterRestart.active(project.id))
                val afterRollback = afterRestart.history(project.id)
                assertEquals(beforeRollback.map { it.id }, afterRollback.map { it.id })
                assertEquals(beforeRollback.map { it.createdAt }, afterRollback.map { it.createdAt })
                assertEquals(listOf(false, true), afterRollback.map { it.isActive })

                val otherProject = projects.create("Other project", owner.id)
                assertEquals(emptyList(), reopened.history(otherProject.id))
                val other = service.publish(otherProject.id, ByteReadChannel(zipBytes("index.html" to "other")))
                assertNull(reopened.findById(project.id, other.deployment.id))
                assertNull(reopened.activate(project.id, other.deployment.id))
                assertNull(reopened.activate(project.id, UUID.randomUUID().toString()))
                assertEquals(first.deployment, reopened.active(project.id))
                assertEquals(other.deployment, reopened.active(otherProject.id))

                val third = service.publish(project.id, ByteReadChannel(zipBytes("index.html" to "third")))
                assertEquals(third.deployment, reopened.active(project.id))
                assertEquals(3, reopened.history(project.id).size)
                val renamed = checkNotNull(projects.rename(project.id, owner.id, "Renamed site"))
                assertEquals(project.copy(name = "Renamed site"), renamed)
                assertNull(projects.rename(project.id, UUID.randomUUID().toString(), "Not mine"))
                assertEquals(
                    409,
                    assertFailsWith<PublishingException> {
                        service.deleteVersion(project.id, third.deployment.id)
                    }.status,
                )
                assertFalse(reopened.deleteVersion(project.id, other.deployment.id))
                service.deleteVersion(project.id, first.deployment.id)
                assertNull(reopened.findById(project.id, first.deployment.id))
                assertNull(storage.file(first.deployment.id, ""))
                assertEquals(third.deployment, reopened.active(project.id))
                val cached = CachedDeploymentRepository(reopened)
                assertEquals(third.deployment, cached.active(project.id))
                val deletion = PublishingService(projects, cached, storage, "http://localhost:8081")
                deletion.deleteProject(project.id)
                assertNull(cached.active(project.id))
                assertNull(projects.findById(project.id))
                assertEquals(emptyList(), reopened.history(project.id))
                assertEquals(setOf(other.deployment.id), storage.deploymentIds())
                assertNotNull(projects.findById(otherProject.id))
                assertEquals(other.deployment, reopened.active(otherProject.id))
            }
        } finally {
            config.openConnection().use { connection ->
                connection.createStatement().use { it.executeUpdate("DROP SCHEMA $schemaName CASCADE") }
            }
        }
    }
}
