package ru.serggrad.platform.web

import org.w3c.files.File
import ru.serggrad.platform.api.DeploymentVersion
import ru.serggrad.platform.api.Project
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

class DashboardController(
    private val api: Api,
    private val state: DashboardState,
    private val view: DashboardView,
) : DashboardActions {
    override fun refreshProjects() {
        if (state.busy || state.loadingProjects) return
        state.loadingProjects = true
        view.listError(null)
        view.listLoading(state.projects.isEmpty())
        view.controls()
        view.renderProjects()
        if (state.ready) view.renderDetail()
        run {
            try {
                state.projects = api.projects()
                val id = state.selectedId?.takeIf { wanted -> state.projects.any { it.id == wanted } }
                    ?: state.projects.firstOrNull()?.id
                if (id == null) {
                    state.clearSelection()
                    view.clearSelection()
                } else {
                    select(id, false)
                }
            } catch (error: Throwable) {
                view.listError(errorMessage(error))
            } finally {
                state.loadingProjects = false
                view.listLoading(false)
                view.renderProjects()
                view.controls()
                if (state.ready) view.renderDetail()
            }
        }
    }

    override fun select(id: String, focus: Boolean) {
        if (state.busy) return
        val project = state.projects.find { it.id == id } ?: return
        val changed = state.selectedId != id
        state.selectedId = id
        if (changed) {
            chooseFile(null)
            view.clearNotice()
        }
        view.showProject(project, focus)
        run { loadDetail(id) }
    }

    override fun search(query: String) {
        state.query = query.trim().lowercase()
        view.renderProjects()
    }

    private suspend fun loadDetail(id: String) {
        val request = state.beginDetail()
        view.beginDetail()
        view.controls()
        try {
            val history = api.history(id)
            val current = api.publication(id)
            if (!state.acceptsDetail(id, request)) return
            if (current != null && history.none { it.id == current.deployment.id }) {
                throw ApiException(0, "INVALID_RESPONSE")
            }
            state.versions = history.map { it.copy(isActive = it.id == current?.deployment?.id) }
            state.publication = current
            state.ready = true
            view.showDetail()
        } catch (error: Throwable) {
            if (state.acceptsDetail(id, request)) view.detailError(errorMessage(error))
        } finally {
            if (state.acceptsDetail(id, request)) {
                view.finishDetail()
                view.controls()
            }
        }
    }

    override fun create(name: String) {
        if (state.busy || state.loadingProjects) return
        val normalized = name.trim()
        if (normalized.length !in 1..80) {
            view.createError("Введите название от 1 до 80 символов.")
            return
        }
        view.createError(null)
        setBusy(true)
        view.creating(true)
        run {
            var created: Project? = null
            try {
                val project = api.create(normalized)
                created = project
                state.projects = listOf(project) + state.projects
                state.query = ""
                view.resetCreationForm()
            } catch (error: Throwable) {
                view.createError(errorMessage(error))
            } finally {
                setBusy(false)
                view.creating(false)
            }
            created?.let {
                select(it.id)
                view.notice("Проект создан. Теперь загрузите ZIP с сайтом.")
            }
        }
    }

    override fun chooseFile(file: File?) {
        if (state.busy) return
        state.selectedFile = null
        view.uploadError(null)
        if (file != null) {
            when {
                !file.name.lowercase().endsWith(".zip") -> view.uploadError("Выберите файл с расширением .zip.")
                file.size.toDouble() <= 0 || file.size.toDouble() > 10 * 1024 * 1024 -> view.uploadError("Размер ZIP должен быть больше нуля и не превышать 10 МиБ.")
                else -> state.selectedFile = file
            }
        }
        view.renderFile()
        view.controls()
    }

    override fun upload() {
        val id = state.selectedId ?: return
        val file = state.selectedFile ?: return
        if (!state.canChange) return
        view.uploadError(null)
        view.clearNotice()
        setBusy(true)
        view.uploading(true)
        view.uploadProgress(0)
        run {
            var succeeded = false
            try {
                api.upload(id, file, view::uploadProgress)
                succeeded = true
            } catch (error: Throwable) {
                view.uploadError(errorMessage(error))
            } finally {
                setBusy(false)
                view.uploading(false)
            }
            if (succeeded) {
                chooseFile(null)
                view.notice("Сайт опубликован. Новая версия стала активной.")
                loadDetail(id)
            }
        }
    }

    override fun activate(version: DeploymentVersion) = change(version.projectId) {
        view.notice("Переключаем активную версию…")
        api.activate(version.projectId, version.id)
        view.notice("Версия ${version.id.take(8)} активирована. Откройте сайт или обновите его вкладку.")
        loadDetail(version.projectId)
        view.focusHistory()
    }

    override fun rename(id: String, name: String) = change(id) {
        val renamed = api.rename(id, name)
        state.projects = state.projects.map { if (it.id == id) renamed else it }
        view.showProject(renamed, false)
        view.notice("Проект переименован. Адрес сайта не изменился.")
    }

    override fun deleteProject(id: String) = change(id, complete = { refreshProjects() }) {
        api.deleteProject(id)
        state.projects = state.projects.filterNot { it.id == id }
        state.clearSelection()
        view.clearSelection()
        view.notice("Проект и его версии удалены.")
    }

    override fun deleteVersion(version: DeploymentVersion) = change(version.projectId) {
        api.deleteVersion(version.projectId, version.id)
        view.notice("Версия ${version.id.take(8)} удалена.")
        loadDetail(version.projectId)
    }

    private fun change(id: String, complete: () -> Unit = {}, action: suspend () -> Unit) {
        if (!state.canChange || state.selectedId != id) return
        setBusy(true)
        run {
            var succeeded = false
            try {
                action()
                succeeded = true
            } catch (error: Throwable) {
                view.notice(errorMessage(error), true)
            } finally {
                setBusy(false)
            }
            if (succeeded) complete()
        }
    }

    private fun setBusy(value: Boolean) {
        state.busy = value
        view.controls()
        view.renderProjects()
        if (state.ready) view.renderDetail()
    }

    private fun run(block: suspend () -> Unit) {
        block.startCoroutine(object : Continuation<Unit> {
            override val context = EmptyCoroutineContext
            override fun resumeWith(result: Result<Unit>) {
                result.exceptionOrNull()?.let { view.notice(errorMessage(it), true) }
            }
        })
    }
}
