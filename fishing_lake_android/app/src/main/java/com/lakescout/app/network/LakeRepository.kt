package com.lakescout.app.network

import com.lakescout.app.network.models.Lake
import com.lakescout.app.network.models.LakeCreateRequest
import com.lakescout.app.network.models.LakeCreateResponse
import com.lakescout.app.network.models.LakeDetail
import com.lakescout.app.network.models.LakePhotoCreateRequest
import com.lakescout.app.network.models.LakeUpdateRequest
import com.lakescout.app.network.models.MapResponse
import com.lakescout.app.network.models.MessageResponse
import retrofit2.Response

class LakeRepository(
    private val lakeApi: LakeApi = RetrofitClient.lakeApi
) {

    suspend fun searchLakes(query: String): Response<List<Lake>> =
        lakeApi.searchLakes(query)

    suspend fun getMapItems(
        minLatitude: Double,
        minLongitude: Double,
        maxLatitude: Double,
        maxLongitude: Double,
        zoom: Double
    ): Response<MapResponse> = lakeApi.getMapItems(
        minLatitude = minLatitude,
        minLongitude = minLongitude,
        maxLatitude = maxLatitude,
        maxLongitude = maxLongitude,
        zoom = zoom
    )

    suspend fun getLakeDetail(lakeId: Long): Response<LakeDetail> =
        lakeApi.getLakeDetail(lakeId)

    suspend fun createLake(request: LakeCreateRequest): Response<LakeCreateResponse> =
        lakeApi.createLake(request)

    suspend fun updateLake(
        lakeId: Long,
        request: LakeUpdateRequest
    ): Response<MessageResponse> = lakeApi.updateLake(lakeId, request)

    suspend fun deleteLake(lakeId: Long): Response<MessageResponse> =
        lakeApi.deleteLake(lakeId)

    suspend fun addLakePhoto(
        lakeId: Long,
        photoUrl: String,
        caption: String? = null
    ): Response<MessageResponse> = lakeApi.addLakePhoto(
        lakeId = lakeId,
        request = LakePhotoCreateRequest(photoUrl = photoUrl, caption = caption)
    )

    suspend fun getLakes(
        minLatitude: Double,
        minLongitude: Double,
        maxLatitude: Double,
        maxLongitude: Double
    ): Response<List<Lake>> = lakeApi.getLakes(
        minLatitude = minLatitude,
        minLongitude = minLongitude,
        maxLatitude = maxLatitude,
        maxLongitude = maxLongitude
    )
}
