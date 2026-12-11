package com.lakescout.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lakescout.app.utils.SessionManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class SplashDestination {
    LOGIN,
    MAP
}

class SplashViewModel : ViewModel() {

    private val _destination = MutableStateFlow<SplashDestination?>(null)
    val destination: StateFlow<SplashDestination?> = _destination.asStateFlow()

    fun resolveStartDestination(sessionManager: SessionManager) {
        if (_destination.value != null) return

        viewModelScope.launch {
            delay(SPLASH_DELAY_MS)
            // Always warm up SessionManager; start on LOGIN so saved credentials
            // or guest mode can be chosen explicitly until logout/profile UI is added.
            sessionManager.getCurrentSession()
            _destination.value = SplashDestination.LOGIN
        }
    }

    private companion object {
        const val SPLASH_DELAY_MS = 700L
    }
}
