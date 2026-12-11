package com.example.fishing_lake_android

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

class RegisterActivity : AppCompatActivity() {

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
                Toast.makeText(this, "Minden mező kitöltése kötelező!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            // Hálózati hívás indítása Háttérszálon (Coroutines)
            lifecycleScope.launch {
                try {
                    val request = RegisterRequest(username = name, email = email, password = password)
                    val response = RetrofitClient.instance.register(request)

                    if (response.isSuccessful) {
                        Toast.makeText(
                            this@RegisterActivity,
                            response.body()?.message ?: "Sikeres regisztráció!",
                            Toast.LENGTH_SHORT
                        ).show()

                        startActivity(Intent(this@RegisterActivity, MainActivity::class.java))
                        finishAffinity()
                    } else {
                        val errorMsg = response.errorMessage("Hiba történt a regisztráció során!")
                        Toast.makeText(this@RegisterActivity, errorMsg, Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Toast.makeText(this@RegisterActivity, "Szerverhiba: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}