package ru.serggrad.platform.web

import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.HTMLAnchorElement
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.events.Event
import org.w3c.files.File
import ru.serggrad.platform.api.DeploymentVersion
import ru.serggrad.platform.api.Project
import ru.serggrad.platform.api.Publication
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

fun main() {
    val api = Api()
    AuthScreen(api) { Dashboard(api).start() }.start()
}

private class Dashboard(private val api: Api) {
    private val management = ManagementDialog()
    private var projects = emptyList<Project>()
    private var selectedId: String? = window.location.hash.removePrefix("#").takeIf {
        Regex("[0-9a-fA-F-]{36}").matches(it)
    }
    private var versions = emptyList<DeploymentVersion>()
    private var publication: Publication? = null
    private var selectedFile: File? = null
    private var pendingVersion: DeploymentVersion? = null
    private var busy = false
    private var loadingProjects = false
    private var ready = false
    private var generation = 0

    fun start() {
        element("skip-content").addEventListener("click", { event ->
            event.preventDefault()
            element("workspace").focus()
        })
        element("create-form").addEventListener("submit", { event -> create(event) })
        input("project-search").addEventListener("input", { renderProjects() })
        button("refresh-projects").onclick = { refreshProjects() }
        button("refresh-detail").onclick = { selectedId?.let { select(it, false) } }
        button("rename-project").onclick = {
            projects.find { it.id == selectedId }?.let { project ->
                management.rename(project) { name -> rename(project.id, name) }
            }
        }
        button("delete-project").onclick = {
            projects.find { it.id == selectedId }?.let { project ->
                management.deleteProject(project) { deleteProject(project.id) }
            }
        }
        button("choose-file").onclick = { input("zip-file").click() }
        input("zip-file").addEventListener("change", { chooseFile(input("zip-file").files?.item(0)) })
        button("clear-file").onclick = { chooseFile(null) }
        element("upload-form").addEventListener("submit", { event ->
            event.preventDefault()
            upload()
        })
        button("copy-url").onclick = { copyUrl() }
        button("cancel-activation").onclick = { element("activation-dialog").asDynamic().close() }
        element("activation-form").addEventListener("submit", { event ->
            event.preventDefault()
            val version = pendingVersion
            element("activation-dialog").asDynamic().close()
            if (version != null) activate(version)
        })
        element("activation-dialog").addEventListener("close", { pendingVersion = null })
        val dropZone = element("drop-zone")
        dropZone.addEventListener("dragover", { event ->
            event.preventDefault()
            if (!busy && ready) dropZone.classList.add("drag-over")
        })
        dropZone.addEventListener("dragleave", { dropZone.classList.remove("drag-over") })
        dropZone.addEventListener("drop", { event ->
            event.preventDefault()
            dropZone.classList.remove("drag-over")
            if (!busy && ready) {
                val files = event.asDynamic().dataTransfer.files
                if ((files.length as Int) == 1) {
                    chooseFile(files.item(0) as File)
                } else {
                    uploadError("Выберите один ZIP-архив.")
                }
            }
        })
        window.addEventListener("dragover", { it.preventDefault() })
        window.addEventListener("drop", { it.preventDefault() })
        window.addEventListener("hashchange", {
            if (!busy) {
                val id = window.location.hash.removePrefix("#")
                if (projects.any { it.id == id } && selectedId != id) select(id)
            }
        })
        visible("boot-message", false)
        refreshProjects()
    }

    private fun run(block: suspend () -> Unit) {
        block.startCoroutine(object : Continuation<Unit> {
            override val context = EmptyCoroutineContext
            override fun resumeWith(result: Result<Unit>) {
                result.exceptionOrNull()?.let { notice(errorMessage(it), true) }
            }
        })
    }

