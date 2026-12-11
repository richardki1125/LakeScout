package com.example.fishing_lake_android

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