package ru.serggrad.platform.project

import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import ru.serggrad.platform.api.ApiError
import ru.serggrad.platform.api.CreateProjectRequest

private val projectIdPattern = Regex(
    "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"
)

fun Route.projectRoutes(repository: ProjectRepository) {
    route("/api/projects") {
        post {
            val request = call.receive<CreateProjectRequest>()
            val name = request.name.trim()
            if (name.length !in 1..80) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    ApiError("INVALID_NAME", "Project name must contain 1 to 80 characters"),
                )
                return@post
            }
            val project = repository.create(name)
            call.response.headers.append(HttpHeaders.Location, "/api/projects/${project.id}")
            call.respond(HttpStatusCode.Created, project)
        }
        get {
            call.respond(repository.findAll())
        }
        get("/{id}") {
            val id = call.parameters["id"].orEmpty()
            if (!projectIdPattern.matches(id)) {
                call.respond(HttpStatusCode.BadRequest, ApiError("INVALID_ID", "Project ID must be a UUID"))
                return@get
            }
            val project = repository.findById(id.lowercase())
            if (project == null) {
                call.respond(HttpStatusCode.NotFound, ApiError("PROJECT_NOT_FOUND", "Project not found"))
            } else {
                call.respond(project)
            }
        }
    }
}
