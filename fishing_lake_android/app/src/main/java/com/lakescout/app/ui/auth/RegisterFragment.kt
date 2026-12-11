package com.lakescout.app.ui.auth

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.textfield.TextInputLayout
import com.lakescout.app.MainActivity
import com.lakescout.app.R
import com.lakescout.app.utils.RegistrationValidator
import com.lakescout.app.utils.SessionManager
import com.lakescout.app.utils.UserRole
import kotlinx.coroutines.launch

class RegisterFragment : Fragment(R.layout.fragment_register) {

    private lateinit var viewModel: RegisterViewModel
    private val sessionManager by lazy { SessionManager(requireContext()) }
    private var hasSubmittedOnce = false

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel = ViewModelProvider(this)[RegisterViewModel::class.java]

        val tilName = view.findViewById<TextInputLayout>(R.id.tilRegisterName)
        val tilEmail = view.findViewById<TextInputLayout>(R.id.tilRegisterEmail)
        val tilPassword = view.findViewById<TextInputLayout>(R.id.tilRegisterPassword)
        val tilConfirmPassword =
            view.findViewById<TextInputLayout>(R.id.tilRegisterConfirmPassword)

        val etName = view.findViewById<EditText>(R.id.etRegisterName)
        val etEmail = view.findViewById<EditText>(R.id.etRegisterEmail)
        val etPassword = view.findViewById<EditText>(R.id.etRegisterPassword)
        val etConfirmPassword = view.findViewById<EditText>(R.id.etRegisterConfirmPassword)
        val toggleRole = view.findViewById<MaterialButtonToggleGroup>(R.id.toggleRegisterRole)
        val tvRoleHint = view.findViewById<TextView>(R.id.tvRegisterRoleHint)
        val btnRegisterSubmit = view.findViewById<Button>(R.id.btnRegisterSubmit)
        val btnBackToLogin = view.findViewById<ImageButton>(R.id.btnBackToLogin)
        val btnGoToLogin = view.findViewById<Button>(R.id.btnGoToLogin)

        val returnToLogin: (View) -> Unit = {
            parentFragmentManager.popBackStack()
        }
        btnBackToLogin.setOnClickListener(returnToLogin)
        btnGoToLogin.setOnClickListener(returnToLogin)

        fun validateName(showEmptyError: Boolean): Boolean {
            val name = etName.text.toString().trim()
            return when {
                name.isEmpty() -> {
                    tilName.error = if (showEmptyError) getString(R.string.error_name_required) else null
                    false
                }

                !RegistrationValidator.isValidName(name) -> {
                    tilName.error = getString(R.string.error_name_required)
                    false
                }

                else -> {
                    tilName.error = null
                    true
                }
            }
        }

        fun validateEmail(showEmptyError: Boolean): Boolean {
            val email = etEmail.text.toString().trim()
            return when {
                email.isEmpty() -> {
                    tilEmail.error = if (showEmptyError) getString(R.string.error_email_required) else null
                    false
                }

                !RegistrationValidator.isValidEmail(email) -> {
                    tilEmail.error = getString(R.string.error_invalid_email)
                    false
                }

                else -> {
                    tilEmail.error = null
                    true
                }
            }
        }

        fun validatePassword(showEmptyError: Boolean): Boolean {
            val password = etPassword.text.toString()
            return when {
                password.isEmpty() -> {
                    tilPassword.error =
                        if (showEmptyError) getString(R.string.error_password_too_short) else null
                    false
                }

                !RegistrationValidator.isValidPasswordLength(password) -> {
                    tilPassword.error = getString(R.string.error_password_too_short)
                    false
                }

                else -> {
                    tilPassword.error = null
                    true
                }
            }
        }

        fun validateConfirmPassword(showEmptyError: Boolean): Boolean {
            val password = etPassword.text.toString()
            val confirmPassword = etConfirmPassword.text.toString()
            return when {
                confirmPassword.isEmpty() -> {
                    tilConfirmPassword.error =
                        if (showEmptyError) getString(R.string.error_confirm_password_required) else null
                    false
                }

                !RegistrationValidator.doPasswordsMatch(password, confirmPassword) -> {
                    tilConfirmPassword.error = getString(R.string.error_passwords_do_not_match)
                    false
                }

                else -> {
                    tilConfirmPassword.error = null
                    true
                }
            }
        }

        // Élő (gépelés közbeni) piros hibajelzés
        etName.doAfterTextChanged {
            validateName(showEmptyError = hasSubmittedOnce)
        }
        etEmail.doAfterTextChanged {
            validateEmail(showEmptyError = hasSubmittedOnce)
        }
        etPassword.doAfterTextChanged {
            validatePassword(showEmptyError = hasSubmittedOnce)
            if (etConfirmPassword.text.isNotEmpty() || hasSubmittedOnce) {
                validateConfirmPassword(showEmptyError = hasSubmittedOnce)
            }
        }
        etConfirmPassword.doAfterTextChanged {
            validateConfirmPassword(showEmptyError = hasSubmittedOnce)
        }

        toggleRole.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            tvRoleHint.setText(
                if (checkedId == R.id.btnRoleOwner) {
                    R.string.register_role_hint_owner
                } else {
                    R.string.register_role_hint_user
                }
            )
        }

        btnRegisterSubmit.setOnClickListener {
            hasSubmittedOnce = true
            val nameOk = validateName(showEmptyError = true)
            val emailOk = validateEmail(showEmptyError = true)
            val passwordOk = validatePassword(showEmptyError = true)
            val confirmOk = validateConfirmPassword(showEmptyError = true)

            if (!nameOk) {
                etName.requestFocus()
                return@setOnClickListener
            }
            if (!emailOk) {
                etEmail.requestFocus()
                return@setOnClickListener
            }
            if (!passwordOk) {
                etPassword.requestFocus()
                return@setOnClickListener
            }
            if (!confirmOk) {
                etConfirmPassword.requestFocus()
                return@setOnClickListener
            }

            val name = etName.text.toString().trim()
            val email = etEmail.text.toString().trim()
            val password = etPassword.text.toString()
            val selectedRole = if (toggleRole.checkedButtonId == R.id.btnRoleOwner) {
                UserRole.OWNER.apiValue
            } else {
                UserRole.USER.apiValue
            }

            viewModel.register(
                username = name,
                email = email,
                password = password,
                role = selectedRole
            )
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.isLoading.collect { loading ->
                        btnRegisterSubmit.isEnabled = !loading
                    }
                }
                launch {
                    viewModel.events.collect { event ->
                        when (event) {
                            is RegisterEvent.Success -> {
                                val body = event.response
                                body?.user?.let { user ->
                                    sessionManager.saveAuthenticatedSession(
                                        userId = user.userId,
                                        username = user.username,
                                        email = user.email,
                                        role = user.role,
                                        accessToken = body.accessToken
                                    )
                                }
                                Toast.makeText(
                                    requireContext(),
                                    body?.message ?: getString(R.string.success_registration),
                                    Toast.LENGTH_SHORT
                                ).show()
                                (activity as? MainActivity)?.openMap()
                            }

                            is RegisterEvent.Failed -> {
                                Toast.makeText(
                                    requireContext(),
                                    event.message ?: getString(R.string.error_registration_failed),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }

                            is RegisterEvent.ServerError -> {
                                Toast.makeText(
                                    requireContext(),
                                    getString(R.string.error_server, event.detail),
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
