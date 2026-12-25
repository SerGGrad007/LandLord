package ru.serggrad.platform.project

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.serggrad.platform.api.Project
import java.sql.Connection
import java.sql.ResultSet
import java.time.OffsetDateTime
import java.util.UUID

class PostgresProjectRepository(
    private val connectionFactory: () -> Connection,
) : ProjectRepository {
    fun initialize() {
        connectionFactory().use { connection ->
            connection.autoCommit = false
            try {
                for (resource in listOf("/db/001-create-projects.sql", "/db/003-create-auth.sql")) {
                    val sql = checkNotNull(javaClass.getResource(resource)) { "Missing schema resource: $resource" }.readText()
                    connection.createStatement().use { it.executeUpdate(sql) }
                }
                connection.commit()
            } catch (error: Exception) {
                connection.rollback()
                throw error
            }
        }
    }

    override suspend fun create(name: String, ownerId: String): Project = withContext(Dispatchers.IO) {
        connectionFactory().use { connection ->
            connection.prepareStatement(
                "INSERT INTO projects (id, name, owner_id) VALUES (?, ?, ?) RETURNING id, name, created_at, owner_id",
            ).use { statement ->
                statement.setObject(1, UUID.randomUUID())
                statement.setString(2, name)
                statement.setObject(3, UUID.fromString(ownerId))
                statement.executeQuery().use { result ->
                    check(result.next()) { "Insert returned no project" }
                    result.toProject()
                }
            }
        }
    }

    override suspend fun findAll(ownerId: String): List<Project> = withContext(Dispatchers.IO) {
        connectionFactory().use { connection ->
            connection.prepareStatement(
                "SELECT id, name, created_at, owner_id FROM projects WHERE owner_id = ? ORDER BY created_at DESC, id DESC",
            ).use { statement ->
                statement.setObject(1, UUID.fromString(ownerId))
                statement.executeQuery().use { result ->
                    buildList {
                        while (result.next()) add(result.toProject())
                    }
                }
            }
        }
    }

    override suspend fun findById(id: String): Project? = withContext(Dispatchers.IO) {
        connectionFactory().use { connection ->
            connection.prepareStatement(
                "SELECT id, name, created_at, owner_id FROM projects WHERE id = ?",
            ).use { statement ->
                statement.setObject(1, UUID.fromString(id))
                statement.executeQuery().use { result ->
                    if (result.next()) result.toProject() else null
                }
            }
        }
    }

    override suspend fun rename(id: String, ownerId: String, name: String): Project? = withContext(Dispatchers.IO) {
        connectionFactory().use { connection ->
            connection.prepareStatement(
                "UPDATE projects SET name = ? WHERE id = ? AND owner_id = ? RETURNING id, name, created_at, owner_id",
            ).use { statement ->
                statement.setString(1, name)
                statement.setObject(2, UUID.fromString(id))
                statement.setObject(3, UUID.fromString(ownerId))
                statement.executeQuery().use { result -> if (result.next()) result.toProject() else null }
            }
        }
    }

    private fun ResultSet.toProject() = Project(
        id = getObject("id", UUID::class.java).toString(),
        name = getString("name"),
        createdAt = getObject("created_at", OffsetDateTime::class.java).toInstant().toString(),
        ownerId = getObject("owner_id", UUID::class.java)?.toString(),
    )
}
