package ru.serggrad.platform

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Tag
import ru.serggrad.platform.auth.PostgresAuthRepository
import ru.serggrad.platform.auth.tokenHash
import ru.serggrad.platform.database.DatabaseConfig
import ru.serggrad.platform.project.PostgresProjectRepository
import java.time.Instant
import java.util.UUID
import kotlin.test.*

@Tag("database")
class PostgresAuthTest {
    @Test
    fun `migration preserves legacy projects and owners and sessions survive restart`() = runBlocking {
        val config = DatabaseConfig.fromEnvironment()
        val schemaName = "test_auth_" + UUID.randomUUID().toString().replace("-", "")
        config.openConnection().use { connection ->
            connection.createStatement().use { it.executeUpdate("CREATE SCHEMA $schemaName") }
        }
        try {
            val connect = { config.openConnection().apply { schema = schemaName } }
            val legacyId = UUID.randomUUID()
            connect().use { connection ->
                connection.createStatement().use {
                    it.executeUpdate(checkNotNull(javaClass.getResource("/db/001-create-projects.sql")).readText())
                }
                connection.prepareStatement("INSERT INTO projects (id, name) VALUES (?, ?)").use {
                    it.setObject(1, legacyId)
                    it.setString(2, "Legacy project")
                    it.executeUpdate()
                }
            }
            val projects = PostgresProjectRepository(connect).also { it.initialize() }
            val auth = PostgresAuthRepository(connect)
            val users = (1..2).map {
                async { auth.create("alice", "unused-in-repository-test") }
            }.awaitAll()
            assertEquals(1, users.count { it != null })
            val alice = users.filterNotNull().single()
            val bob = checkNotNull(auth.create("bob", "unused-in-repository-test"))
            val own = projects.create("Alice project", alice.id)
            val other = projects.create("Bob project", bob.id)
            assertEquals(listOf(own), projects.findAll(alice.id))
            assertEquals(listOf(other), projects.findAll(bob.id))
            assertNull(projects.findById(legacyId.toString())?.ownerId)
            assertNotNull(projects.findById(legacyId.toString()))
            val now = Instant.now()
            val token = "b".repeat(64)
            auth.saveSession(tokenHash(token), alice.id, now.plusSeconds(3600))
            val reopenedProjects = PostgresProjectRepository(connect).also { it.initialize() }
            val reopenedAuth = PostgresAuthRepository(connect)
            assertEquals(listOf(own), reopenedProjects.findAll(alice.id))
            assertNull(reopenedProjects.findById(legacyId.toString())?.ownerId)
            assertEquals(alice, reopenedAuth.sessionUser(tokenHash(token), now))
            assertNull(reopenedAuth.sessionUser(token, now))
            assertNull(reopenedAuth.sessionUser(tokenHash(token), now.plusSeconds(3600)))
            reopenedAuth.deleteSession(tokenHash(token))
            assertNull(reopenedAuth.sessionUser(tokenHash(token), now))
        } finally {
            config.openConnection().use { connection ->
                connection.createStatement().use { it.executeUpdate("DROP SCHEMA $schemaName CASCADE") }
            }
        }
    }
}
