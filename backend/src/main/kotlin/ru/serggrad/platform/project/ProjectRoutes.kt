package ru.serggrad.platform.project

import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import ru.serggrad.platform.api.ApiError
import ru.serggrad.platform.api.CreateProjectRequest
import ru.serggrad.platform.api.RenameProjectRequest
import ru.serggrad.platform.auth.AuthService
import ru.serggrad.platform.auth.requireOwner
import ru.serggrad.platform.auth.requireUser
import ru.serggrad.platform.publishing.PublishingException

private val projectIdPattern = Regex(
    "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}",
)

fun Route.projectRoutes(repository: ProjectRepository, auth: AuthService) {
    route("/api/projects") {
        patch("/{id}") {
            val user = call.requireUser(auth)
            val id = call.parameters["id"].orEmpty()
            if (!projectIdPattern.matches(id)) {
                throw PublishingException(400, "INVALID_ID", "Project ID must be a UUID")
            }
            repository.requireOwner(id.lowercase(), user.id)
            val name = call.receive<RenameProjectRequest>().name.trim()
            if (name.length !in 1..80) {
                throw PublishingException(400, "INVALID_NAME", "Project name must contain 1 to 80 characters")
            }
            val project = repository.rename(id.lowercase(), user.id, name)
                ?: throw PublishingException(404, "PROJECT_NOT_FOUND", "Project not found")
            call.respond(project)
        }
        post {
            val user = call.requireUser(auth)
            val request = call.receive<CreateProjectRequest>()
            val name = request.name.trim()
            if (name.length !in 1..80) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    ApiError("INVALID_NAME", "Project name must contain 1 to 80 characters"),
                )
                return@post
            }
            val project = repository.create(name, user.id)
            call.response.headers.append(HttpHeaders.Location, "/api/projects/${project.id}")
            call.respond(HttpStatusCode.Created, project)
        }
        get {
            val user = call.requireUser(auth)
            call.respond(repository.findAll(user.id))
        }
        get("/{id}") {
            val user = call.requireUser(auth)
            val id = call.parameters["id"].orEmpty()
            if (!projectIdPattern.matches(id)) {
                call.respond(HttpStatusCode.BadRequest, ApiError("INVALID_ID", "Project ID must be a UUID"))
                return@get
            }
            call.respond(repository.requireOwner(id.lowercase(), user.id))
        }
    }
}
