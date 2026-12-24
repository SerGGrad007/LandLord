package ru.serggrad.platform.api

import kotlinx.serialization.Serializable

@Serializable
data class Project(
    val id: String,
    val name: String,
    val createdAt: String,
)

@Serializable
data class CreateProjectRequest(val name: String)
