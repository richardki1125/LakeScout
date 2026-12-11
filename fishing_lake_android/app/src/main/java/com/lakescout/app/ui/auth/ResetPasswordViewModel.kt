package com.lakescout.app.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lakescout.app.network.AuthRepository
import com.lakescout.app.network.errorMessage
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

sealed class ResetPasswordEvent {
    data class CodeSent(val message: String) : ResetPasswordEvent()
    data class PasswordUpdated(val message: String) : ResetPasswordEvent()
    data class Error(val detail: String) : ResetPasswordEvent()
}

class ResetPasswordViewModel(
    private val authRepository: AuthRepository = AuthRepository()
) : ViewModel() {

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _codeStepVisible = MutableStateFlow(false)
    val codeStepVisible: StateFlow<Boolean> = _codeStepVisible.asStateFlow()

    private val _events = MutableSharedFlow<ResetPasswordEvent>(extraBufferCapacity = 2)
    val events: SharedFlow<ResetPasswordEvent> = _events.asSharedFlow()

    fun showCodeStep() {
        _codeStepVisible.value = true
    }

    fun requestResetCode(email: String) {
        if (_isLoading.value) return
        viewModelScope.launch {
            _isLoading.value = true
            try {
                val response = authRepository.requestPasswordReset(email)
                if (response.isSuccessful) {
                    _codeStepVisible.value = true
                    _events.tryEmit(
                        ResetPasswordEvent.CodeSent(
                            response.body()?.message ?: "A 6 jegyű visszaállító kód kiküldve!"
                        )
                    )
                } else {
                    _events.tryEmit(
                        ResetPasswordEvent.Error(
                            response.errorMessage("HTTP ${response.code()}")
                        )
                    )
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _events.tryEmit(ResetPasswordEvent.Error(e.message.orEmpty()))
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun confirmPasswordReset(email: String, code: String, newPassword: String) {
        if (_isLoading.value) return
        viewModelScope.launch {
            _isLoading.value = true
            try {
                val response = authRepository.resetPassword(
                    email = email,
                    code = code,
                    newPassword = newPassword
                )
                if (response.isSuccessful) {
                    _events.tryEmit(
                        ResetPasswordEvent.PasswordUpdated(
                            response.body()?.message ?: "A jelszó sikeresen frissítve!"
                        )
                    )
                } else {
                    _events.tryEmit(
                        ResetPasswordEvent.Error(
                            response.errorMessage("HTTP ${response.code()}")
                        )
                    )
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _events.tryEmit(ResetPasswordEvent.Error(e.message.orEmpty()))
            } finally {
                _isLoading.value = false
            }
        }
    }
}
