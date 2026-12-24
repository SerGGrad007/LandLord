package ru.serggrad.platform

import java.time.Instant
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Tag
import ru.serggrad.platform.auth.PostgresAuthRepository
import ru.serggrad.platform.database.DatabaseConfig
import ru.serggrad.platform.project.PostgresProjectRepository

@Tag("database")
class PostgresProjectRepositoryTest {
    @Test
    fun `data survives repository recreation and concurrent inserts`() = runBlocking {
        val config = DatabaseConfig.fromEnvironment()
        val schemaName = "test_projects_" + UUID.randomUUID().toString().replace("-", "")
        config.openConnection().use { connection ->
            connection.createStatement().use { it.executeUpdate("CREATE SCHEMA $schemaName") }
        }
        try {
            fun repository() = PostgresProjectRepository {
                config.openConnection().apply { schema = schemaName }
            }.also { it.initialize() }

            val first = repository()
            val auth = PostgresAuthRepository { config.openConnection().apply { schema = schemaName } }
            val owner = checkNotNull(auth.create("owner", "unused-in-repository-test"))
            assertEquals(emptyList(), first.findAll(owner.id))
            val project = first.create("Портфолио '); DROP TABLE projects; --", owner.id)
            Instant.parse(project.createdAt)
            val second = repository()
            assertEquals(project, second.findById(project.id))
            assertEquals(listOf(project), second.findAll(owner.id))
            assertNull(second.findById(UUID.randomUUID().toString()))

            val created = (1..8).map {
                async { second.create("Parallel project $it", owner.id) }
            }.awaitAll()
            assertEquals(8, created.map { it.id }.toSet().size)
            val reopened = repository()
            assertEquals(9, reopened.findAll(owner.id).size)
            created.forEach { assertEquals(it, reopened.findById(it.id)) }
        } finally {
            config.openConnection().use { connection ->
                connection.createStatement().use { it.executeUpdate("DROP SCHEMA $schemaName CASCADE") }
            }
        }
    }
}
