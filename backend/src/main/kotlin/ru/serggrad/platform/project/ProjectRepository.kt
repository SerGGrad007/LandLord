package ru.serggrad.platform.project

import ru.serggrad.platform.api.Project

interface ProjectRepository {
    suspend fun create(name: String, ownerId: String): Project
    suspend fun findAll(ownerId: String): List<Project>
    suspend fun findById(id: String): Project?
    suspend fun rename(id: String, ownerId: String, name: String): Project?
}
