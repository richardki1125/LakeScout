package com.lakescout.app.network

import com.lakescout.app.network.models.ForgotPasswordRequest
import com.lakescout.app.network.models.LoginRequest
import com.lakescout.app.network.models.LoginResponse
import com.lakescout.app.network.models.MessageResponse
import com.lakescout.app.network.models.RegisterRequest
import com.lakescout.app.network.models.RegisterResponse
import com.lakescout.app.network.models.ResetPasswordRequest
import com.lakescout.app.network.models.UserProfileResponse
import retrofit2.Response

class AuthRepository(
    private val authApi: AuthApi = RetrofitClient.authApi
) {

    suspend fun login(email: String, password: String): Response<LoginResponse> =
        authApi.login(LoginRequest(email = email, password = password))

    suspend fun register(
        username: String,
        email: String,
        password: String,
        role: String = "user"
    ): Response<RegisterResponse> = authApi.register(
        RegisterRequest(username = username, email = email, password = password, role = role)
    )

    suspend fun requestPasswordReset(email: String): Response<MessageResponse> =
        authApi.forgotPassword(ForgotPasswordRequest(email = email))

    suspend fun resetPassword(
        email: String,
        code: String,
        newPassword: String
    ): Response<MessageResponse> = authApi.resetPassword(
        ResetPasswordRequest(email = email, code = code, newPassword = newPassword)
    )

    suspend fun getCurrentProfile(): Response<UserProfileResponse> =
        authApi.getCurrentProfile()
}
