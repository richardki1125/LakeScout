package com.lakescout.app.network.models

import com.google.gson.annotations.SerializedName
import com.lakescout.app.utils.UserRole

data class RegisterRequest(
    val username: String,
    val email: String,
    val password: String,
    val role: String = "user"
)

data class LoginRequest(
    val email: String,
    val password: String
)

data class ForgotPasswordRequest(
    val email: String
)

data class ResetPasswordRequest(
    val email: String,
    val code: String,
    @SerializedName("new_password")
    val newPassword: String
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
    @SerializedName("access_token")
    val accessToken: String? = null,
    @SerializedName("token_type")
    val tokenType: String? = null,
    val permissions: List<String> = emptyList(),
    val user: RegisteredUser
)

data class LoginResponse(
    val message: String,
    @SerializedName("access_token")
    val accessToken: String? = null,
    @SerializedName("token_type")
    val tokenType: String? = null,
    @SerializedName("user_id")
    val userId: Long,
    val username: String,
    val email: String,
    val role: String,
    val permissions: List<String> = emptyList()
)

data class UserProfileResponse(
    @SerializedName("user_id")
    val userId: Long,
    val username: String,
    val email: String,
    val role: String,
    @SerializedName("is_active")
    val isActive: Boolean = true,
    val permissions: List<String> = emptyList()
)

data class AdminUserItem(
    @SerializedName("user_id")
    val userId: Long,
    val username: String,
    val email: String,
    val role: String,
    @SerializedName("is_active")
    val isActive: Boolean,
    @SerializedName("created_at")
    val createdAt: String? = null,
    @SerializedName("owned_lakes_count")
    val ownedLakesCount: Int = 0
)

data class AdminUserUpdateRequest(
    val role: String? = null,
    @SerializedName("is_active")
    val isActive: Boolean? = null
)

data class AdminUserUpdateResponse(
    val message: String,
    val user: RegisteredUser
)

data class UserSession(
    val userId: Long?,
    val username: String?,
    val email: String?,
    val role: String?,
    val isGuest: Boolean,
    val accessToken: String? = null
) {
    val userRole: UserRole
        get() = UserRole.fromApi(role, isGuest)
}