    private fun refreshProjects() {
        if (busy || loadingProjects) return
        loadingProjects = true
        visible("list-error", false)
        visible("list-loading", projects.isEmpty())
        controls()
        run {
            try {
                projects = api.projects()
                val id = selectedId?.takeIf { wanted -> projects.any { it.id == wanted } }
                    ?: projects.firstOrNull()?.id
                renderProjects()
                if (id == null) {
                    selectedId = null
                    generation++
                    ready = false
                    visible("project-detail", false)
                    visible("welcome", true)
                    window.history.replaceState(null, "", window.location.pathname)
                } else {
                    select(id, false)
                }
            } catch (error: Throwable) {
                text("list-error", errorMessage(error))
                visible("list-error", true)
            } finally {
                loadingProjects = false
                visible("list-loading", false)
                renderProjects()
                controls()
            }
        }
    }

    private fun renderProjects() {
        val query = input("project-search").value.trim().lowercase()
        val shown = projects.filter { it.name.lowercase().contains(query) || it.id.contains(query) }
        text("project-count", projects.size.toString())
        val list = element("project-list")
        list.clear()
        for (project in shown) {
            val item = node("li")
            val entry = node("button", "project-item") as HTMLButtonElement
            entry.type = "button"
            entry.disabled = busy
            if (project.id == selectedId) {
                entry.classList.add("selected")
                entry.setAttribute("aria-current", "true")
            }
            entry.appendChild(node("span", "project-name", project.name))
            entry.appendChild(node("span", "project-id mono", project.id.take(8)))
            entry.onclick = { select(project.id) }
            item.appendChild(entry)
            list.appendChild(item)
        }
        text("list-empty", if (projects.isEmpty()) "Создайте первый проект ниже." else "Ничего не найдено. Попробуйте другое название.")
        visible("list-empty", shown.isEmpty() && !loadingProjects)
    }

    private fun select(id: String, focus: Boolean = true) {
        if (busy) return
        val project = projects.find { it.id == id } ?: return
        val changed = selectedId != id
        selectedId = id
        window.history.replaceState(null, "", "#$id")
        if (changed) {
            chooseFile(null)
            visible("notice", false)
        }
        text("project-title", project.name)
        text("project-identity", project.id)
        text("project-created", "Создан ${formatDate(project.createdAt)}")
        visible("welcome", false)
        visible("project-detail", true)
        renderProjects()
        if (focus) element("project-title").focus()
        run { loadDetail(id) }
    }

    private suspend fun loadDetail(id: String) {
        val request = ++generation
        ready = false
        visible("detail-loading", true)
        visible("detail-content", false)
        visible("detail-error", false)
        controls()
        try {
            val history = api.history(id)
            val current = api.publication(id)
            if (request != generation || id != selectedId) return
            if (current != null && history.none { it.id == current.deployment.id }) {
                throw ApiException(0, "INVALID_RESPONSE")
            }
            versions = history.map { it.copy(isActive = it.id == current?.deployment?.id) }
            publication = current
            ready = true
            renderDetail()
            visible("detail-content", true)
        } catch (error: Throwable) {
            if (request == generation) {
                text("detail-error", errorMessage(error))
                visible("detail-error", true)
            }
        } finally {
            if (request == generation) {
                visible("detail-loading", false)
                controls()
            }
        }
    }

