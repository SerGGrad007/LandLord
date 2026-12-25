package ru.serggrad.platform.publishing

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.serggrad.platform.api.Deployment
import ru.serggrad.platform.api.DeploymentVersion
import java.sql.Connection
import java.sql.ResultSet
import java.time.OffsetDateTime
import java.util.UUID

class PostgresDeploymentRepository(
    private val connectionFactory: () -> Connection,
) : DeploymentRepository {
    fun initialize() {
        val sql = checkNotNull(javaClass.getResource("/db/002-create-deployments.sql")).readText()
        connectionFactory().use { connection ->
            connection.autoCommit = false
            try {
                connection.createStatement().use { it.execute(sql) }
                connection.commit()
            } catch (failure: Exception) {
                connection.rollback()
                throw failure
            }
        }
    }

    override suspend fun publish(deployment: Deployment): Unit = withContext(Dispatchers.IO) {
        connectionFactory().use { connection ->
            connection.autoCommit = false
            try {
                connection.prepareStatement("SELECT id FROM projects WHERE id = ? FOR UPDATE").use {
                    it.setObject(1, UUID.fromString(deployment.projectId))
                    it.executeQuery().use { rows -> check(rows.next()) { "Project no longer exists" } }
                }
                connection.prepareStatement(
                    "INSERT INTO deployments (id, project_id, created_at, file_count, total_bytes) VALUES (?, ?, ?, ?, ?)",
                ).use {
                    it.setObject(1, UUID.fromString(deployment.id))
                    it.setObject(2, UUID.fromString(deployment.projectId))
                    it.setObject(3, OffsetDateTime.parse(deployment.createdAt))
                    it.setInt(4, deployment.fileCount)
                    it.setLong(5, deployment.totalBytes)
                    it.executeUpdate()
                }
                connection.prepareStatement(
                    "INSERT INTO project_publications (project_id, deployment_id) VALUES (?, ?) " +
                        "ON CONFLICT (project_id) DO UPDATE SET deployment_id = EXCLUDED.deployment_id",
                ).use {
                    it.setObject(1, UUID.fromString(deployment.projectId))
                    it.setObject(2, UUID.fromString(deployment.id))
                    it.executeUpdate()
                }
                connection.commit()
            } catch (failure: Exception) {
                connection.rollback()
                throw failure
            }
        }
    }

    override suspend fun active(projectId: String): Deployment? = withContext(Dispatchers.IO) {
        connectionFactory().use { connection ->
            connection.prepareStatement(
                "SELECT d.* FROM deployments d JOIN project_publications p " +
                    "ON p.project_id = d.project_id AND p.deployment_id = d.id WHERE p.project_id = ?",
            ).use {
                it.setObject(1, UUID.fromString(projectId))
                it.executeQuery().use { rows ->
                    if (!rows.next()) null else rows.deployment()
                }
            }
        }
    }

    override suspend fun history(projectId: String): List<DeploymentVersion> = withContext(Dispatchers.IO) {
        connectionFactory().use { connection ->
            connection.prepareStatement(
                "SELECT d.*, COALESCE(p.deployment_id = d.id, false) AS is_active " +
                    "FROM deployments d LEFT JOIN project_publications p ON p.project_id = d.project_id " +
                    "WHERE d.project_id = ? ORDER BY d.created_at DESC, d.id DESC",
            ).use { statement ->
                statement.setObject(1, UUID.fromString(projectId))
                statement.executeQuery().use { rows ->
                    buildList {
                        while (rows.next()) add(rows.deployment().version(rows.getBoolean("is_active")))
                    }
                }
            }
        }
    }

    override suspend fun findById(projectId: String, deploymentId: String): Deployment? = withContext(Dispatchers.IO) {
        connectionFactory().use { find(it, projectId, deploymentId) }
    }

    override suspend fun activate(projectId: String, deploymentId: String): Deployment? = withContext(Dispatchers.IO) {
        connectionFactory().use { connection ->
            connection.autoCommit = false
            try {
                val exists = connection.prepareStatement("SELECT id FROM projects WHERE id = ? FOR UPDATE").use {
                    it.setObject(1, UUID.fromString(projectId))
                    it.executeQuery().use { rows -> rows.next() }
                }
                val selected = if (exists) find(connection, projectId, deploymentId) else null
                if (selected == null) {
                    connection.rollback()
                    return@withContext null
                }
                connection.prepareStatement(
                    "INSERT INTO project_publications (project_id, deployment_id) VALUES (?, ?) " +
                        "ON CONFLICT (project_id) DO UPDATE SET deployment_id = EXCLUDED.deployment_id",
                ).use {
                    it.setObject(1, UUID.fromString(projectId))
                    it.setObject(2, UUID.fromString(deploymentId))
                    it.executeUpdate()
                }
                connection.commit()
                selected
            } catch (failure: Exception) {
                connection.rollback()
                throw failure
            }
        }
    }

    override suspend fun deleteVersion(projectId: String, deploymentId: String): Boolean = transaction { connection ->
        if (!lockProject(connection, projectId)) return@transaction false
        connection.prepareStatement("SELECT deployment_id FROM project_publications WHERE project_id = ?").use { statement ->
            statement.setObject(1, UUID.fromString(projectId))
            statement.executeQuery().use { rows ->
                if (rows.next() && rows.getObject(1, UUID::class.java).toString() == deploymentId) {
                    throw PublishingException(409, "ACTIVE_DEPLOYMENT", "Activate another version before deleting this one")
                }
            }
        }
        connection.prepareStatement("DELETE FROM deployments WHERE project_id = ? AND id = ?").use { statement ->
            statement.setObject(1, UUID.fromString(projectId))
            statement.setObject(2, UUID.fromString(deploymentId))
            statement.executeUpdate() == 1
        }
    }

    override suspend fun deleteProject(projectId: String): Boolean = transaction { connection ->
        if (!lockProject(connection, projectId)) return@transaction false
        for (sql in listOf(
            "DELETE FROM project_publications WHERE project_id = ?",
            "DELETE FROM deployments WHERE project_id = ?",
            "DELETE FROM projects WHERE id = ?",
        )) {
            connection.prepareStatement(sql).use { statement ->
                statement.setObject(1, UUID.fromString(projectId))
                statement.executeUpdate()
            }
        }
        true
    }

    override suspend fun storedIds(): Set<String> = transaction { connection ->
        connection.createStatement().use { statement ->
            statement.execute("LOCK TABLE deployments IN SHARE MODE")
            statement.executeQuery("SELECT id FROM deployments").use { rows ->
                buildSet {
                    while (rows.next()) add(rows.getObject(1, UUID::class.java).toString())
                }
            }
        }
    }

    private fun lockProject(connection: Connection, projectId: String): Boolean = connection.prepareStatement("SELECT id FROM projects WHERE id = ? FOR UPDATE").use { statement ->
        statement.setObject(1, UUID.fromString(projectId))
        statement.executeQuery().use { it.next() }
    }

    private suspend fun <T> transaction(action: (Connection) -> T): T = withContext(Dispatchers.IO) {
        connectionFactory().use { connection ->
            connection.autoCommit = false
            try {
                val result = action(connection)
                connection.commit()
                result
            } catch (failure: Exception) {
                try {
                    connection.rollback()
                } catch (rollbackFailure: Exception) {
                    failure.addSuppressed(rollbackFailure)
                }
                throw failure
            }
        }
    }

    private fun find(connection: Connection, projectId: String, deploymentId: String): Deployment? = connection.prepareStatement("SELECT * FROM deployments WHERE project_id = ? AND id = ?").use {
        it.setObject(1, UUID.fromString(projectId))
        it.setObject(2, UUID.fromString(deploymentId))
        it.executeQuery().use { rows -> if (rows.next()) rows.deployment() else null }
    }

    private fun ResultSet.deployment() = Deployment(
        id = getObject("id", UUID::class.java).toString(),
        projectId = getObject("project_id", UUID::class.java).toString(),
        createdAt = getObject("created_at", OffsetDateTime::class.java).toInstant().toString(),
        fileCount = getInt("file_count"),
        totalBytes = getLong("total_bytes"),
    )
}
