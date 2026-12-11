package com.lakescout.app.network.models

import com.google.gson.annotations.SerializedName

data class MapResponse(
    val zoom: Double,
    @SerializedName("total_count")
    val totalCount: Int,
    val items: List<MapItem>
)

data class MapItem(
    val type: String,
    val id: String,
    @SerializedName("lake_id")
    val lakeId: Long? = null,
    val name: String? = null,
    val county: String? = null,
    @SerializedName("price_per_day")
    val pricePerDay: Double? = null,
    @SerializedName("owner_id")
    val ownerId: Long? = null,
    val count: Int = 1,
    val lat: Double,
    val lon: Double,
    @SerializedName("min_lat")
    val minLat: Double? = null,
    @SerializedName("min_lon")
    val minLon: Double? = null,
    @SerializedName("max_lat")
    val maxLat: Double? = null,
    @SerializedName("max_lon")
    val maxLon: Double? = null
) {
    val isCluster: Boolean
        get() = type == TYPE_CLUSTER

    val isLake: Boolean
        get() = type == TYPE_LAKE

    companion object {
        const val TYPE_CLUSTER = "cluster"
        const val TYPE_LAKE = "lake"

        fun fromLake(lake: Lake): MapItem = MapItem(
            type = TYPE_LAKE,
            id = lake.id?.let { "lake:$it" } ?: "point:${lake.name}:${lake.lat}:${lake.lon}",
            lakeId = lake.id,
            name = lake.name,
            county = lake.county,
            pricePerDay = lake.pricePerDay,
            ownerId = lake.ownerId,
            count = 1,
            lat = lake.lat,
            lon = lake.lon
        )
    }
}

data class LakePhoto(
    @SerializedName("photo_id")
    val photoId: Long,
    @SerializedName("photo_url")
    val photoUrl: String,
    val caption: String? = null
)

data class LakePhotoCreateRequest(
    @SerializedName("photo_url")
    val photoUrl: String,
    val caption: String? = null
)

data class LakeDetail(
    @SerializedName("lake_id")
    val lakeId: Long,
    val name: String,
    val description: String? = null,
    val county: String? = null,
    @SerializedName("nearest_settlement")
    val nearestSettlement: String? = null,
    @SerializedName("price_per_day")
    val pricePerDay: Double? = null,
    @SerializedName("fish_types")
    val fishTypes: String? = null,
    @SerializedName("contact_phone")
    val contactPhone: String? = null,
    val rules: String? = null,
    @SerializedName("owner_id")
    val ownerId: Long? = null,
    @SerializedName("owner_username")
    val ownerUsername: String? = null,
    val lat: Double,
    val lon: Double,
    @SerializedName("primary_photo_url")
    val primaryPhotoUrl: String? = null,
    val photos: List<LakePhoto> = emptyList()
)

data class LakeCreateRequest(
    val name: String,
    val lat: Double,
    val lon: Double,
    val description: String? = null,
    val county: String? = null,
    @SerializedName("nearest_settlement")
    val nearestSettlement: String? = null,
    @SerializedName("price_per_day")
    val pricePerDay: Double? = null,
    @SerializedName("fish_types")
    val fishTypes: String? = null,
    @SerializedName("contact_phone")
    val contactPhone: String? = null,
    val rules: String? = null
)

data class LakeCreateResponse(
    val message: String,
    @SerializedName("lake_id")
    val lakeId: Long,
    @SerializedName("owner_id")
    val ownerId: Long? = null
)

data class LakeUpdateRequest(
    val name: String? = null,
    val description: String? = null,
    val county: String? = null,
    @SerializedName("nearest_settlement")
    val nearestSettlement: String? = null,
    @SerializedName("price_per_day")
    val pricePerDay: Double? = null,
    @SerializedName("fish_types")
    val fishTypes: String? = null,
    @SerializedName("contact_phone")
    val contactPhone: String? = null,
    val rules: String? = null
)

data class MessageResponse(
    val message: String
)
