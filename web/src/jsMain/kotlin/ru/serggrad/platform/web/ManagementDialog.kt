package ru.serggrad.platform.web

import ru.serggrad.platform.api.DeploymentVersion
import ru.serggrad.platform.api.Project

class ManagementDialog {
    private var action: ((String) -> Unit)? = null

    init {
        button("cancel-management").onclick = { element("management-dialog").asDynamic().close() }
        element("management-dialog").addEventListener("close", { action = null })
        element("management-form").addEventListener("submit", { event ->
            event.preventDefault()
            val submit = action
            action = null
            val value = input("managed-name").value.trim()
            element("management-dialog").asDynamic().close()
            submit?.invoke(value)
        })
    }

    fun rename(project: Project, submit: (String) -> Unit) {
        open("Переименовать проект", "Название изменится, адрес опубликованного сайта останется прежним.", "Сохранить", project.name, submit)
    }

    fun deleteProject(project: Project, submit: () -> Unit) {
        open("Удалить проект?", "«${project.name}»: будут удалены проект и все его версии. Сайт перестанет открываться. Отменить удаление нельзя.", "Удалить проект", null) { submit() }
    }

    fun deleteVersion(version: DeploymentVersion, submit: () -> Unit) {
        open("Удалить версию?", "Версия ${version.id.take(8)} будет удалена вместе с файлами. Вернуться к ней после удаления не получится.", "Удалить версию", null) { submit() }
    }

    private fun open(title: String, description: String, label: String, name: String?, submit: (String) -> Unit) {
        action = submit
        text("management-title", title)
        text("management-description", description)
        text("confirm-management", label)
        button("confirm-management").className = if (name == null) "button danger" else "button primary"
        visible("managed-name-label", name != null)
        input("managed-name").disabled = name == null
        input("managed-name").value = name.orEmpty()
        element("management-dialog").asDynamic().showModal()
        if (name == null) button("cancel-management").focus() else input("managed-name").focus()
    }
}
