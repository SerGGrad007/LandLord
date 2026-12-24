package ru.serggrad.platform.project

import ru.serggrad.platform.api.Project

interface ProjectRepository {
    suspend fun create(name: String): Project
    suspend fun findAll(): List<Project>
    suspend fun findById(id: String): Project?
}
