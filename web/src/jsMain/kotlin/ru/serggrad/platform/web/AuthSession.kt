package ru.serggrad.platform.web

import kotlinx.browser.window

object AuthSession {
    private const val key = "landlord.session"
    var token: String? = try { window.sessionStorage.getItem(key) } catch (_: Throwable) { null }
        private set

    fun save(value: String) {
        token = value
        try { window.sessionStorage.setItem(key, value) } catch (_: Throwable) { }
    }

    fun clear() {
        token = null
        try { window.sessionStorage.removeItem(key) } catch (_: Throwable) { }
    }
}
