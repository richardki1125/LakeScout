package com.lakescout.app.ui.login

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.lakescout.app.R
import com.lakescout.app.data.api.errorMessage
import com.lakescout.app.data.repository.AuthRepository
import com.lakescout.app.data.session.SessionManager
import com.lakescout.app.ui.map.MainActivity
import com.lakescout.app.ui.register.RegisterActivity
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

class LoginActivity : AppCompatActivity() {

    private val authRepository by lazy { AuthRepository() }
    private val sessionManager by lazy { SessionManager(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)

        val etEmail = findViewById<EditText>(R.id.etEmail)
        val etPassword = findViewById<EditText>(R.id.etPassword)
        val cbRememberLogin = findViewById<CheckBox>(R.id.cbRememberLogin)
        val btnLogin = findViewById<Button>(R.id.btnLogin)
        val btnGuest = findViewById<Button>(R.id.btnGuest)
        val btnGoToRegister = findViewById<Button>(R.id.btnGoToRegister)

        val saved = sessionManager.getSavedCredentials()
        etEmail.setText(saved.email)
        etPassword.setText(saved.password)
        cbRememberLogin.isChecked = saved.remember
        cbRememberLogin.setOnCheckedChangeListener { _, isChecked ->
            if (!isChecked) sessionManager.clearCredentials()
        }

        btnLogin.setOnClickListener {
            val email = etEmail.text.toString().trim()
            val password = etPassword.text.toString().trim()

            if (email.isEmpty() || password.isEmpty()) {
                Toast.makeText(this, R.string.error_fill_all_fields, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            lifecycleScope.launch {
                try {
                    val response = authRepository.login(email, password)

                    if (response.isSuccessful) {
                        val body = response.body()
                        if (body != null) {
                            sessionManager.saveAuthenticatedSession(
                                userId = body.userId,
                                username = body.username,
                                email = body.email,
                                role = body.role
                            )
                        }
                        if (cbRememberLogin.isChecked) {
                            sessionManager.saveCredentials(email, password)
                        } else {
                            sessionManager.clearCredentials()
                        }
                        Toast.makeText(
                            this@LoginActivity,
                            body?.message ?: getString(R.string.success_login),
                            Toast.LENGTH_SHORT
                        ).show()
                        navigateToMain()
                    } else {
                        val errorMsg = response.errorMessage(
                            getString(R.string.error_invalid_credentials)
                        )
                        Toast.makeText(this@LoginActivity, errorMsg, Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Toast.makeText(
                        this@LoginActivity,
                        getString(R.string.error_network, e.message.orEmpty()),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }

        btnGuest.setOnClickListener {
            sessionManager.saveGuestSession()
            navigateToMain()
        }

        btnGoToRegister.setOnClickListener {
            startActivity(Intent(this, RegisterActivity::class.java))
        }
    }

    private fun navigateToMain() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
