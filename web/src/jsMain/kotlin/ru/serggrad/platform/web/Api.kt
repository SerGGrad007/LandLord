package ru.serggrad.platform.web

import kotlinx.browser.window
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.w3c.files.File
import org.w3c.xhr.XMLHttpRequest
import ru.serggrad.platform.api.ActivatePublicationRequest
import ru.serggrad.platform.api.ApiError
import ru.serggrad.platform.api.AuthResponse
import ru.serggrad.platform.api.CreateProjectRequest
import ru.serggrad.platform.api.CredentialsRequest
import ru.serggrad.platform.api.DeploymentVersion
import ru.serggrad.platform.api.Project
import ru.serggrad.platform.api.Publication
import ru.serggrad.platform.api.RenameProjectRequest
import ru.serggrad.platform.api.User
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

class Api {
    private val json = Json {
        ignoreUnknownKeys = true
    }

    suspend fun register(username: String, password: String): AuthResponse = decode(
        request(
            "POST",
            "/api/auth/register",
            body = json.encodeToString(CredentialsRequest(username, password)),
            contentType = "application/json",
        ),
    )

    suspend fun login(username: String, password: String): AuthResponse = decode(
        request(
            "POST",
            "/api/auth/login",
            body = json.encodeToString(CredentialsRequest(username, password)),
            contentType = "application/json",
        ),
    )

    suspend fun me(): User = decode(request("GET", "/api/auth/me"))

    suspend fun logout() {
        request("POST", "/api/auth/logout")
    }

    suspend fun projects(): List<Project> = decode(request("GET", "/api/projects"))

    suspend fun create(name: String): Project = decode(
        request(
            "POST",
            "/api/projects",
            body = json.encodeToString(CreateProjectRequest(name)),
            contentType = "application/json",
        ),
    )

    suspend fun rename(projectId: String, name: String): Project = decode(
        request(
            "PATCH",
            "/api/projects/$projectId",
            body = json.encodeToString(RenameProjectRequest(name)),
            contentType = "application/json",
        ),
    )

    suspend fun deleteProject(projectId: String) {
        request("DELETE", "/api/projects/$projectId")
    }

    suspend fun deleteVersion(projectId: String, deploymentId: String) {
        request("DELETE", "/api/projects/$projectId/deployments/$deploymentId")
    }

    suspend fun history(projectId: String): List<DeploymentVersion> = decode(request("GET", "/api/projects/$projectId/deployments"))

    suspend fun publication(projectId: String): Publication? = try {
        decode<Publication>(request("GET", "/api/projects/$projectId/publication"))
    } catch (error: ApiException) {
        if (error.status == 404 && error.code == "NOT_PUBLISHED") null else throw error
    }

    suspend fun upload(projectId: String, file: File, progress: (Int) -> Unit): Publication = decode(
        request(
            "POST",
            "/api/projects/$projectId/deployments",
            file = file,
            contentType = "application/zip",
            progress = progress,
        ),
    )

    suspend fun activate(projectId: String, deploymentId: String): Publication = decode(
        request(
            "PUT",
            "/api/projects/$projectId/publication",
            body = json.encodeToString(ActivatePublicationRequest(deploymentId)),
            contentType = "application/json",
        ),
    )

    private inline fun <reified T> decode(text: String): T = try {
        json.decodeFromString<T>(text)
    } catch (_: SerializationException) {
        throw ApiException(0, "INVALID_RESPONSE")
    }

    private suspend fun request(
        method: String,
        path: String,
        body: String? = null,
        file: File? = null,
        contentType: String? = null,
        progress: ((Int) -> Unit)? = null,
    ): String = suspendCoroutine { continuation ->
        val xhr = XMLHttpRequest()
        xhr.open(method, path)
        xhr.timeout = 120_000
        xhr.setRequestHeader("Accept", "application/json")
        AuthSession.token?.let { xhr.setRequestHeader("Authorization", "Bearer $it") }
        if (contentType != null) xhr.setRequestHeader("Content-Type", contentType)
        xhr.onload = {
            if (xhr.status.toInt() in 200..299) {
                continuation.resume(xhr.responseText)
            } else {
                val code = try {
                    json.decodeFromString<ApiError>(xhr.responseText).code
                } catch (_: SerializationException) {
                    "HTTP_ERROR"
                }
                if (xhr.status.toInt() == 401 && code == "UNAUTHENTICATED") {
                    AuthSession.clear()
                    window.location.reload()
                }
                continuation.resumeWithException(ApiException(xhr.status.toInt(), code))
            }
        }
        xhr.onerror = { continuation.resumeWithException(ApiException(0, "NETWORK_ERROR")) }
        xhr.ontimeout = { continuation.resumeWithException(ApiException(0, "TIMEOUT")) }
        xhr.upload.onprogress = { event ->
            val loaded = event.loaded.toDouble()
            val total = event.total.toDouble()

            if (event.lengthComputable && total > 0.0) {
                progress?.invoke(
                    (loaded * 100.0 / total).toInt().coerceIn(0, 100),
                )
            }
        }
        if (file != null) xhr.send(file) else xhr.send(body)
    }
}
