package com.lakescout.app.ui.map

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lakescout.app.data.api.errorMessage
import com.lakescout.app.data.model.Lake
import com.lakescout.app.data.repository.LakeRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

sealed class MapErrorEvent {
    data class SearchFailed(val detail: String) : MapErrorEvent()
    data class SearchUnreachable(val detail: String) : MapErrorEvent()
    data class LakesLoadFailed(val detail: String) : MapErrorEvent()
    data class BackendUnreachable(val detail: String) : MapErrorEvent()
}

class MainViewModel(
    private val lakeRepository: LakeRepository = LakeRepository()
) : ViewModel() {

    private val _visibleLakes = MutableStateFlow<List<Lake>>(emptyList())
    val visibleLakes: StateFlow<List<Lake>> = _visibleLakes.asStateFlow()

    private val _searchResults = MutableStateFlow<List<Lake>>(emptyList())
    val searchResults: StateFlow<List<Lake>> = _searchResults.asStateFlow()

    private val _errors = MutableSharedFlow<MapErrorEvent>(extraBufferCapacity = 4)
    val errors: SharedFlow<MapErrorEvent> = _errors.asSharedFlow()

    private var lakeLoadJob: Job? = null
    private var lakeSearchJob: Job? = null

    fun scheduleLakeLoad(
        zoomLevel: Double,
        minLatitude: Double,
        minLongitude: Double,
        maxLatitude: Double,
        maxLongitude: Double
    ) {
        lakeLoadJob?.cancel()
        lakeLoadJob = viewModelScope.launch {
            delay(LAKE_LOAD_DEBOUNCE_MS)
            if (zoomLevel < MIN_LAKE_ZOOM) {
                _visibleLakes.value = emptyList()
                return@launch
            }

            try {
                val response = lakeRepository.getLakes(
                    minLatitude = minLatitude,
                    minLongitude = minLongitude,
                    maxLatitude = maxLatitude,
                    maxLongitude = maxLongitude
                )
                if (response.isSuccessful) {
                    _visibleLakes.value = response.body().orEmpty()
                } else {
                    _errors.tryEmit(
                        MapErrorEvent.LakesLoadFailed(
                            response.errorMessage("HTTP ${response.code()}")
                        )
                    )
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _errors.tryEmit(MapErrorEvent.BackendUnreachable(e.message.orEmpty()))
            }
        }
    }

    fun searchLakes(query: String) {
        lakeSearchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.length < MIN_SEARCH_LENGTH) {
            _searchResults.value = emptyList()
            return
        }

        lakeSearchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            try {
                val response = lakeRepository.searchLakes(trimmed)
                if (response.isSuccessful) {
                    _searchResults.value = response.body().orEmpty()
                } else {
                    _errors.tryEmit(
                        MapErrorEvent.SearchFailed(
                            response.errorMessage("HTTP ${response.code()}")
                        )
                    )
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _errors.tryEmit(MapErrorEvent.SearchUnreachable(e.message.orEmpty()))
            }
        }
    }

    fun clearSearchResults() {
        lakeSearchJob?.cancel()
        _searchResults.value = emptyList()
    }

    companion object {
        const val MIN_LAKE_ZOOM = 12.0
        const val MIN_SEARCH_LENGTH = 2
        const val LAKE_LOAD_DEBOUNCE_MS = 250L
        const val SEARCH_DEBOUNCE_MS = 300L
    }
}
