package ru.serggrad.platform

import io.ktor.client.HttpClient
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.bearerAuth
import io.ktor.server.testing.ApplicationTestBuilder
import ru.serggrad.platform.api.Project
import ru.serggrad.platform.api.User
import ru.serggrad.platform.auth.Account
import ru.serggrad.platform.auth.AuthRepository
import ru.serggrad.platform.auth.AuthService
import ru.serggrad.platform.auth.tokenHash
import ru.serggrad.platform.project.ProjectRepository
import java.time.Instant
import java.util.UUID

internal const val TEST_USER_ID = "00000000-0000-0000-0000-000000000001"
internal val TEST_TOKEN = "a".repeat(64)

internal fun testAuth(): AuthService {
    val repository = MemoryAuthRepository()
    repository.seed(User(TEST_USER_ID, "tester", Instant.EPOCH.toString()), TEST_TOKEN)
    return AuthService(repository)
}

internal fun ApplicationTestBuilder.signedInClient(): HttpClient = createClient {
    defaultRequest { bearerAuth(TEST_TOKEN) }
}

internal class MemoryAuthRepository : AuthRepository {
    private val accounts = linkedMapOf<String, Account>()
    private val sessions = linkedMapOf<String, Pair<String, Instant>>()

    fun seed(user: User, token: String) {
        accounts[user.username] = Account(user, "unused")
        sessions[tokenHash(token)] = user.id to Instant.parse("2099-01-01T00:00:00Z")
    }

    override suspend fun create(username: String, passwordHash: String): User? {
        if (accounts.containsKey(username)) return null
        val user = User(UUID.randomUUID().toString(), username, Instant.now().toString())
        accounts[username] = Account(user, passwordHash)
        return user
    }

    override suspend fun find(username: String): Account? = accounts[username]

    override suspend fun saveSession(tokenHash: String, userId: String, expiresAt: Instant) {
        sessions[tokenHash] = userId to expiresAt
    }

    override suspend fun sessionUser(tokenHash: String, now: Instant): User? {
        val session = sessions[tokenHash] ?: return null
        if (!session.second.isAfter(now)) return null
        return accounts.values.firstOrNull { it.user.id == session.first }?.user
    }

    override suspend fun deleteSession(tokenHash: String) {
        sessions.remove(tokenHash)
    }
}

internal class MemoryProjectRepository : ProjectRepository {
    private val projects = linkedMapOf<String, Project>()

    override suspend fun create(name: String, ownerId: String): Project {
        val project = Project(UUID.randomUUID().toString(), name, Instant.now().toString(), ownerId)
        projects[project.id] = project
        return project
    }

    override suspend fun findAll(ownerId: String): List<Project> = projects.values.filter { it.ownerId == ownerId }.reversed()

    fun seed(project: Project) {
        projects[project.id] = project
    }

    fun remove(id: String): Boolean = projects.remove(id) != null

    override suspend fun rename(id: String, ownerId: String, name: String): Project? {
        val current = projects[id]?.takeIf { it.ownerId == ownerId } ?: return null
        return current.copy(name = name).also { projects[id] = it }
    }

    override suspend fun findById(id: String): Project? = projects[id]
}
