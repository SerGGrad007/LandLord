package ru.serggrad.platform.web

import kotlinx.browser.window
import org.w3c.files.File

class DashboardEvents(
    private val state: DashboardState,
    private val view: DashboardView,
    private val actions: DashboardActions,
) {
    fun bind() {
        element("skip-content").addEventListener("click", { event ->
            event.preventDefault()
            element("workspace").focus()
        })
        element("create-form").addEventListener("submit", { event ->
            event.preventDefault()
            actions.create(input("project-name").value)
        })
        input("project-search").addEventListener("input", { actions.search(input("project-search").value) })
        button("refresh-projects").onclick = { actions.refreshProjects() }
        button("refresh-detail").onclick = { state.selectedId?.let { actions.select(it, false) } }
        button("rename-project").onclick = { view.confirmRename() }
        button("delete-project").onclick = { view.confirmDeleteProject() }
        button("choose-file").onclick = { input("zip-file").click() }
        input("zip-file").addEventListener("change", { actions.chooseFile(input("zip-file").files?.item(0)) })
        button("clear-file").onclick = { actions.chooseFile(null) }
        element("upload-form").addEventListener("submit", { event ->
            event.preventDefault()
            actions.upload()
        })
        button("copy-url").onclick = { view.copyUrl() }
        button("cancel-activation").onclick = { element("activation-dialog").asDynamic().close() }
        element("activation-form").addEventListener("submit", { event ->
            event.preventDefault()
            val version = state.pendingActivation
            state.pendingActivation = null
            element("activation-dialog").asDynamic().close()
            if (version != null) actions.activate(version)
        })
        element("activation-dialog").addEventListener("close", { state.pendingActivation = null })
        val dropZone = element("drop-zone")
        dropZone.addEventListener("dragover", { event ->
            event.preventDefault()
            if (state.canChange) dropZone.classList.add("drag-over")
        })
        dropZone.addEventListener("dragleave", { dropZone.classList.remove("drag-over") })
        dropZone.addEventListener("drop", { event ->
            event.preventDefault()
            dropZone.classList.remove("drag-over")
            if (state.canChange) {
                val files = event.asDynamic().dataTransfer.files
                if ((files.length as Int) == 1) {
                    actions.chooseFile(files.item(0) as File)
                } else {
                    view.uploadError("Выберите один ZIP-архив.")
                }
            }
        })
        window.addEventListener("dragover", { it.preventDefault() })
        window.addEventListener("drop", { it.preventDefault() })
        window.addEventListener("hashchange", {
            if (!state.busy && !state.loadingProjects) {
                val id = window.location.hash.removePrefix("#")
                if (state.projects.any { it.id == id } && state.selectedId != id) actions.select(id)
            }
        })
    }
}
