package com.lakescout.app.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lakescout.app.network.AuthRepository
import com.lakescout.app.network.errorMessage
import com.lakescout.app.network.models.LoginResponse
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

sealed class LoginEvent {
    data class Success(val response: LoginResponse?) : LoginEvent()
    data class InvalidCredentials(val message: String?) : LoginEvent()
    data class NetworkError(val detail: String) : LoginEvent()
}

class LoginViewModel(
    private val authRepository: AuthRepository = AuthRepository()
) : ViewModel() {

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _events = MutableSharedFlow<LoginEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<LoginEvent> = _events.asSharedFlow()

    fun login(email: String, password: String) {
        if (_isLoading.value) return

        viewModelScope.launch {
            _isLoading.value = true
            try {
                val response = authRepository.login(email, password)
                if (response.isSuccessful) {
                    _events.tryEmit(LoginEvent.Success(response.body()))
                } else {
                    val detail = response.errorMessage("")
                    _events.tryEmit(LoginEvent.InvalidCredentials(detail.ifBlank { null }))
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _events.tryEmit(LoginEvent.NetworkError(e.message.orEmpty()))
            } finally {
                _isLoading.value = false
            }
        }
    }
}
