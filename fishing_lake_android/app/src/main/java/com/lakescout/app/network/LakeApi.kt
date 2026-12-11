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
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

interface LakeApi {
    @GET("api/lakes/search")
    suspend fun searchLakes(@Query("q") query: String): Response<List<Lake>>

    @GET("api/lakes/map")
    suspend fun getMapItems(
        @Query("min_lat") minLatitude: Double,
        @Query("min_lon") minLongitude: Double,
        @Query("max_lat") maxLatitude: Double,
        @Query("max_lon") maxLongitude: Double,
        @Query("zoom") zoom: Double
    ): Response<MapResponse>

    @GET("api/lakes/{lake_id}")
    suspend fun getLakeDetail(@Path("lake_id") lakeId: Long): Response<LakeDetail>

    @POST("api/lakes")
    suspend fun createLake(@Body request: LakeCreateRequest): Response<LakeCreateResponse>

    @PUT("api/lakes/{lake_id}")
    suspend fun updateLake(
        @Path("lake_id") lakeId: Long,
        @Body request: LakeUpdateRequest
    ): Response<MessageResponse>

    @DELETE("api/lakes/{lake_id}")
    suspend fun deleteLake(@Path("lake_id") lakeId: Long): Response<MessageResponse>

    @POST("api/lakes/{lake_id}/photos")
    suspend fun addLakePhoto(
        @Path("lake_id") lakeId: Long,
        @Body request: LakePhotoCreateRequest
    ): Response<MessageResponse>

    @GET("api/lakes")
    suspend fun getLakes(
        @Query("min_lat") minLatitude: Double,
        @Query("min_lon") minLongitude: Double,
        @Query("max_lat") maxLatitude: Double,
        @Query("max_lon") maxLongitude: Double
    ): Response<List<Lake>>
}
