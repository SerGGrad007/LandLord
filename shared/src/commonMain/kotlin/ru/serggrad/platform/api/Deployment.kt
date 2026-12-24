package ru.serggrad.platform.api

import kotlinx.serialization.Serializable

@Serializable
data class Deployment(
    val id: String,
    val projectId: String,
    val createdAt: String,
    val fileCount: Int,
    val totalBytes: Long,
)

@Serializable
data class DeploymentVersion(
    val id: String,
    val projectId: String,
    val createdAt: String,
    val fileCount: Int,
    val totalBytes: Long,
    val isActive: Boolean,
)

@Serializable
data class Publication(val deployment: Deployment, val url: String)

@Serializable
data class ActivatePublicationRequest(val deploymentId: String)
