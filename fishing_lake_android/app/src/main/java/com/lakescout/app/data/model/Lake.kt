package com.lakescout.app.data.model

import com.google.gson.annotations.SerializedName

data class Lake(
    @SerializedName("lake_id")
    val id: Long?,
    val name: String,
    val lat: Double,
    val lon: Double
) {
    override fun toString(): String = name
}
