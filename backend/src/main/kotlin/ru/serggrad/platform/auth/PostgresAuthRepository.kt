package ru.serggrad.platform.auth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.serggrad.platform.api.User
import java.sql.Connection
import java.sql.ResultSet
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class PostgresAuthRepository(private val connectionFactory: () -> Connection) : AuthRepository {
    override suspend fun create(username: String, passwordHash: String): User? = withContext(Dispatchers.IO) {
        connectionFactory().use { connection ->
            connection.prepareStatement(
                "INSERT INTO users (id, username, password_hash) VALUES (?, ?, ?) " +
                    "ON CONFLICT (username) DO NOTHING RETURNING id, username, created_at",
            ).use { statement ->
                statement.setObject(1, UUID.randomUUID())
                statement.setString(2, username)
                statement.setString(3, passwordHash)
                statement.executeQuery().use { if (it.next()) it.user() else null }
            }
        }
    }

    override suspend fun find(username: String): Account? = withContext(Dispatchers.IO) {
        connectionFactory().use { connection ->
            connection.prepareStatement("SELECT id, username, created_at, password_hash FROM users WHERE username = ?").use {
                it.setString(1, username)
                it.executeQuery().use { result ->
                    if (result.next()) Account(result.user(), result.getString("password_hash")) else null
                }
            }
        }
    }

    override suspend fun saveSession(tokenHash: String, userId: String, expiresAt: Instant) = withContext(Dispatchers.IO) {
        connectionFactory().use { connection ->
            connection.autoCommit = false
            try {
                connection.prepareStatement("DELETE FROM sessions WHERE expires_at <= CURRENT_TIMESTAMP").use { it.executeUpdate() }
                connection.prepareStatement("INSERT INTO sessions (token_hash, user_id, expires_at) VALUES (?, ?, ?)").use {
                    it.setString(1, tokenHash)
                    it.setObject(2, UUID.fromString(userId))
                    it.setObject(3, expiresAt.atOffset(ZoneOffset.UTC))
                    it.executeUpdate()
                }
                connection.commit()
            } catch (error: Exception) {
                connection.rollback()
                throw error
            }
        }
    }

    override suspend fun sessionUser(tokenHash: String, now: Instant): User? = withContext(Dispatchers.IO) {
        connectionFactory().use { connection ->
            connection.prepareStatement(
                "SELECT u.id, u.username, u.created_at FROM sessions s JOIN users u ON u.id = s.user_id " +
                    "WHERE s.token_hash = ? AND s.expires_at > ?",
            ).use {
                it.setString(1, tokenHash)
                it.setObject(2, now.atOffset(ZoneOffset.UTC))
                it.executeQuery().use { result -> if (result.next()) result.user() else null }
            }
        }
    }

    override suspend fun deleteSession(tokenHash: String): Unit = withContext(Dispatchers.IO) {
        connectionFactory().use { connection ->
            connection.prepareStatement("DELETE FROM sessions WHERE token_hash = ?").use {
                it.setString(1, tokenHash)
                it.executeUpdate()
            }
        }
    }

    private fun ResultSet.user() = User(
        getObject("id", UUID::class.java).toString(),
        getString("username"),
        getObject("created_at", OffsetDateTime::class.java).toInstant().toString(),
    )
}
