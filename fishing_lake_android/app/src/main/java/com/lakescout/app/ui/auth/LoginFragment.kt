package com.lakescout.app.ui.auth

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.lakescout.app.MainActivity
import com.lakescout.app.R
import com.lakescout.app.utils.SessionManager
import kotlinx.coroutines.launch

class LoginFragment : Fragment(R.layout.fragment_login) {

    private lateinit var viewModel: LoginViewModel
    private val sessionManager by lazy { SessionManager(requireContext()) }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel = ViewModelProvider(this)[LoginViewModel::class.java]

        val etEmail = view.findViewById<EditText>(R.id.etEmail)
        val etPassword = view.findViewById<EditText>(R.id.etPassword)
        val cbRememberLogin = view.findViewById<CheckBox>(R.id.cbRememberLogin)
        val btnLogin = view.findViewById<Button>(R.id.btnLogin)
        val btnForgotPassword = view.findViewById<Button>(R.id.btnForgotPassword)
        val btnGuest = view.findViewById<Button>(R.id.btnGuest)
        val btnGoToRegister = view.findViewById<Button>(R.id.btnGoToRegister)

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
                Toast.makeText(
                    requireContext(),
                    R.string.error_fill_all_fields,
                    Toast.LENGTH_SHORT
                ).show()
                return@setOnClickListener
            }

            viewModel.login(email, password)
        }

        btnForgotPassword.setOnClickListener {
            val typedEmail = etEmail.text.toString().trim()
            (activity as? MainActivity)?.openResetPassword(typedEmail.takeIf { it.isNotEmpty() })
        }

        btnGuest.setOnClickListener {
            sessionManager.saveGuestSession()
            (activity as? MainActivity)?.openMap()
        }

        btnGoToRegister.setOnClickListener {
            (activity as? MainActivity)?.openRegister()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.isLoading.collect { loading ->
                        btnLogin.isEnabled = !loading
                    }
                }
                launch {
                    viewModel.events.collect { event ->
                        when (event) {
                            is LoginEvent.Success -> {
                                val email = etEmail.text.toString().trim()
                                val password = etPassword.text.toString().trim()
                                event.response?.let { body ->
                                    sessionManager.saveAuthenticatedSession(
                                        userId = body.userId,
                                        username = body.username,
                                        email = body.email,
                                        role = body.role,
                                        accessToken = body.accessToken
                                    )
                                }
                                if (cbRememberLogin.isChecked) {
                                    sessionManager.saveCredentials(email, password)
                                } else {
                                    sessionManager.clearCredentials()
                                }
                                Toast.makeText(
                                    requireContext(),
                                    event.response?.message ?: getString(R.string.success_login),
                                    Toast.LENGTH_SHORT
                                ).show()
                                (activity as? MainActivity)?.openMap()
                            }

                            is LoginEvent.InvalidCredentials -> {
                                Toast.makeText(
                                    requireContext(),
                                    event.message ?: getString(R.string.error_invalid_credentials),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }

                            is LoginEvent.NetworkError -> {
                                Toast.makeText(
                                    requireContext(),
                                    getString(R.string.error_network, event.detail),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                }
            }
        }
    }
}
