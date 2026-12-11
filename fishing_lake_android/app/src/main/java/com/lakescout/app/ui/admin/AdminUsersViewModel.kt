package com.lakescout.app.ui.admin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lakescout.app.network.AdminRepository
import com.lakescout.app.network.errorMessage
import com.lakescout.app.network.models.AdminUserItem
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

sealed class AdminUiEvent {
    data class ToastMessage(val text: String) : AdminUiEvent()
    data class ErrorMessage(val text: String) : AdminUiEvent()
}

class AdminUsersViewModel(
    private val adminRepository: AdminRepository = AdminRepository()
) : ViewModel() {

    private val _users = MutableStateFlow<List<AdminUserItem>>(emptyList())
    val users: StateFlow<List<AdminUserItem>> = _users.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _events = MutableSharedFlow<AdminUiEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<AdminUiEvent> = _events.asSharedFlow()

    fun loadUsers() {
        viewModelScope.launch {
            _isLoading.value = true
            try {
                val response = adminRepository.getUsers()
                if (response.isSuccessful) {
                    _users.value = response.body().orEmpty()
                } else {
                    _events.tryEmit(
                        AdminUiEvent.ErrorMessage(
                            response.errorMessage("HTTP ${response.code()}")
                        )
                    )
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _events.tryEmit(AdminUiEvent.ErrorMessage(e.message.orEmpty()))
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun updateUser(userId: Long, role: String? = null, isActive: Boolean? = null) {
        viewModelScope.launch {
            _isLoading.value = true
            try {
                val response = adminRepository.updateUser(
                    userId = userId,
                    role = role,
                    isActive = isActive
                )
                if (response.isSuccessful) {
                    val msg = response.body()?.message ?: "Mentve!"
                    _events.tryEmit(AdminUiEvent.ToastMessage(msg))
                    loadUsers()
                } else {
                    _events.tryEmit(
                        AdminUiEvent.ErrorMessage(
                            response.errorMessage("HTTP ${response.code()}")
                        )
                    )
                    _isLoading.value = false
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _events.tryEmit(AdminUiEvent.ErrorMessage(e.message.orEmpty()))
                _isLoading.value = false
            }
        }
    }
}
