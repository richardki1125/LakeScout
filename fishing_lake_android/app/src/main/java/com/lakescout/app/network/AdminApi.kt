package com.lakescout.app.network

import com.lakescout.app.network.models.AdminUserItem
import com.lakescout.app.network.models.AdminUserUpdateRequest
import com.lakescout.app.network.models.AdminUserUpdateResponse
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.Path

interface AdminApi {
    @GET("api/admin/users")
    suspend fun getUsers(): Response<List<AdminUserItem>>

    @PATCH("api/admin/users/{user_id}")
    suspend fun updateUser(
        @Path("user_id") userId: Long,
        @Body request: AdminUserUpdateRequest
    ): Response<AdminUserUpdateResponse>
}
