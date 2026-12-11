package com.lakescout.app.network

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import retrofit2.Response

fun parseErrorDetail(errorBody: String?, fallback: String): String {
    if (errorBody.isNullOrBlank()) return fallback
    return try {
        val json = JSONObject(errorBody)
        val rawDetail = json.opt("detail")
        when (rawDetail) {
            is String -> rawDetail.ifBlank { fallback }
            is JSONArray -> {
                val firstObj = rawDetail.optJSONObject(0)
                val msg = firstObj?.optString("msg").orEmpty()
                    .removePrefix("Value error, ")
                    .trim()
                msg.ifBlank { fallback }
            }

            else -> fallback
        }
    } catch (_: JSONException) {
        fallback
    }
}

fun Response<*>.errorMessage(fallback: String): String =
    parseErrorDetail(errorBody()?.string(), fallback)
