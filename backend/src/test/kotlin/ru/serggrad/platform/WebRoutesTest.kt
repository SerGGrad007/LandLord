package ru.serggrad.platform

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import org.junit.jupiter.api.Tag
import ru.serggrad.platform.api.Project
import ru.serggrad.platform.project.ProjectRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WebRoutesTest {
    private val projects = object : ProjectRepository {
        override suspend fun create(name: String, ownerId: String): Project = error("Not used")
        override suspend fun findAll(ownerId: String): List<Project> = emptyList()
        override suspend fun findById(id: String): Project? = null
        override suspend fun rename(id: String, ownerId: String, name: String): Project? = null
    }

    @Test
    fun `management page and stylesheet are served alongside the API`() = testApplication {
        val signedIn = signedInClient()
        application { module(projects, auth = testAuth()) }
        val page = client.get("/")
        assertEquals(HttpStatusCode.OK, page.status)
        assertEquals(ContentType.Text.Html, page.contentType()?.withoutParameters())
        assertTrue(page.bodyAsText().contains("id=\"project-list\""))
        assertTrue(page.bodyAsText().contains("src=\"/web.js\""))
        val css = client.get("/styles.css")
        assertEquals(HttpStatusCode.OK, css.status)
        assertTrue(css.bodyAsText().contains(".app-layout"))
        assertEquals("[]", signedIn.get("/api/projects").bodyAsText())
        assertEquals("OK", client.get("/health").bodyAsText())
    }

    @Test
    @Tag("web-distribution")
    fun `compiled browser bundle is packaged with the backend`() = testApplication {
        application { module(projects, auth = testAuth()) }
        val script = client.get("/web.js")
        assertEquals(HttpStatusCode.OK, script.status)
        assertTrue(script.contentType()?.contentSubtype?.contains("javascript") == true)
        assertTrue(script.bodyAsText().isNotBlank())
    }

    @Test
    fun `unknown routes and private resources do not fall back to the management page`() = testApplication {
        application { module(projects, auth = testAuth()) }
        for (path in listOf("/missing.js", "/api/unknown", "/db/001-create-projects.sql", "/PRODUCT.md", "/data")) {
            assertEquals(HttpStatusCode.NotFound, client.get(path).status, path)
        }
    }
}
