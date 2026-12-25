package ru.serggrad.platform.web

import kotlinx.browser.window
import ru.serggrad.platform.api.User
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

class AuthScreen(private val api: Api, private val onSignedIn: (User) -> Unit) {
    private var registration = false
    private var busy = false

    fun start() {
        button("auth-switch").onclick = {
            if (!busy) {
                registration = !registration
                render()
            }
        }
        element("auth-form").addEventListener("submit", { event ->
            event.preventDefault()
            if (!busy) submit()
        })
        button("logout").onclick = { if (!busy) logout() }
        visible("boot-message", false)
        if (AuthSession.token == null) {
            render()
        } else {
            run {
                setBusy(true)
                try {
                    signedIn(api.me())
                } catch (error: Throwable) {
                    render()
                    showError(error)
                } finally {
                    setBusy(false)
                }
            }
        }
    }

    private fun submit() {
        val username = input("auth-username").value.trim()
        val password = input("auth-password").value
        visible("auth-error", false)
        setBusy(true)
        run {
            try {
                val response = if (registration) api.register(username, password) else api.login(username, password)
                AuthSession.save(response.token)
                signedIn(response.user)
            } catch (error: Throwable) {
                showError(error)
            } finally {
                input("auth-password").value = ""
                setBusy(false)
            }
        }
    }

    private fun logout() {
        setBusy(true)
        run {
            try {
                api.logout()
                AuthSession.clear()
                window.location.reload()
            } catch (error: Throwable) {
                text("account-error", errorMessage(error))
                visible("account-error", true)
            } finally {
                setBusy(false)
            }
        }
    }

    private fun signedIn(user: User) {
        input("auth-password").value = ""
        text("account-name", user.username)
        visible("auth-screen", false)
        visible("account-menu", true)
        visible("dashboard", true)
        visible("skip-content", true)
        onSignedIn(user)
    }

    private fun render() {
        visible("auth-screen", true)
        visible("dashboard", false)
        visible("auth-error", false)
        text("auth-title", if (registration) "Создать аккаунт" else "Войти в LandLord")
        text("auth-submit", if (registration) "Зарегистрироваться" else "Войти")
        text("auth-switch", if (registration) "Уже есть аккаунт? Войти" else "Нет аккаунта? Зарегистрироваться")
        input("auth-password").minLength = if (registration) 12 else 1
        input("auth-password").setAttribute("autocomplete", if (registration) "new-password" else "current-password")
        input("auth-password").value = ""
    }

    private fun setBusy(value: Boolean) {
        busy = value
        button("auth-submit").disabled = value
        button("auth-switch").disabled = value
        button("logout").disabled = value
        input("auth-username").disabled = value
        input("auth-password").disabled = value
        visible("auth-loading", value)
    }

    private fun showError(error: Throwable) {
        text("auth-error", errorMessage(error))
        visible("auth-error", true)
    }

    private fun run(block: suspend () -> Unit) {
        block.startCoroutine(object : Continuation<Unit> {
            override val context = EmptyCoroutineContext
            override fun resumeWith(result: Result<Unit>) {
                result.exceptionOrNull()?.let(::showError)
            }
        })
    }
}
