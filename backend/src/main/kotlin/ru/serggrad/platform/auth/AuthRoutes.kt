package ru.serggrad.platform.auth

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.contentType
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.utils.io.jvm.javaio.toInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import ru.serggrad.platform.api.CredentialsRequest
import ru.serggrad.platform.api.Project
import ru.serggrad.platform.api.User
import ru.serggrad.platform.project.ProjectRepository

fun Route.authRoutes(auth: AuthService) {
    val attempts = LoginAttempts()
    route("/api/auth") {
        post("/register") {
            attempts.check(call.request.local.remoteHost)
            call.response.headers.append(HttpHeaders.CacheControl, "no-store")
            call.respond(HttpStatusCode.Created, auth.register(call.credentials()))
        }
        post("/login") {
            attempts.check(call.request.local.remoteHost)
            call.response.headers.append(HttpHeaders.CacheControl, "no-store")
            call.respond(auth.login(call.credentials()))
        }
        get("/me") {
            call.respond(call.requireUser(auth))
        }
        post("/logout") {
            call.response.headers.append(HttpHeaders.CacheControl, "no-store")
            auth.logout(call.bearerToken())
            call.respond(HttpStatusCode.NoContent)
        }
    }
}

suspend fun ApplicationCall.requireUser(auth: AuthService): User {
    response.headers.append(HttpHeaders.CacheControl, "no-store")
    return auth.user(bearerToken())
}

suspend fun ProjectRepository.requireOwner(projectId: String, userId: String): Project {
    val project = findById(projectId)
    if (project == null || project.ownerId != userId) {
        throw AuthException(404, "PROJECT_NOT_FOUND", "Project not found")
    }
    return project
}

private fun ApplicationCall.bearerToken(): String {
    val header = request.headers[HttpHeaders.Authorization] ?: unauthorized()
    if (!header.startsWith("Bearer ", ignoreCase = true)) unauthorized()
    return header.substring(7)
}

private suspend fun ApplicationCall.credentials(): CredentialsRequest {
    if (request.contentType().withoutParameters() != ContentType.Application.Json) {
        throw AuthException(415, "UNSUPPORTED_MEDIA_TYPE", "Send application/json")
    }
    val channel = receiveChannel()
    val bytes = withContext(Dispatchers.IO) { channel.toInputStream().use { it.readNBytes(8193) } }
    if (bytes.size > 8192) throw AuthException(413, "AUTH_BODY_TOO_LARGE", "Request is too large")
    return try {
        Json.decodeFromString<CredentialsRequest>(bytes.toString(Charsets.UTF_8))
    } catch (_: SerializationException) {
        throw AuthException(400, "INVALID_REQUEST", "Malformed credentials")
    }
}

private class LoginAttempts {
    private data class Window(val started: Long, var count: Int)
    private val windows = mutableMapOf<String, Window>()

    @Synchronized
    fun check(address: String) {
        val now = System.nanoTime()
        windows.entries.removeIf { now - it.value.started >= 60_000_000_000L }
        val window = windows[address]
        if (window == null) {
            if (windows.size >= 1024) limited()
            windows[address] = Window(now, 1)
        } else {
            if (window.count >= 20) limited()
            window.count++
        }
    }

    private fun limited(): Nothing = throw AuthException(429, "AUTH_RATE_LIMITED", "Wait a minute before trying again")
}
