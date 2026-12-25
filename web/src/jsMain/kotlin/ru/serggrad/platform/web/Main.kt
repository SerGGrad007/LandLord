package ru.serggrad.platform.web

import kotlinx.browser.window

fun main() {
    val api = Api()
    AuthScreen(api) {
        val state = DashboardState(window.location.hash.removePrefix("#"))
        val view = DashboardView(state)
        val controller = DashboardController(api, state, view)
        view.bind(controller)
        controller.refreshProjects()
    }.start()
}
