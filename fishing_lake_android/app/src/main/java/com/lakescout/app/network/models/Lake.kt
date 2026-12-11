package com.lakescout.app.network.models

import com.google.gson.annotations.SerializedName

data class Lake(
    @SerializedName("lake_id")
    val id: Long?,
    val name: String,
    val lat: Double,
    val lon: Double,
    val county: String? = null,
    @SerializedName("nearest_settlement")
    val nearestSettlement: String? = null,
    @SerializedName("price_per_day")
    val pricePerDay: Double? = null,
    @SerializedName("owner_id")
    val ownerId: Long? = null
) {
    override fun toString(): String = name
}
