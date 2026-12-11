package com.lakescout.app.data.repository

import com.lakescout.app.data.api.ApiService
import com.lakescout.app.data.api.RetrofitClient
import com.lakescout.app.data.model.Lake
import retrofit2.Response

class LakeRepository(
    private val apiService: ApiService = RetrofitClient.instance
) {

    suspend fun searchLakes(query: String): Response<List<Lake>> =
        apiService.searchLakes(query)

    suspend fun getLakes(
        minLatitude: Double,
        minLongitude: Double,
        maxLatitude: Double,
        maxLongitude: Double
    ): Response<List<Lake>> = apiService.getLakes(
        minLatitude = minLatitude,
        minLongitude = minLongitude,
        maxLatitude = maxLatitude,
        maxLongitude = maxLongitude
    )
}
