package com.lakescout.app.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lakescout.app.network.AuthRepository
import com.lakescout.app.network.errorMessage
import com.lakescout.app.network.models.RegisterResponse
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

sealed class RegisterEvent {
    data class Success(val response: RegisterResponse?) : RegisterEvent()
    data class Failed(val message: String?) : RegisterEvent()
    data class ServerError(val detail: String) : RegisterEvent()
}

class RegisterViewModel(
    private val authRepository: AuthRepository = AuthRepository()
) : ViewModel() {

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _events = MutableSharedFlow<RegisterEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<RegisterEvent> = _events.asSharedFlow()

    fun register(username: String, email: String, password: String, role: String = "user") {
        if (_isLoading.value) return

        viewModelScope.launch {
            _isLoading.value = true
            try {
                val response = authRepository.register(
                    username = username,
                    email = email,
                    password = password,
                    role = role
                )
                if (response.isSuccessful) {
                    _events.tryEmit(RegisterEvent.Success(response.body()))
                } else {
                    val detail = response.errorMessage("")
                    _events.tryEmit(RegisterEvent.Failed(detail.ifBlank { null }))
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _events.tryEmit(RegisterEvent.ServerError(e.message.orEmpty()))
            } finally {
                _isLoading.value = false
            }
        }
    }
}
