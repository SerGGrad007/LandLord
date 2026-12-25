package ru.serggrad.platform.auth

import ru.serggrad.platform.api.User
import java.time.Instant

data class Account(val user: User, val passwordHash: String)

interface AuthRepository {
    suspend fun create(username: String, passwordHash: String): User?
    suspend fun find(username: String): Account?
    suspend fun saveSession(tokenHash: String, userId: String, expiresAt: Instant)
    suspend fun sessionUser(tokenHash: String, now: Instant): User?
    suspend fun deleteSession(tokenHash: String)
}
