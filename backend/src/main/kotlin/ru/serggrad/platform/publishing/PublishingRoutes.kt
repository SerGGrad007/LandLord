package ru.serggrad.platform.publishing

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.contentType
import io.ktor.server.request.receive
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import ru.serggrad.platform.api.ActivatePublicationRequest
import ru.serggrad.platform.auth.AuthService
import ru.serggrad.platform.auth.requireOwner
import ru.serggrad.platform.auth.requireUser
import ru.serggrad.platform.project.ProjectRepository

fun Route.publishingRoutes(service: PublishingService, projects: ProjectRepository, auth: AuthService) {
    delete("/api/projects/{id}") {
        val user = call.requireUser(auth)
        val id = canonicalUuid(call.parameters["id"].orEmpty())
            ?: throw PublishingException(400, "INVALID_ID", "Project ID must be a UUID")
        projects.requireOwner(id, user.id)
        service.deleteProject(id)
        call.respond(HttpStatusCode.NoContent)
    }
    delete("/api/projects/{id}/deployments/{deploymentId}") {
        val user = call.requireUser(auth)
        val id = canonicalUuid(call.parameters["id"].orEmpty())
            ?: throw PublishingException(400, "INVALID_ID", "Project ID must be a UUID")
        projects.requireOwner(id, user.id)
        val deploymentId = canonicalUuid(call.parameters["deploymentId"].orEmpty())
            ?: throw PublishingException(400, "INVALID_DEPLOYMENT_ID", "Deployment ID must be a UUID")
        service.deleteVersion(id, deploymentId)
        call.respond(HttpStatusCode.NoContent)
    }
    get("/api/projects/{id}/deployments") {
        val user = call.requireUser(auth)
        val id = canonicalUuid(call.parameters["id"].orEmpty())
            ?: throw PublishingException(400, "INVALID_ID", "Project ID must be a UUID")
        projects.requireOwner(id, user.id)
        call.respond(service.history(id))
    }
    put("/api/projects/{id}/publication") {
        val user = call.requireUser(auth)
        val id = canonicalUuid(call.parameters["id"].orEmpty())
            ?: throw PublishingException(400, "INVALID_ID", "Project ID must be a UUID")
        projects.requireOwner(id, user.id)
        val request = call.receive<ActivatePublicationRequest>()
        val deploymentId = canonicalUuid(request.deploymentId)
            ?: throw PublishingException(400, "INVALID_DEPLOYMENT_ID", "Deployment ID must be a UUID")
        call.respond(service.activate(id, deploymentId))
    }
    post("/api/projects/{id}/deployments") {
        val user = call.requireUser(auth)
        val id = canonicalUuid(call.parameters["id"].orEmpty())
            ?: throw PublishingException(400, "INVALID_ID", "Project ID must be a UUID")
        projects.requireOwner(id, user.id)
        if (call.request.contentType().withoutParameters() != ContentType("application", "zip")) {
            throw PublishingException(415, "UNSUPPORTED_MEDIA_TYPE", "Send the ZIP body with Content-Type: application/zip")
        }
        val length = call.request.headers["Content-Length"]?.toLongOrNull()
        if (length != null && length > service.storage.limits.archiveBytes) {
            throw PublishingException(413, "UPLOAD_LIMIT_EXCEEDED", "Archive exceeds upload limits")
        }
        call.respond(HttpStatusCode.Created, service.publish(id, call.receiveChannel()))
    }
    get("/api/projects/{id}/publication") {
        val user = call.requireUser(auth)
        val id = canonicalUuid(call.parameters["id"].orEmpty())
            ?: throw PublishingException(400, "INVALID_ID", "Project ID must be a UUID")
        projects.requireOwner(id, user.id)
        val publication = service.current(id)
            ?: throw PublishingException(404, "NOT_PUBLISHED", "Project has no published site")
        call.respond(publication)
    }
}
