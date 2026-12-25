package ru.serggrad.platform.auth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import ru.serggrad.platform.api.AuthResponse
import ru.serggrad.platform.api.CredentialsRequest
import ru.serggrad.platform.api.User
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.util.HexFormat
import java.util.Locale

class AuthException(val status: Int, val code: String, message: String) : RuntimeException(message)

class AuthService(
    private val repository: AuthRepository,
    private val passwords: PasswordHasher = PasswordHasher(),
    private val clock: Clock = Clock.systemUTC(),
) {
    private val random = SecureRandom()
    private val passwordSlots = Semaphore(2)
    private val dummyHash by lazy { passwords.hash("landlord-dummy-account-password") }

    suspend fun register(request: CredentialsRequest): AuthResponse = passwordOperation {
        val username = normalize(request.username)
        if (!Regex("[a-z0-9][a-z0-9_.-]{2,31}").matches(username)) {
            throw AuthException(400, "INVALID_USERNAME", "Username must contain 3 to 32 ASCII letters, digits, dots, underscores or hyphens")
        }
        if (request.password.length !in 12..128) {
            throw AuthException(400, "INVALID_PASSWORD", "Password must contain 12 to 128 characters")
        }
        val hash = withContext(Dispatchers.Default) { passwords.hash(request.password) }
        val user = repository.create(username, hash)
            ?: throw AuthException(409, "USERNAME_TAKEN", "Username is already registered")
        issue(user)
    }

    suspend fun login(request: CredentialsRequest): AuthResponse = passwordOperation {
        if (request.username.length > 128 || request.password.length !in 1..128) invalidCredentials()
        val account = repository.find(normalize(request.username))
        val valid = withContext(Dispatchers.Default) {
            passwords.matches(request.password, account?.passwordHash ?: dummyHash)
        }
        if (!valid || account == null) invalidCredentials()
        issue(account.user)
    }

    suspend fun user(token: String): User {
        if (!Regex("[0-9a-f]{64}").matches(token)) unauthorized()
        return repository.sessionUser(tokenHash(token), clock.instant()) ?: unauthorized()
    }

    suspend fun logout(token: String) {
        user(token)
        repository.deleteSession(tokenHash(token))
    }

    private suspend fun issue(user: User): AuthResponse {
        val token = HexFormat.of().formatHex(ByteArray(32).also(random::nextBytes))
        val expiresAt = clock.instant().plus(Duration.ofHours(24))
        repository.saveSession(tokenHash(token), user.id, expiresAt)
        return AuthResponse(user, token, expiresAt.toString())
    }

    private suspend fun <T> passwordOperation(block: suspend () -> T): T {
        if (!passwordSlots.tryAcquire()) throw AuthException(429, "AUTH_BUSY", "Try again shortly")
        return try {
            block()
        } finally {
            passwordSlots.release()
        }
    }

    private fun normalize(username: String) = username.trim().lowercase(Locale.ROOT)
    private fun invalidCredentials(): Nothing = throw AuthException(401, "INVALID_CREDENTIALS", "Invalid username or password")
}

internal fun tokenHash(token: String): String = HexFormat.of().formatHex(
    MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8)),
)

fun unauthorized(): Nothing = throw AuthException(401, "UNAUTHENTICATED", "Sign in to continue")
