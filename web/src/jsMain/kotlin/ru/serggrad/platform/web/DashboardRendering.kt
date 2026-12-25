package ru.serggrad.platform.web

import kotlinx.browser.document
import org.w3c.dom.HTMLAnchorElement
import org.w3c.dom.HTMLButtonElement
import ru.serggrad.platform.api.DeploymentVersion

internal fun renderProjectList(state: DashboardState, onSelect: (String) -> Unit) = with(state) {
    val shown = projects.filter { it.name.lowercase().contains(query) || it.id.contains(query) }
    text("project-count", projects.size.toString())
    val list = element("project-list")
    list.clear()
    for (project in shown) {
        val item = node("li")
        val entry = node("button", "project-item") as HTMLButtonElement
        entry.type = "button"
        entry.disabled = busy || loadingProjects
        if (project.id == selectedId) {
            entry.classList.add("selected")
            entry.setAttribute("aria-current", "true")
        }
        entry.appendChild(node("span", "project-name", project.name))
        entry.appendChild(node("span", "project-id mono", project.id.take(8)))
        entry.onclick = { onSelect(project.id) }
        item.appendChild(entry)
        list.appendChild(item)
    }
    text("list-empty", if (projects.isEmpty()) "Создайте первый проект ниже." else "Ничего не найдено. Попробуйте другое название.")
    visible("list-empty", shown.isEmpty() && !loadingProjects)
}

internal fun renderPublication(state: DashboardState, onActivate: (DeploymentVersion) -> Unit, onDelete: (DeploymentVersion) -> Unit) = with(state) {
    val current = publication
    val url = current?.url?.let(::safeSiteUrl)
    visible("published", current != null)
    visible("unpublished", current == null)
    visible("publication-link", url != null)
    visible("invalid-url", current != null && url == null)
    val link = element("site-link") as HTMLAnchorElement
    link.removeAttribute("href")
    link.textContent = ""
    element("open-site").removeAttribute("href")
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
            activate.disabled = !canChange
            activate.setAttribute("aria-label", "Активировать версию ${version.id.take(8)}")
            activate.onclick = { onActivate(version) }
            action.appendChild(activate)
            val delete = node("button", "button small danger", "Удалить") as HTMLButtonElement
            delete.type = "button"
            delete.disabled = !canChange
            delete.setAttribute("aria-label", "Удалить версию ${version.id.take(8)}")
            delete.onclick = { onDelete(version) }
            action.appendChild(delete)
        } else {
            action.appendChild(node("span", "muted", "На сайте"))
        }
        row.appendChild(action)
        body.appendChild(row)
    }
}

internal fun safeSiteUrl(raw: String): String? {
    val anchor = document.createElement("a") as HTMLAnchorElement
    anchor.href = raw
    return anchor.href.takeIf { anchor.protocol == "http:" || anchor.protocol == "https:" }
}
