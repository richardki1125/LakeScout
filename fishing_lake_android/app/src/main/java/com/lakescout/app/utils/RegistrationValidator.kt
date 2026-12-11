package com.lakescout.app.utils

object RegistrationValidator {
    const val MIN_NAME_LENGTH = 2
    const val MIN_PASSWORD_LENGTH = 8

    private val EMAIL_REGEX = Regex("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")
    private val RESET_CODE_REGEX = Regex("^\\d{6}$")

    fun isValidName(name: String): Boolean = name.trim().length >= MIN_NAME_LENGTH

    fun isValidEmail(email: String): Boolean = EMAIL_REGEX.matches(email.trim())

    fun isValidPasswordLength(password: String): Boolean =
        password.length >= MIN_PASSWORD_LENGTH

    fun doPasswordsMatch(password: String, confirmPassword: String): Boolean =
        password == confirmPassword

    fun isValidResetCode(code: String): Boolean = RESET_CODE_REGEX.matches(code.trim())
}
