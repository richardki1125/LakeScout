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
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST

interface AuthApi {
    @POST("api/users/register")
    suspend fun register(@Body request: RegisterRequest): Response<RegisterResponse>

    @POST("api/users/login")
    suspend fun login(@Body request: LoginRequest): Response<LoginResponse>

    @POST("api/users/forgot-password")
    suspend fun forgotPassword(@Body request: ForgotPasswordRequest): Response<MessageResponse>

    @POST("api/users/reset-password")
    suspend fun resetPassword(@Body request: ResetPasswordRequest): Response<MessageResponse>

    @GET("api/users/me")
    suspend fun getCurrentProfile(): Response<UserProfileResponse>
}
