package com.lakescout.app.data.api

import com.lakescout.app.data.model.Lake
import com.lakescout.app.data.model.LoginRequest
import com.lakescout.app.data.model.LoginResponse
import com.lakescout.app.data.model.RegisterRequest
import com.lakescout.app.data.model.RegisterResponse
import org.json.JSONException
import org.json.JSONObject
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Query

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

fun parseErrorDetail(errorBody: String?, fallback: String): String {
    if (errorBody.isNullOrBlank()) return fallback
    return try {
        JSONObject(errorBody).optString("detail").ifBlank { fallback }
    } catch (_: JSONException) {
        fallback
    }
}

fun Response<*>.errorMessage(fallback: String): String =
    parseErrorDetail(errorBody()?.string(), fallback)
