package com.example.fishing_lake_android

import org.json.JSONException
import org.json.JSONObject
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Query

// Kérések (Request)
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
    val user_id: Long,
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
    val user_id: Long,
    val username: String,
    val email: String,
    val role: String
)

interface ApiService {
    @GET("api/lakes/search")
    suspend fun searchLakes(@Query("q") query: String): Response<List<Lake>>

    @GET("api/lakes")
    suspend fun getLakes(
        @Query("min_lat") minLatitude: Double,
        @Query("min_lon") minLongitude: Double,
        @Query("max_lat") maxLatitude: Double,
        @Query("max_lon") maxLongitude: Double
    ): Response<List<Lake>>

    @POST("api/users/register")
    suspend fun register(@Body request: RegisterRequest): Response<RegisterResponse>

    @POST("api/users/login")
    suspend fun login(@Body request: LoginRequest): Response<LoginResponse>
}

fun Response<*>.errorMessage(fallback: String): String {
    val errorBody = errorBody()?.string() ?: return fallback
    return try {
        JSONObject(errorBody).optString("detail").ifBlank { fallback }
    } catch (_: JSONException) {
        fallback
    }
}