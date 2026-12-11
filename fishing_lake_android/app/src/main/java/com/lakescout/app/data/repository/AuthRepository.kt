package com.lakescout.app.data.repository

import com.lakescout.app.data.api.ApiService
import com.lakescout.app.data.api.RetrofitClient
import com.lakescout.app.data.model.LoginRequest
import com.lakescout.app.data.model.LoginResponse
import com.lakescout.app.data.model.RegisterRequest
import com.lakescout.app.data.model.RegisterResponse
import retrofit2.Response

class AuthRepository(
    private val apiService: ApiService = RetrofitClient.instance
) {

    suspend fun login(email: String, password: String): Response<LoginResponse> =
        apiService.login(LoginRequest(email = email, password = password))

    suspend fun register(
        username: String,
        email: String,
        password: String
    ): Response<RegisterResponse> = apiService.register(
        RegisterRequest(username = username, email = email, password = password)
    )
}
