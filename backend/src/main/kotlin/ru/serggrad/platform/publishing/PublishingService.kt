package ru.serggrad.platform.publishing

import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.jvm.javaio.toInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import ru.serggrad.platform.api.Deployment
import ru.serggrad.platform.api.DeploymentVersion
import ru.serggrad.platform.api.Publication
import ru.serggrad.platform.project.ProjectRepository

class PublishingService(
    private val projects: ProjectRepository,
    val deployments: DeploymentRepository,
    val storage: SiteStorage,
    private val siteBaseUrl: String,
) {
    private val uploads = Semaphore(2)

    suspend fun publish(projectId: String, content: ByteReadChannel): Publication {
        if (projects.findById(projectId) == null) {
            throw PublishingException(404, "PROJECT_NOT_FOUND", "Project not found")
        }
        if (!uploads.tryAcquire()) throw PublishingException(429, "UPLOAD_BUSY", "Try again after another upload finishes")
        try {
            val deployment = withContext(Dispatchers.IO) {
                content.toInputStream().use { storage.importZip(projectId, it) }
            }
            deployments.publish(deployment)
            return publication(deployment)
        } finally {
            uploads.release()
        }
    }

    suspend fun current(projectId: String): Publication? = deployments.active(projectId)?.let(::publication)

    suspend fun history(projectId: String): List<DeploymentVersion> {
        requireProject(projectId)
        return deployments.history(projectId)
    }

    suspend fun activate(projectId: String, deploymentId: String): Publication {
        requireProject(projectId)
        val deployment = deployments.findById(projectId, deploymentId)
            ?: throw PublishingException(404, "DEPLOYMENT_NOT_FOUND", "Deployment not found in this project")
        val available = withContext(Dispatchers.IO) { storage.isAvailable(deployment) }
        if (!available) {
            throw PublishingException(409, "DEPLOYMENT_FILES_UNAVAILABLE", "Deployment files are missing or incomplete")
        }
        val activated = deployments.activate(projectId, deploymentId)
            ?: throw PublishingException(404, "DEPLOYMENT_NOT_FOUND", "Deployment not found in this project")
        return publication(activated)
    }

    private suspend fun requireProject(projectId: String) {
        if (projects.findById(projectId) == null) {
            throw PublishingException(404, "PROJECT_NOT_FOUND", "Project not found")
        }
    }

    private fun publication(deployment: Deployment) = Publication(
        deployment,
        "${siteBaseUrl.trimEnd('/')}/sites/${deployment.projectId}/",
    )
}
