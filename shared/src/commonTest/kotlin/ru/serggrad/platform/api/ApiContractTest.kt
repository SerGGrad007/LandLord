package ru.serggrad.platform.api

import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ApiContractTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun publicationPreservesNestedDeploymentAndIntegerSize() {
        val response = """
            {
              "deployment": {
                "id": "version-1",
                "projectId": "project-1",
                "createdAt": "2026-12-24T10:00:00Z",
                "fileCount": 3,
                "totalBytes": 9007199254740993
              },
              "url": "http://localhost:8081/sites/project-1/"
            }
        """.trimIndent()

        val publication = json.decodeFromString<Publication>(response)

        assertEquals("version-1", publication.deployment.id)
        assertEquals("project-1", publication.deployment.projectId)
        assertEquals(9007199254740993L, publication.deployment.totalBytes)
        assertEquals("http://localhost:8081/sites/project-1/", publication.url)
    }

    @Test
    fun historyAcceptsAdditionalFieldsButRequiresCurrentContract() {
        val response = """
            [{
              "id": "version-1",
              "projectId": "project-1",
              "createdAt": "2026-12-24T10:00:00Z",
              "fileCount": 3,
              "totalBytes": 1024,
              "isActive": true,
              "futureField": "ignored"
            }]
        """.trimIndent()

        val history = json.decodeFromString<List<DeploymentVersion>>(response)

        assertEquals(1, history.size)
        assertTrue(history.single().isActive)
        assertEquals(1024L, history.single().totalBytes)
        assertFailsWith<SerializationException> {
            json.decodeFromString<List<DeploymentVersion>>("""[{"id":"version-1"}]""")
        }
    }

    @Test
    fun requestsKeepExistingFieldNamesAndEscapeUserText() {
        val name = "Сайт \"Фотограф\"\nПортфолио"
        val encoded = json.encodeToString(CreateProjectRequest(name))

        assertEquals(
            json.parseToJsonElement("""{"name":"Сайт \"Фотограф\"\nПортфолио"}"""),
            json.parseToJsonElement(encoded),
        )
        assertEquals(name, json.decodeFromString<CreateProjectRequest>(encoded).name)
        assertEquals(
            """{"deploymentId":"version-1"}""",
            json.encodeToString(ActivatePublicationRequest("version-1")),
        )
    }
}
