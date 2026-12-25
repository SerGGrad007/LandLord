package ru.serggrad.platform

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.application.log
import io.ktor.server.engine.embeddedServer
import io.ktor.server.http.content.staticResources
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.ContentTransformationException
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import ru.serggrad.platform.api.ApiError
import ru.serggrad.platform.auth.AuthException
import ru.serggrad.platform.auth.AuthService
import ru.serggrad.platform.auth.PostgresAuthRepository
import ru.serggrad.platform.auth.authRoutes
import ru.serggrad.platform.database.DatabaseConfig
import ru.serggrad.platform.project.PostgresProjectRepository
import ru.serggrad.platform.project.ProjectRepository
import ru.serggrad.platform.project.projectRoutes
import ru.serggrad.platform.publishing.*
import java.nio.file.Path

fun main() {
    val host = System.getenv("HOST") ?: "127.0.0.1"
    val portText = System.getenv("PORT") ?: "8080"
    val port = portText.toIntOrNull()
    require(port != null && port in 1..65535) {
        "PORT must be an integer between 1 and 65535"
    }

    val sitePort = (System.getenv("SITE_PORT") ?: "8081").toIntOrNull()
    require(sitePort != null && sitePort in 1..65535 && sitePort != port) {
        "SITE_PORT must be between 1 and 65535 and different from PORT"
    }
    val dataDirectory = Path.of(System.getenv("DATA_DIR") ?: "data")
    StorageLease(dataDirectory).use {
        DatabaseConfig.fromEnvironment().createDataSource().use { database ->
            val connect = { database.connection }
            val projects = PostgresProjectRepository(connect).also { it.initialize() }
            val auth = AuthService(PostgresAuthRepository(connect))
            val deployments = CachedDeploymentRepository(PostgresDeploymentRepository(connect).also { it.initialize() })
            val service = PublishingService(
                projects,
                deployments,
                SiteStorage(dataDirectory),
                System.getenv("SITE_BASE_URL") ?: "http://localhost:$sitePort",
            )
            val sites = embeddedServer(Netty, host = host, port = sitePort) { siteModule(service) }
            val api = embeddedServer(Netty, host = host, port = port) { module(projects, service, auth) }
            val maintenance = startStorageMaintenance(service)
            try {
                sites.start(wait = false)
                api.start(wait = true)
            } finally {
                try {
                    api.stop(1000, 3000)
                } finally {
                    try {
                        sites.stop(1000, 3000)
                    } finally {
                        runBlocking { maintenance.cancelAndJoin() }
                    }
                }
            }
        }
    }
}

fun Application.module(repository: ProjectRepository, publishing: PublishingService? = null, auth: AuthService) {
    install(ContentNegotiation) { json() }
    install(StatusPages) {
        exception<AuthException> { call, cause ->
            if (cause.status == 401) call.response.headers.append("WWW-Authenticate", "Bearer")
            if (cause.status == 429) call.response.headers.append("Retry-After", "60")
            call.respond(HttpStatusCode.fromValue(cause.status), ApiError(cause.code, cause.message.orEmpty()))
        }
        exception<PublishingException> { call, cause ->
            call.respond(HttpStatusCode.fromValue(cause.status), ApiError(cause.code, cause.message.orEmpty()))
        }
        exception<BadRequestException> { call, _ ->
            call.respond(HttpStatusCode.BadRequest, ApiError("INVALID_REQUEST", "Malformed JSON or missing required fields"))
        }
        exception<ContentTransformationException> { call, _ ->
            call.respond(HttpStatusCode.UnsupportedMediaType, ApiError("UNSUPPORTED_MEDIA_TYPE", "Use Content-Type: application/json"))
        }
        exception<Exception> { call, cause ->
            if (cause is CancellationException) throw cause
            this@module.log.error("Request failed", cause)
            call.respond(HttpStatusCode.InternalServerError, ApiError("INTERNAL_ERROR", "An internal server error occurred"))
        }
    }
    routing {
        get("/health") {
            call.respondText("OK", ContentType.Text.Plain)
        }
        authRoutes(auth)
        projectRoutes(repository, auth)
        if (publishing != null) publishingRoutes(publishing, repository, auth)
        staticResources("/", "web")
    }
}
