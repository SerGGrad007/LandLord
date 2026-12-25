package ru.serggrad.platform.api

import kotlinx.serialization.Serializable

@Serializable
data class Project(
    val id: String,
    val name: String,
    val createdAt: String,
    val ownerId: String? = null,
)

@Serializable
data class CreateProjectRequest(val name: String)

@Serializable
data class RenameProjectRequest(val name: String)