    private fun renderDetail() {
        val current = publication
        val url = current?.url?.let(::safeUrl)
        visible("published", current != null)
        visible("unpublished", current == null)
        visible("publication-link", url != null)
        visible("invalid-url", current != null && url == null)
        val link = element("site-link") as HTMLAnchorElement
        link.removeAttribute("href")
        if (url != null) {
            link.href = url
            link.textContent = url
            val open = element("open-site") as HTMLAnchorElement
            open.href = url
        }
        text("active-version", current?.deployment?.id?.take(8).orEmpty())
        text("version-count", versions.size.toString())
        visible("history-empty", versions.isEmpty())
        visible("history-table-wrap", versions.isNotEmpty())
        val body = element("versions-body")
        body.clear()
        for (version in versions) {
            val row = node("tr", if (version.isActive) "active-row" else "")
            val identity = node("td")
            identity.appendChild(node("span", "mono version-id", version.id.take(8)).apply { title = version.id })
            identity.appendChild(
                node(
                    "span",
                    if (version.isActive) "badge success" else "badge neutral",
                    if (version.isActive) "Активная" else "Сохранена",
                ),
            )
            row.appendChild(identity)
            row.appendChild(node("td", "date-cell", formatDate(version.createdAt)))
            row.appendChild(node("td", "numeric", version.fileCount.toString()))
            row.appendChild(node("td", "numeric", formatBytes(version.totalBytes.toDouble())))
            val action = node("td", "row-action")
            if (!version.isActive) {
                val activate = node("button", "button small", "Активировать") as HTMLButtonElement
                activate.type = "button"
                activate.disabled = busy
                activate.setAttribute("aria-label", "Активировать версию ${version.id.take(8)}")
                activate.onclick = { confirmActivation(version) }
                action.appendChild(activate)
                val delete = node("button", "button small danger", "Удалить") as HTMLButtonElement
                delete.type = "button"
                delete.disabled = busy
                delete.setAttribute("aria-label", "Удалить версию ${version.id.take(8)}")
                delete.onclick = { management.deleteVersion(version) { deleteVersion(version) } }
                action.appendChild(delete)
            } else {
                action.appendChild(node("span", "muted", "На сайте"))
            }
            row.appendChild(action)
            body.appendChild(row)
        }
    }

    private fun create(event: Event) {
        event.preventDefault()
        if (busy || loadingProjects) return
        val name = input("project-name").value.trim()
        if (name.length !in 1..80) {
            text("create-error", "Введите название от 1 до 80 символов.")
            visible("create-error", true)
            input("project-name").focus()
            return
        }
        visible("create-error", false)
        setBusy(true)
        text("create-project", "Создаём…")
        run {
            var created: Project? = null
            try {
                val project = api.create(name)
                created = project
                projects = listOf(project) + projects
                input("project-name").value = ""
                input("project-search").value = ""
            } catch (error: Throwable) {
                text("create-error", errorMessage(error))
                visible("create-error", true)
            } finally {
                setBusy(false)
                text("create-project", "Создать проект")
            }
            created?.let {
                select(it.id)
                notice("Проект создан. Теперь загрузите ZIP с сайтом.")
            }
        }
    }

    private fun chooseFile(file: File?) {
        if (busy) return
        selectedFile = null
        visible("upload-error", false)
        if (file != null) {
            when {
                !file.name.lowercase().endsWith(".zip") -> uploadError("Выберите файл с расширением .zip.")
                file.size.toDouble() <= 0 || file.size.toDouble() > 10 * 1024 * 1024 -> uploadError("Размер ZIP должен быть больше нуля и не превышать 10 МиБ.")
                else -> selectedFile = file
            }
        }
        if (selectedFile == null) input("zip-file").value = ""
        text("file-name", selectedFile?.name ?: "Перетащите ZIP сюда")
        text("file-size", selectedFile?.let { formatBytes(it.size.toDouble()) } ?: "или выберите файл на компьютере")
        text("choose-file", if (selectedFile == null) "Выбрать ZIP" else "Заменить файл")
        visible("clear-file", selectedFile != null)
        controls()
    }

    private fun upload() {
        val id = selectedId ?: return
        val file = selectedFile ?: return
        if (busy || !ready) return
        visible("upload-error", false)
        visible("notice", false)
        setBusy(true)
        visible("upload-progress", true)
        uploadProgress(0)
        run {
            var succeeded = false
            try {
                api.upload(id, file, ::uploadProgress)
                succeeded = true
            } catch (error: Throwable) {
                uploadError(errorMessage(error))
            } finally {
                setBusy(false)
                visible("upload-progress", false)
            }
            if (succeeded) {
                chooseFile(null)
                notice("Сайт опубликован. Новая версия стала активной.")
                loadDetail(id)
            }
        }
    }

