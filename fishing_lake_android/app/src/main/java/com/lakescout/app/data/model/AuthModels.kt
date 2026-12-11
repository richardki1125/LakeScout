package com.lakescout.app.data.model

import com.google.gson.annotations.SerializedName

data class RegisterRequest(
    val username: String,
    val email: String,
    val password: String
)

data class LoginRequest(
    val email: String,
    val password: String
)

data class RegisteredUser(
    @SerializedName("user_id")
    val userId: Long,
    val username: String,
    val email: String,
    val role: String
)

data class RegisterResponse(
    val message: String,
    val user: RegisteredUser
)

data class LoginResponse(
    val message: String,
    @SerializedName("user_id")
    val userId: Long,
    val username: String,
    val email: String,
    val role: String
)

data class UserSession(
    val userId: Long?,
    val username: String?,
    val email: String?,
    val role: String?,
    val isGuest: Boolean
)
