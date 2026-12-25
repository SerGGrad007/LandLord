package ru.serggrad.platform.publishing

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.application.log
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.path
import io.ktor.server.response.respondFile
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun Application.siteModule(service: PublishingService) {
    install(StatusPages) {
        exception<Exception> { call, cause ->
            if (cause is CancellationException) throw cause
            this@siteModule.log.error("Serving a site failed", cause)
            call.respondText("Site unavailable", status = HttpStatusCode.InternalServerError)
        }
    }
    routing {
        get("/sites/{id}") {
            val id = canonicalUuid(call.parameters["id"].orEmpty())
            if (id == null) {
                call.respondText("Not found", status = HttpStatusCode.NotFound)
            } else {
                call.respondRedirect("/sites/$id/")
            }
        }
        get("/sites/{id}/{path...}") {
            val id = canonicalUuid(call.parameters["id"].orEmpty())
            val deployment = id?.let { service.deployments.active(it) }
            val path = call.parameters.getAll("path")?.joinToString("/").orEmpty().trimEnd('/')
            val file = deployment?.let { withContext(Dispatchers.IO) { service.storage.file(it.id, path) } }
            if (file == null) {
                call.respondText("Not found", status = HttpStatusCode.NotFound)
                return@get
            }
            if (file.fileName.toString() == "index.html" && !path.endsWith("index.html") && !call.request.path().endsWith('/')) {
                call.respondRedirect(call.request.path() + "/")
                return@get
            }
            call.response.headers.append("Cache-Control", "no-store")
            call.response.headers.append("X-Content-Type-Options", "nosniff")
            call.response.headers.append("Access-Control-Allow-Origin", "*")
            call.response.headers.append("Content-Security-Policy", "sandbox allow-scripts")
            call.respondFile(file.toFile())
        }
    }
}
