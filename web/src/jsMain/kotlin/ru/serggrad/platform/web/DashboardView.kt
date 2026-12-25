package ru.serggrad.platform.web

import kotlinx.browser.window
import ru.serggrad.platform.api.DeploymentVersion
import ru.serggrad.platform.api.Project

class DashboardView(private val state: DashboardState) {
    private val management = ManagementDialog()
    private lateinit var actions: DashboardActions

    fun bind(actions: DashboardActions) {
        this.actions = actions
        DashboardEvents(state, this, actions).bind()
        visible("boot-message", false)
    }

    fun renderProjects() = renderProjectList(state) { actions.select(it) }

    fun renderDetail() = renderPublication(state, ::confirmActivation, ::confirmDeleteVersion)

    fun showProject(project: Project, focus: Boolean) {
        window.history.replaceState(null, "", "#${project.id}")
        text("project-title", project.name)
        text("project-identity", project.id)
        text("project-created", "Создан ${formatDate(project.createdAt)}")
        visible("welcome", false)
        visible("project-detail", true)
        renderProjects()
        if (focus) element("project-title").focus()
    }

    fun clearSelection() {
        visible("project-detail", false)
        visible("welcome", true)
        window.history.replaceState(null, "", window.location.pathname)
        renderFile()
    }

    fun listLoading(show: Boolean) = visible("list-loading", show)

    fun listError(message: String?) {
        text("list-error", message.orEmpty())
        visible("list-error", message != null)
    }

    fun beginDetail() {
        visible("detail-loading", true)
        visible("detail-content", false)
        visible("detail-error", false)
    }

    fun showDetail() {
        renderDetail()
        visible("detail-content", true)
    }

    fun finishDetail() = visible("detail-loading", false)

    fun detailError(message: String) {
        text("detail-error", message)
        visible("detail-error", true)
    }

    fun creating(value: Boolean) = text("create-project", if (value) "Создаём…" else "Создать проект")

    fun createError(message: String?) {
        text("create-error", message.orEmpty())
        visible("create-error", message != null)
        if (message != null) input("project-name").focus()
    }

    fun resetCreationForm() {
        input("project-name").value = ""
        input("project-search").value = ""
    }

    fun renderFile() {
        val file = state.selectedFile
        if (file == null) input("zip-file").value = ""
        text("file-name", file?.name ?: "Бросьте ZIP сюда")
        text("file-size", file?.let { formatBytes(it.size.toDouble()) } ?: "или выберите файл на компьютере")
        text("choose-file", if (file == null) "Выбрать ZIP" else "Заменить файл")
        visible("clear-file", file != null)
    }

    fun uploading(value: Boolean) = visible("upload-progress", value)

    fun uploadProgress(percent: Int) {
        element("upload-meter").asDynamic().value = percent
        text("upload-state", if (percent == 100) "Архив передан. Проверяем и публикуем…" else "Отправляем архив: $percent %")
    }

    fun confirmActivation(version: DeploymentVersion) {
        if (!state.canChange) return
        state.pendingActivation = version
        text("activation-description", "Версия ${version.id.take(8)} от ${formatDate(version.createdAt)} заменит текущий сайт. Ссылка останется прежней; сохранённые версии не удаляются.")
        element("activation-dialog").asDynamic().showModal()
        button("cancel-activation").focus()
    }

    fun confirmRename() {
        if (!state.canChange) return
        state.selectedProject?.let { project ->
            management.rename(project) { name -> actions.rename(project.id, name) }
        }
    }

    fun confirmDeleteProject() {
        if (!state.canChange) return
        state.selectedProject?.let { project ->
            management.deleteProject(project) { actions.deleteProject(project.id) }
        }
    }

    private fun confirmDeleteVersion(version: DeploymentVersion) {
        if (!state.canChange) return
        management.deleteVersion(version) { actions.deleteVersion(version) }
    }

    fun focusHistory() = element(if (state.ready) "history-heading" else "project-title").focus()

    fun copyUrl() {
        val url = state.publication?.url?.let(::safeSiteUrl) ?: return
        val clipboard = window.navigator.asDynamic().clipboard
        if (clipboard == null) {
            notice("Копирование недоступно. Выделите ссылку и скопируйте вручную.", true)
            return
        }
        clipboard.writeText(url).then(
            { _: dynamic -> notice("Ссылка скопирована.") },
            { _: dynamic -> notice("Не удалось скопировать. Выделите ссылку и скопируйте вручную.", true) },
        )
    }

    fun controls() {
        val locked = state.busy || state.loadingProjects
        button("refresh-projects").disabled = locked
        button("create-project").disabled = locked
        input("project-name").disabled = locked
        button("refresh-detail").disabled = locked
        button("rename-project").disabled = !state.canChange
        button("delete-project").disabled = !state.canChange
        button("choose-file").disabled = !state.canChange
        button("clear-file").disabled = !state.canChange
        input("zip-file").disabled = !state.canChange
        button("publish").disabled = !state.canChange || state.selectedFile == null
        text("publish", if (state.busy) "Подождите…" else "Опубликовать")
        element("drop-zone").setAttribute("aria-disabled", (!state.canChange).toString())
    }

    fun clearNotice() = visible("notice", false)

    fun notice(message: String, error: Boolean = false) {
        text("notice", message)
        element("notice").className = if (error) "message error" else "message information"
        visible("notice", true)
    }

    fun uploadError(message: String?) {
        text("upload-error", message.orEmpty())
        visible("upload-error", message != null)
    }
}
