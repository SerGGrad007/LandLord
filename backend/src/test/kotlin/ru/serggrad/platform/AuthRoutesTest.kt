package ru.serggrad.platform

import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import ru.serggrad.platform.api.AuthResponse
import ru.serggrad.platform.api.CredentialsRequest
import ru.serggrad.platform.api.User
import ru.serggrad.platform.auth.AuthException
import ru.serggrad.platform.auth.AuthService
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.*

class AuthRoutesTest {
    @Test
    fun `registration login and logout manage a revocable session`() = testApplication {
        val repository = MemoryAuthRepository()
        application { module(MemoryProjectRepository(), auth = AuthService(repository)) }
        val credentials = CredentialsRequest("  Alice  ", "correct horse battery")
        val registered = client.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody(Json.encodeToString(credentials))
        }
        assertEquals(HttpStatusCode.Created, registered.status)
        assertEquals("no-store", registered.headers[HttpHeaders.CacheControl])
        val session = Json.decodeFromString<AuthResponse>(registered.bodyAsText())
        assertEquals("alice", session.user.username)
        assertFalse(registered.bodyAsText().contains("password"))
        assertNotEquals(credentials.password, repository.find("alice")?.passwordHash)
        val me = client.get("/api/auth/me") { bearerAuth(session.token) }
        assertEquals(session.user, Json.decodeFromString<User>(me.bodyAsText()))
        assertEquals(
            HttpStatusCode.Conflict,
            client.post("/api/auth/register") {
                contentType(ContentType.Application.Json)
                setBody(Json.encodeToString(credentials.copy(username = "ALICE")))
            }.status,
        )
        val wrong = client.post("/api/auth/login") {
            contentType(ContentType.Application.Json)
            setBody(Json.encodeToString(credentials.copy(password = "wrong password")))
        }
        val absent = client.post("/api/auth/login") {
            contentType(ContentType.Application.Json)
            setBody(Json.encodeToString(credentials.copy(username = "unknown")))
        }
        assertEquals(HttpStatusCode.Unauthorized, wrong.status)
        assertEquals(wrong.bodyAsText(), absent.bodyAsText())
        val login = client.post("/api/auth/login") {
            contentType(ContentType.Application.Json)
            setBody(Json.encodeToString(credentials))
        }
        assertEquals(HttpStatusCode.OK, login.status)
        val secondSession = Json.decodeFromString<AuthResponse>(login.bodyAsText())
        assertNotEquals(session.token, secondSession.token)
        assertEquals(HttpStatusCode.NoContent, client.post("/api/auth/logout") { bearerAuth(session.token) }.status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/auth/me") { bearerAuth(session.token) }.status)
        assertEquals(HttpStatusCode.OK, client.get("/api/auth/me") { bearerAuth(secondSession.token) }.status)
    }

    @Test
    fun `credentials are validated and large bodies are rejected`() = testApplication {
        application { module(MemoryProjectRepository(), auth = AuthService(MemoryAuthRepository())) }
        for (credentials in listOf(CredentialsRequest("ab", "long enough password"), CredentialsRequest("alice", "short"))) {
            assertEquals(
                HttpStatusCode.BadRequest,
                client.post("/api/auth/register") {
                    contentType(ContentType.Application.Json)
                    setBody(Json.encodeToString(credentials))
                }.status,
            )
        }
        assertEquals(
            HttpStatusCode.PayloadTooLarge,
            client.post("/api/auth/login") {
                contentType(ContentType.Application.Json)
                setBody("x".repeat(8193))
            }.status,
        )
        assertEquals(
            HttpStatusCode.UnsupportedMediaType,
            client.post("/api/auth/login") {
                contentType(ContentType.Text.Plain)
                setBody("{}")
            }.status,
        )
    }

    @Test
    fun `repeated authentication requests are limited`() = testApplication {
        application { module(MemoryProjectRepository(), auth = AuthService(MemoryAuthRepository())) }
        repeat(20) {
            assertEquals(
                HttpStatusCode.BadRequest,
                client.post("/api/auth/login") {
                    contentType(ContentType.Application.Json)
                    setBody("{}")
                }.status,
            )
        }
        val rejected = client.post("/api/auth/login") {
            contentType(ContentType.Application.Json)
            setBody("{}")
        }
        assertEquals(HttpStatusCode.TooManyRequests, rejected.status)
        assertEquals("60", rejected.headers["Retry-After"])
    }

    @Test
    fun `expired sessions cannot authenticate`() = runBlocking {
        val repository = MemoryAuthRepository()
        val start = Instant.parse("2026-12-24T00:00:00Z")
        val auth = AuthService(repository, clock = Clock.fixed(start, ZoneOffset.UTC))
        val session = auth.register(CredentialsRequest("alice", "long enough password"))
        val later = AuthService(repository, clock = Clock.fixed(start.plusSeconds(86400), ZoneOffset.UTC))
        assertEquals(session.user, auth.user(session.token))
        val error = assertFailsWith<AuthException> { later.user(session.token) }
        assertEquals(401, error.status)
    }
}
