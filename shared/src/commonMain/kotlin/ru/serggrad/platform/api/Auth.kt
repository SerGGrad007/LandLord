package ru.serggrad.platform.api

import kotlinx.serialization.Serializable

@Serializable
data class User(val id: String, val username: String, val createdAt: String)

@Serializable
data class CredentialsRequest(val username: String, val password: String)

@Serializable
data class AuthResponse(val user: User, val token: String, val expiresAt: String)
