package com.lakescout.app.ui.auth

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.Toast
import androidx.core.os.bundleOf
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.textfield.TextInputLayout
import com.lakescout.app.R
import com.lakescout.app.utils.RegistrationValidator
import kotlinx.coroutines.launch

class ResetPasswordFragment : Fragment(R.layout.fragment_reset_password) {

    private lateinit var viewModel: ResetPasswordViewModel
    private var hasSubmittedReset = false

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel = ViewModelProvider(this)[ResetPasswordViewModel::class.java]

        val tilEmail = view.findViewById<TextInputLayout>(R.id.tilResetEmail)
        val tilCode = view.findViewById<TextInputLayout>(R.id.tilResetCode)
        val tilNewPassword = view.findViewById<TextInputLayout>(R.id.tilNewPassword)
        val tilConfirmPassword = view.findViewById<TextInputLayout>(R.id.tilConfirmNewPassword)

        val etEmail = view.findViewById<EditText>(R.id.etResetEmail)
        val etCode = view.findViewById<EditText>(R.id.etResetCode)
        val etNewPassword = view.findViewById<EditText>(R.id.etNewPassword)
        val etConfirmPassword = view.findViewById<EditText>(R.id.etConfirmNewPassword)

        val btnSendCode = view.findViewById<Button>(R.id.btnSendResetCode)
        val btnAlreadyHaveCode = view.findViewById<Button>(R.id.btnAlreadyHaveCode)
        val layoutStepTwo = view.findViewById<View>(R.id.layoutResetStepTwo)
        val btnConfirmReset = view.findViewById<Button>(R.id.btnConfirmResetPassword)

        view.findViewById<ImageButton>(R.id.btnBackFromReset).setOnClickListener {
            parentFragmentManager.popBackStack()
        }

        if (savedInstanceState == null) {
            arguments?.getString(ARG_PREFILL_EMAIL)?.takeIf { it.isNotBlank() }?.let { prefill ->
                etEmail.setText(prefill)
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

        fun validateCode(showEmptyError: Boolean): Boolean {
            val code = etCode.text.toString().trim()
            return when {
                code.isEmpty() -> {
                    tilCode.error = if (showEmptyError) getString(R.string.error_reset_code_invalid) else null
                    false
                }

                !RegistrationValidator.isValidResetCode(code) -> {
                    tilCode.error = getString(R.string.error_reset_code_invalid)
                    false
                }

                else -> {
                    tilCode.error = null
                    true
                }
            }
        }

        fun validateNewPassword(showEmptyError: Boolean): Boolean {
            val password = etNewPassword.text.toString()
            return when {
                password.isEmpty() -> {
                    tilNewPassword.error =
                        if (showEmptyError) getString(R.string.error_password_too_short) else null
                    false
                }

                !RegistrationValidator.isValidPasswordLength(password) -> {
                    tilNewPassword.error = getString(R.string.error_password_too_short)
                    false
                }

                else -> {
                    tilNewPassword.error = null
                    true
                }
            }
        }

        fun validateConfirmPassword(showEmptyError: Boolean): Boolean {
            val password = etNewPassword.text.toString()
            val confirm = etConfirmPassword.text.toString()
            return when {
                confirm.isEmpty() -> {
                    tilConfirmPassword.error =
                        if (showEmptyError) getString(R.string.error_confirm_password_required) else null
                    false
                }

                !RegistrationValidator.doPasswordsMatch(password, confirm) -> {
                    tilConfirmPassword.error = getString(R.string.error_passwords_do_not_match)
                    false
                }

                else -> {
                    tilConfirmPassword.error = null
                    true
                }
            }
        }

        etEmail.doAfterTextChanged { validateEmail(showEmptyError = false) }
        etCode.doAfterTextChanged { validateCode(showEmptyError = hasSubmittedReset) }
        etNewPassword.doAfterTextChanged {
            validateNewPassword(showEmptyError = hasSubmittedReset)
            if (etConfirmPassword.text.isNotEmpty() || hasSubmittedReset) {
                validateConfirmPassword(showEmptyError = hasSubmittedReset)
            }
        }
        etConfirmPassword.doAfterTextChanged {
            validateConfirmPassword(showEmptyError = hasSubmittedReset)
        }

        btnSendCode.setOnClickListener {
            if (!validateEmail(showEmptyError = true)) {
                etEmail.requestFocus()
                return@setOnClickListener
            }
            viewModel.requestResetCode(etEmail.text.toString().trim())
        }

        btnAlreadyHaveCode.setOnClickListener {
            viewModel.showCodeStep()
        }

        btnConfirmReset.setOnClickListener {
            hasSubmittedReset = true
            val emailOk = validateEmail(showEmptyError = true)
            val codeOk = validateCode(showEmptyError = true)
            val passOk = validateNewPassword(showEmptyError = true)
            val confirmOk = validateConfirmPassword(showEmptyError = true)

            if (!emailOk) {
                etEmail.requestFocus()
                return@setOnClickListener
            }
            if (!codeOk) {
                etCode.requestFocus()
                return@setOnClickListener
            }
            if (!passOk) {
                etNewPassword.requestFocus()
                return@setOnClickListener
            }
            if (!confirmOk) {
                etConfirmPassword.requestFocus()
                return@setOnClickListener
            }

            viewModel.confirmPasswordReset(
                email = etEmail.text.toString().trim(),
                code = etCode.text.toString().trim(),
                newPassword = etNewPassword.text.toString()
            )
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.isLoading.collect { loading ->
                        btnSendCode.isEnabled = !loading
                        btnConfirmReset.isEnabled = !loading
                    }
                }
                launch {
                    viewModel.codeStepVisible.collect { visible ->
                        layoutStepTwo.visibility = if (visible) View.VISIBLE else View.GONE
                        btnAlreadyHaveCode.visibility = if (visible) View.GONE else View.VISIBLE
                        btnSendCode.setText(
                            if (visible) R.string.reset_resend_code else R.string.reset_send_code
                        )
                    }
                }
                launch {
                    viewModel.events.collect { event ->
                        when (event) {
                            is ResetPasswordEvent.CodeSent -> {
                                Toast.makeText(
                                    requireContext(),
                                    event.message,
                                    Toast.LENGTH_LONG
                                ).show()
                                etCode.requestFocus()
                            }

                            is ResetPasswordEvent.PasswordUpdated -> {
                                Toast.makeText(
                                    requireContext(),
                                    event.message,
                                    Toast.LENGTH_LONG
                                ).show()
                                parentFragmentManager.popBackStack()
                            }

                            is ResetPasswordEvent.Error -> {
                                Toast.makeText(
                                    requireContext(),
                                    event.detail,
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                }
            }
        }
    }

    companion object {
        private const val ARG_PREFILL_EMAIL = "prefill_email"

        fun newInstance(prefillEmail: String? = null): ResetPasswordFragment =
            ResetPasswordFragment().apply {
                arguments = bundleOf(ARG_PREFILL_EMAIL to prefillEmail)
            }
    }
}
