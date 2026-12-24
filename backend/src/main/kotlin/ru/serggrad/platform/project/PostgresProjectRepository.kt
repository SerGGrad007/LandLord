package ru.serggrad.platform.project

import java.sql.Connection
import java.sql.ResultSet
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.serggrad.platform.api.Project

class PostgresProjectRepository(
    private val connectionFactory: () -> Connection,
) : ProjectRepository {
    fun initialize() {
        val sql = checkNotNull(javaClass.getResource("/db/001-create-projects.sql")) {
            "Missing projects schema resource"
        }.readText()
        connectionFactory().use { connection ->
            connection.createStatement().use { it.executeUpdate(sql) }
        }
    }

    override suspend fun create(name: String): Project = withContext(Dispatchers.IO) {
        connectionFactory().use { connection ->
            connection.prepareStatement(
                "INSERT INTO projects (id, name) VALUES (?, ?) RETURNING id, name, created_at"
            ).use { statement ->
                statement.setObject(1, UUID.randomUUID())
                statement.setString(2, name)
                statement.executeQuery().use { result ->
                    check(result.next()) { "Insert returned no project" }
                    result.toProject()
                }
            }
        }
    }

    override suspend fun findAll(): List<Project> = withContext(Dispatchers.IO) {
        connectionFactory().use { connection ->
            connection.prepareStatement(
                "SELECT id, name, created_at FROM projects ORDER BY created_at DESC, id DESC"
            ).use { statement ->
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
                "SELECT id, name, created_at FROM projects WHERE id = ?"
            ).use { statement ->
                statement.setObject(1, UUID.fromString(id))
                statement.executeQuery().use { result ->
                    if (result.next()) result.toProject() else null
                }
            }
        }
    }

    private fun ResultSet.toProject() = Project(
        id = getObject("id", UUID::class.java).toString(),
        name = getString("name"),
        createdAt = getObject("created_at", OffsetDateTime::class.java).toInstant().toString(),
    )
}
