package com.lakescout.app.utils

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.lakescout.app.network.models.UserSession
import java.security.GeneralSecurityException

data class SavedCredentials(
    val email: String,
    val password: String,
    val remember: Boolean
)

class SessionManager(context: Context) {

    private val appContext = context.applicationContext

    private val encryptedPrefs: SharedPreferences by lazy {
        createEncryptedPrefs(PREFS_CREDENTIALS)
    }

    private val sessionPrefs: SharedPreferences by lazy {
        createEncryptedPrefs(PREFS_SESSION)
    }

    private fun createEncryptedPrefs(fileName: String): SharedPreferences {
        return try {
            openEncryptedPrefs(fileName)
        } catch (_: GeneralSecurityException) {
            appContext.deleteSharedPreferences(fileName)
            openEncryptedPrefs(fileName)
        } catch (_: Exception) {
            appContext.deleteSharedPreferences(fileName)
            openEncryptedPrefs(fileName)
        }
    }

    @Suppress("DEPRECATION")
    private fun openEncryptedPrefs(fileName: String): SharedPreferences {
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            appContext,
            fileName,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun getSavedCredentials(): SavedCredentials = SavedCredentials(
        email = encryptedPrefs.getString(KEY_EMAIL, "").orEmpty(),
        password = encryptedPrefs.getString(KEY_PASSWORD, "").orEmpty(),
        remember = encryptedPrefs.getBoolean(KEY_REMEMBER, false)
    )

    fun saveCredentials(email: String, password: String) {
        encryptedPrefs.edit()
            .putString(KEY_EMAIL, email)
            .putString(KEY_PASSWORD, password)
            .putBoolean(KEY_REMEMBER, true)
            .apply()
    }

    fun clearCredentials() {
        encryptedPrefs.edit().clear().apply()
    }

    fun saveAuthenticatedSession(
        userId: Long,
        username: String,
        email: String,
        role: String,
        accessToken: String? = null
    ) {
        sessionPrefs.edit()
            .putLong(KEY_SESSION_USER_ID, userId)
            .putString(KEY_SESSION_USERNAME, username)
            .putString(KEY_SESSION_EMAIL, email)
            .putString(KEY_SESSION_ROLE, role)
            .putString(KEY_SESSION_TOKEN, accessToken)
            .putBoolean(KEY_SESSION_IS_GUEST, false)
            .apply()
    }

    fun updateCurrentUserMetadata(username: String, email: String, role: String) {
        if (sessionPrefs.getBoolean(KEY_SESSION_IS_GUEST, false)) return
        sessionPrefs.edit()
            .putString(KEY_SESSION_USERNAME, username)
            .putString(KEY_SESSION_EMAIL, email)
            .putString(KEY_SESSION_ROLE, role)
            .apply()
    }

    fun saveGuestSession() {
        sessionPrefs.edit()
            .remove(KEY_SESSION_USER_ID)
            .remove(KEY_SESSION_USERNAME)
            .remove(KEY_SESSION_EMAIL)
            .remove(KEY_SESSION_ROLE)
            .remove(KEY_SESSION_TOKEN)
            .putBoolean(KEY_SESSION_IS_GUEST, true)
            .apply()
    }

    fun getAccessToken(): String? {
        if (sessionPrefs.getBoolean(KEY_SESSION_IS_GUEST, false)) return null
        return sessionPrefs.getString(KEY_SESSION_TOKEN, null)?.takeIf { it.isNotBlank() }
    }

    fun getCurrentSession(): UserSession? {
        val isGuest = sessionPrefs.getBoolean(KEY_SESSION_IS_GUEST, false)
        if (isGuest) {
            return UserSession(
                userId = null,
                username = null,
                email = null,
                role = null,
                isGuest = true,
                accessToken = null
            )
        }
        val userId = sessionPrefs.getLong(KEY_SESSION_USER_ID, -1L)
        if (userId < 0L) return null
        return UserSession(
            userId = userId,
            username = sessionPrefs.getString(KEY_SESSION_USERNAME, null),
            email = sessionPrefs.getString(KEY_SESSION_EMAIL, null),
            role = sessionPrefs.getString(KEY_SESSION_ROLE, null),
            isGuest = false,
            accessToken = sessionPrefs.getString(KEY_SESSION_TOKEN, null)
        )
    }

    fun clearSession() {
        sessionPrefs.edit().clear().apply()
    }

    companion object {
        const val PREFS_CREDENTIALS = "saved_login"
        const val PREFS_SESSION = "user_session"

        private const val KEY_EMAIL = "email"
        private const val KEY_PASSWORD = "password"
        private const val KEY_REMEMBER = "remember"

        private const val KEY_SESSION_USER_ID = "user_id"
        private const val KEY_SESSION_USERNAME = "username"
        private const val KEY_SESSION_EMAIL = "email"
        private const val KEY_SESSION_ROLE = "role"
        private const val KEY_SESSION_TOKEN = "access_token"
        private const val KEY_SESSION_IS_GUEST = "is_guest"
    }
}
