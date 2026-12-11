package com.lakescout.app.data.session

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.lakescout.app.data.model.UserSession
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
        role: String
    ) {
        sessionPrefs.edit()
            .putLong(KEY_SESSION_USER_ID, userId)
            .putString(KEY_SESSION_USERNAME, username)
            .putString(KEY_SESSION_EMAIL, email)
            .putString(KEY_SESSION_ROLE, role)
            .putBoolean(KEY_SESSION_IS_GUEST, false)
            .apply()
    }

    fun saveGuestSession() {
        sessionPrefs.edit()
            .remove(KEY_SESSION_USER_ID)
            .remove(KEY_SESSION_USERNAME)
            .remove(KEY_SESSION_EMAIL)
            .remove(KEY_SESSION_ROLE)
            .putBoolean(KEY_SESSION_IS_GUEST, true)
            .apply()
    }

    fun getCurrentSession(): UserSession? {
        val isGuest = sessionPrefs.getBoolean(KEY_SESSION_IS_GUEST, false)
        if (isGuest) {
            return UserSession(
                userId = null,
                username = null,
                email = null,
                role = null,
                isGuest = true
            )
        }
        val userId = sessionPrefs.getLong(KEY_SESSION_USER_ID, -1L)
        if (userId < 0L) return null
        return UserSession(
            userId = userId,
            username = sessionPrefs.getString(KEY_SESSION_USERNAME, null),
            email = sessionPrefs.getString(KEY_SESSION_EMAIL, null),
            role = sessionPrefs.getString(KEY_SESSION_ROLE, null),
            isGuest = false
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
        private const val KEY_SESSION_IS_GUEST = "is_guest"
    }
}