    private fun uploadProgress(percent: Int) {
        element("upload-meter").asDynamic().value = percent
        text("upload-state", if (percent == 100) "Архив передан. Проверяем и публикуем…" else "Отправляем архив: $percent %")
    }

    private fun confirmActivation(version: DeploymentVersion) {
        if (busy || !ready) return
        pendingVersion = version
        text("activation-description", "Версия ${version.id.take(8)} от ${formatDate(version.createdAt)} заменит текущий сайт. Ссылка останется прежней; сохранённые версии не удалятся.")
        element("activation-dialog").asDynamic().showModal()
        button("cancel-activation").focus()
    }

    private fun activate(version: DeploymentVersion) {
        val id = selectedId ?: return
        if (busy || !ready) return
        setBusy(true)
        notice("Переключаем активную версию…")
        run {
            var succeeded = false
            try {
                api.activate(id, version.id)
                succeeded = true
            } catch (error: Throwable) {
                notice(errorMessage(error), true)
            } finally {
                setBusy(false)
            }
            if (succeeded) {
                notice("Версия ${version.id.take(8)} активирована. Откройте сайт или обновите его вкладку.")
                loadDetail(id)
            }
            element(if (ready) "history-heading" else "project-title").focus()
        }
    }

    private fun rename(id: String, name: String) = change(id) {
        val renamed = api.rename(id, name)
        projects = projects.map { if (it.id == id) renamed else it }
        text("project-title", renamed.name)
        notice("Проект переименован. Адрес сайта не изменился.")
    }

    private fun deleteProject(id: String) = change(id, complete = { refreshProjects() }) {
        api.deleteProject(id)
        projects = projects.filterNot { it.id == id }
        selectedId = null
        generation++
        ready = false
        versions = emptyList()
        publication = null
        selectedFile = null
        input("zip-file").value = ""
        visible("project-detail", false)
        visible("welcome", true)
        window.history.replaceState(null, "", window.location.pathname)
        notice("Проект и его версии удалены.")
    }

    private fun deleteVersion(version: DeploymentVersion) = change(version.projectId) {
        api.deleteVersion(version.projectId, version.id)
        notice("Версия ${version.id.take(8)} удалена.")
        loadDetail(version.projectId)
    }

    private fun change(id: String, complete: () -> Unit = {}, action: suspend () -> Unit) {
        if (busy || !ready || selectedId != id) return
        setBusy(true)
        run {
            var succeeded = false
            try {
                action()
                succeeded = true
            } catch (error: Throwable) {
                notice(errorMessage(error), true)
            } finally {
                setBusy(false)
            }
            if (succeeded) complete()
        }
    }

    private fun safeUrl(raw: String): String? {
        val anchor = document.createElement("a") as HTMLAnchorElement
        anchor.href = raw
        return anchor.href.takeIf { anchor.protocol == "http:" || anchor.protocol == "https:" }
    }

    private fun copyUrl() {
        val url = publication?.url?.let(::safeUrl) ?: return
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

    private fun setBusy(value: Boolean) {
        busy = value
        controls()
        renderProjects()
        if (ready) renderDetail()
    }

    private fun controls() {
        button("refresh-projects").disabled = busy || loadingProjects
        button("create-project").disabled = busy || loadingProjects
        input("project-name").disabled = busy
        button("refresh-detail").disabled = busy
        button("rename-project").disabled = busy || !ready
        button("delete-project").disabled = busy || !ready
        button("choose-file").disabled = busy || !ready
        button("clear-file").disabled = busy || !ready
        input("zip-file").disabled = busy || !ready
        button("publish").disabled = busy || !ready || selectedFile == null
        text("publish", if (busy) "Подождите…" else "Опубликовать")
        element("drop-zone").setAttribute("aria-disabled", (busy || !ready).toString())
    }

    private fun notice(message: String, error: Boolean = false) {
        text("notice", message)
        element("notice").className = if (error) "message error" else "message information"
        visible("notice", true)
    }

    private fun uploadError(message: String) {
        text("upload-error", message)
        visible("upload-error", true)
    }
}
