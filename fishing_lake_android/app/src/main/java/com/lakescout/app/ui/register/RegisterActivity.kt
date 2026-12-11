package com.lakescout.app.ui.register

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.lakescout.app.R
import com.lakescout.app.data.api.errorMessage
import com.lakescout.app.data.repository.AuthRepository
import com.lakescout.app.data.session.SessionManager
import com.lakescout.app.ui.map.MainActivity
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

class RegisterActivity : AppCompatActivity() {

    private val authRepository by lazy { AuthRepository() }
    private val sessionManager by lazy { SessionManager(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_register)

        val etName = findViewById<EditText>(R.id.etRegisterName)
        val etEmail = findViewById<EditText>(R.id.etRegisterEmail)
        val etPassword = findViewById<EditText>(R.id.etRegisterPassword)
        val btnRegisterSubmit = findViewById<Button>(R.id.btnRegisterSubmit)

        btnRegisterSubmit.setOnClickListener {
            val name = etName.text.toString().trim()
            val email = etEmail.text.toString().trim()
            val password = etPassword.text.toString().trim()

            if (name.isEmpty() || email.isEmpty() || password.isEmpty()) {
                Toast.makeText(this, R.string.error_all_fields_required, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            lifecycleScope.launch {
                try {
                    val response = authRepository.register(
                        username = name,
                        email = email,
                        password = password
                    )

                    if (response.isSuccessful) {
                        val body = response.body()
                        body?.user?.let { user ->
                            sessionManager.saveAuthenticatedSession(
                                userId = user.userId,
                                username = user.username,
                                email = user.email,
                                role = user.role
                            )
                        }
                        Toast.makeText(
                            this@RegisterActivity,
                            body?.message ?: getString(R.string.success_registration),
                            Toast.LENGTH_SHORT
                        ).show()

                        startActivity(Intent(this@RegisterActivity, MainActivity::class.java))
                        finishAffinity()
                    } else {
                        val errorMsg = response.errorMessage(
                            getString(R.string.error_registration_failed)
                        )
                        Toast.makeText(this@RegisterActivity, errorMsg, Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Toast.makeText(
                        this@RegisterActivity,
                        getString(R.string.error_server, e.message.orEmpty()),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }
}
