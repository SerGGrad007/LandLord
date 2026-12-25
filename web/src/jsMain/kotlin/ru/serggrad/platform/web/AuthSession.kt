package ru.serggrad.platform.web

import kotlinx.browser.window

object AuthSession {
    private const val KEY = "landlord.session"
    var token: String? = try {
        window.sessionStorage.getItem(KEY)
    } catch (_: Throwable) {
        null
    }
        private set

    fun save(value: String) {
        token = value
        try {
            window.sessionStorage.setItem(KEY, value)
        } catch (_: Throwable) { }
    }

    fun clear() {
        token = null
        try {
            window.sessionStorage.removeItem(KEY)
        } catch (_: Throwable) { }
    }
}
