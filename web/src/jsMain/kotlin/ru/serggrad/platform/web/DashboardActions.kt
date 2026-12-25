package ru.serggrad.platform.web

import org.w3c.files.File
import ru.serggrad.platform.api.DeploymentVersion

interface DashboardActions {
    fun refreshProjects()
    fun select(id: String, focus: Boolean = true)
    fun search(query: String)
    fun create(name: String)
    fun chooseFile(file: File?)
    fun upload()
    fun activate(version: DeploymentVersion)
    fun rename(id: String, name: String)
    fun deleteProject(id: String)
    fun deleteVersion(version: DeploymentVersion)
}
