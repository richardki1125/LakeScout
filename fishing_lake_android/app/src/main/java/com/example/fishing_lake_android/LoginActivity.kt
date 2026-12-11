package com.example.fishing_lake_android

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

class LoginActivity : AppCompatActivity() {

    private val loginPreferences by lazy {
        val masterKey = MasterKey.Builder(this)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            this,
            "saved_login",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)

        val etEmail = findViewById<EditText>(R.id.etEmail)
        val etPassword = findViewById<EditText>(R.id.etPassword)
        val cbRememberLogin = findViewById<CheckBox>(R.id.cbRememberLogin)
        val btnLogin = findViewById<Button>(R.id.btnLogin)
        val btnGuest = findViewById<Button>(R.id.btnGuest)
        val btnGoToRegister = findViewById<Button>(R.id.btnGoToRegister)

        etEmail.setText(loginPreferences.getString(KEY_EMAIL, "").orEmpty())
        etPassword.setText(loginPreferences.getString(KEY_PASSWORD, "").orEmpty())
        cbRememberLogin.isChecked = loginPreferences.getBoolean(KEY_REMEMBER, false)
        cbRememberLogin.setOnCheckedChangeListener { _, isChecked ->
            if (!isChecked) loginPreferences.edit().clear().apply()
        }

        // Bejelentkezés gomb kezelése (PostgreSQL backend ellenőrzés)
        btnLogin.setOnClickListener {
            val email = etEmail.text.toString().trim()
            val password = etPassword.text.toString().trim()

            if (email.isEmpty() || password.isEmpty()) {
                Toast.makeText(this, "Kérjük, töltsd ki az összes mezőt!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            // Hálózati hívás a backend felé háttérszálon (Coroutines)
            lifecycleScope.launch {
                try {
                    val request = LoginRequest(email, password)
                    val response = RetrofitClient.instance.login(request)

                    if (response.isSuccessful) {
                        if (cbRememberLogin.isChecked) {
                            loginPreferences.edit()
                                .putString(KEY_EMAIL, email)
                                .putString(KEY_PASSWORD, password)
                                .putBoolean(KEY_REMEMBER, true)
                                .apply()
                        } else {
                            loginPreferences.edit().clear().apply()
                        }
                        Toast.makeText(
                            this@LoginActivity,
                            response.body()?.message ?: "Sikeres bejelentkezés!",
                            Toast.LENGTH_SHORT
                        ).show()
                        navigateToMain()
                    } else {
                        val errorMsg = response.errorMessage("Hibás e-mail cím vagy jelszó!")
                        Toast.makeText(this@LoginActivity, errorMsg, Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Toast.makeText(this@LoginActivity, "Hálózati hiba: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }

        // Továbblépés vendégként
        btnGuest.setOnClickListener {
            navigateToMain()
        }

        // Átlépés a Regisztrációs képernyőre
        btnGoToRegister.setOnClickListener {
            val intent = Intent(this, RegisterActivity::class.java)
            startActivity(intent)
        }
    }

    private fun navigateToMain() {
        val intent = Intent(this, MainActivity::class.java)
        startActivity(intent)
        finish() // Lezárja a LoginActivity-t, így a Vissza gombbal nem lehet ide visszatérni
    }

    private companion object {
        const val KEY_EMAIL = "email"
        const val KEY_PASSWORD = "password"
        const val KEY_REMEMBER = "remember"
    }
}