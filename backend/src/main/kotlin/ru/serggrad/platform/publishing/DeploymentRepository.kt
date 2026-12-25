package ru.serggrad.platform.publishing

import ru.serggrad.platform.api.Deployment
import ru.serggrad.platform.api.DeploymentVersion

internal fun Deployment.version(isActive: Boolean) = DeploymentVersion(id, projectId, createdAt, fileCount, totalBytes, isActive)

interface DeploymentRepository {
    suspend fun publish(deployment: Deployment)
    suspend fun active(projectId: String): Deployment?
    suspend fun history(projectId: String): List<DeploymentVersion>
    suspend fun findById(projectId: String, deploymentId: String): Deployment?
    suspend fun activate(projectId: String, deploymentId: String): Deployment?
    suspend fun deleteVersion(projectId: String, deploymentId: String): Boolean
    suspend fun deleteProject(projectId: String): Boolean
    suspend fun storedIds(): Set<String>
}
