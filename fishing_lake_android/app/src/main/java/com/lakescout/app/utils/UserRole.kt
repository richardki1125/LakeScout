package com.lakescout.app.utils

enum class UserRole(val apiValue: String) {
    GUEST("guest"),
    USER("user"),
    OWNER("owner"),
    ADMIN("admin");

    fun canCreateLake(): Boolean = this == OWNER || this == ADMIN

    fun canEditLake(lakeOwnerId: Long?, currentUserId: Long?): Boolean = when (this) {
        ADMIN -> true
        OWNER -> currentUserId != null && lakeOwnerId != null && lakeOwnerId == currentUserId
        USER, GUEST -> false
    }

    fun canDeleteLake(lakeOwnerId: Long?, currentUserId: Long?): Boolean =
        canEditLake(lakeOwnerId, currentUserId)

    fun canManageUsers(): Boolean = this == ADMIN

    companion object {
        fun fromApi(role: String?, isGuest: Boolean = false): UserRole {
            if (isGuest) return GUEST
            return when (role?.lowercase()) {
                "admin" -> ADMIN
                "owner" -> OWNER
                "user" -> USER
                else -> GUEST
            }
        }
    }
}
