package com.lakescout.app.network

import com.lakescout.app.network.models.AdminUserItem
import com.lakescout.app.network.models.AdminUserUpdateRequest
import com.lakescout.app.network.models.AdminUserUpdateResponse
import retrofit2.Response

class AdminRepository(
    private val adminApi: AdminApi = RetrofitClient.adminApi
) {

    suspend fun getUsers(): Response<List<AdminUserItem>> = adminApi.getUsers()

    suspend fun updateUser(
        userId: Long,
        role: String? = null,
        isActive: Boolean? = null
    ): Response<AdminUserUpdateResponse> = adminApi.updateUser(
        userId = userId,
        request = AdminUserUpdateRequest(role = role, isActive = isActive)
    )
}
