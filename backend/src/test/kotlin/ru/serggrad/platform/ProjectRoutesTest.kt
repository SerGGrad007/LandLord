package ru.serggrad.platform

import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.server.testing.testApplication
import java.time.Instant
import java.util.UUID
import kotlin.test.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import ru.serggrad.platform.api.ApiError
import ru.serggrad.platform.api.CreateProjectRequest
import ru.serggrad.platform.api.Project
import ru.serggrad.platform.project.*

class ProjectRoutesTest {
    @Test
    fun `create list and fetch a project through HTTP`() = testApplication {
        application { module(MemoryProjectRepository()) }
        assertEquals("OK", client.get("/health").bodyAsText())
        assertEquals("[]", client.get("/api/projects").bodyAsText())
        val response = client.post("/api/projects") {
            contentType(ContentType.Application.Json)
            setBody(Json.encodeToString(CreateProjectRequest("  Моё портфолио  ")))
        }
        assertEquals(HttpStatusCode.Created, response.status)
        val project = Json.decodeFromString<Project>(response.bodyAsText())
        assertEquals("Моё портфолио", project.name)
        UUID.fromString(project.id)
        Instant.parse(project.createdAt)
        assertEquals("/api/projects/${project.id}", response.headers[HttpHeaders.Location])
        val fetched = client.get("/api/projects/${project.id}")
        assertEquals(HttpStatusCode.OK, fetched.status)
        assertEquals(project, Json.decodeFromString<Project>(fetched.bodyAsText()))
        assertEquals(listOf(project), Json.decodeFromString<List<Project>>(client.get("/api/projects").bodyAsText()))
    }

    @Test
    fun `invalid names and malformed JSON do not create projects`() = testApplication {
        application { module(MemoryProjectRepository()) }
        for (name in listOf("", "   ", "x".repeat(81))) {
            val response = client.post("/api/projects") {
                contentType(ContentType.Application.Json)
                setBody(Json.encodeToString(CreateProjectRequest(name)))
            }
            assertEquals(HttpStatusCode.BadRequest, response.status)
            assertEquals("INVALID_NAME", Json.decodeFromString<ApiError>(response.bodyAsText()).code)
        }
        for (body in listOf("{", "{}", "{\"name\":null}")) {
            val response = client.post("/api/projects") {
                contentType(ContentType.Application.Json)
                setBody(body)
            }
            assertEquals(HttpStatusCode.BadRequest, response.status)
            assertEquals("INVALID_REQUEST", Json.decodeFromString<ApiError>(response.bodyAsText()).code)
        }
        assertEquals("[]", client.get("/api/projects").bodyAsText())
    }

    @Test
    fun `wrong content type is rejected`() = testApplication {
        application { module(MemoryProjectRepository()) }
        val response = client.post("/api/projects") {
            contentType(ContentType.Text.Plain)
            setBody("{\"name\":\"demo\"}")
        }
        assertEquals(HttpStatusCode.UnsupportedMediaType, response.status)
        assertEquals("UNSUPPORTED_MEDIA_TYPE", Json.decodeFromString<ApiError>(response.bodyAsText()).code)
    }

    @Test
    fun `invalid and missing project IDs return different errors`() = testApplication {
        application { module(MemoryProjectRepository()) }
        val invalid = client.get("/api/projects/not-a-uuid")
        assertEquals(HttpStatusCode.BadRequest, invalid.status)
        assertEquals("INVALID_ID", Json.decodeFromString<ApiError>(invalid.bodyAsText()).code)
        val missing = client.get("/api/projects/${UUID.randomUUID()}")
        assertEquals(HttpStatusCode.NotFound, missing.status)
        assertEquals("PROJECT_NOT_FOUND", Json.decodeFromString<ApiError>(missing.bodyAsText()).code)
    }

    @Test
    fun `maximum length and duplicate display names are allowed`() = testApplication {
        application { module(MemoryProjectRepository()) }
        val ids = mutableListOf<String>()
        repeat(2) {
            val response = client.post("/api/projects") {
                contentType(ContentType.Application.Json)
                setBody(Json.encodeToString(CreateProjectRequest("x".repeat(80))))
            }
            assertEquals(HttpStatusCode.Created, response.status)
            ids += Json.decodeFromString<Project>(response.bodyAsText()).id
        }
        assertNotEquals(ids[0], ids[1])
    }

    @Test
    fun `internal errors do not leak implementation details`() = testApplication {
        val brokenRepository = object : ProjectRepository by MemoryProjectRepository() {
            override suspend fun findAll(): List<Project> = error("private-database-detail")
        }
        application { module(brokenRepository) }
        val response = client.get("/api/projects")
        assertEquals(HttpStatusCode.InternalServerError, response.status)
        assertEquals("INTERNAL_ERROR", Json.decodeFromString<ApiError>(response.bodyAsText()).code)
        assertFalse(response.bodyAsText().contains("private-database-detail"))
    }
}

private class MemoryProjectRepository : ProjectRepository {
    private val projects = linkedMapOf<String, Project>()
    override suspend fun create(name: String): Project {
        val project = Project(UUID.randomUUID().toString(), name, Instant.now().toString())
        projects[project.id] = project
        return project
    }
    override suspend fun findAll(): List<Project> = projects.values.toList().reversed()
    override suspend fun findById(id: String): Project? = projects[id]
}
