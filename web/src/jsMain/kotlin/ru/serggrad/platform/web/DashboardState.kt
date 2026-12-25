package ru.serggrad.platform.web

import org.w3c.files.File
import ru.serggrad.platform.api.DeploymentVersion
import ru.serggrad.platform.api.Project
import ru.serggrad.platform.api.Publication

class DashboardState(initialProjectId: String?) {
    var projects = emptyList<Project>()
    var selectedId: String? = initialProjectId?.takeIf { Regex("[0-9a-fA-F-]{36}").matches(it) }
    var query = ""
    var versions = emptyList<DeploymentVersion>()
    var publication: Publication? = null
    var selectedFile: File? = null
    var pendingActivation: DeploymentVersion? = null
    var busy = false
    var loadingProjects = false
    var ready = false
    private var detailGeneration = 0

    val selectedProject: Project? get() = projects.find { it.id == selectedId }
    val canChange: Boolean get() = ready && !busy && !loadingProjects

    fun beginDetail(): Int {
        ready = false
        return ++detailGeneration
    }

    fun acceptsDetail(projectId: String, request: Int): Boolean = request == detailGeneration && projectId == selectedId

    fun clearSelection() {
        selectedId = null
        detailGeneration++
        ready = false
        versions = emptyList()
        publication = null
        selectedFile = null
        pendingActivation = null
    }
}
