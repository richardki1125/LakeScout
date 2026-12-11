package com.lakescout.app.ui.map

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lakescout.app.network.AuthRepository
import com.lakescout.app.network.LakeRepository
import com.lakescout.app.network.errorMessage
import com.lakescout.app.network.models.Lake
import com.lakescout.app.network.models.LakeCreateRequest
import com.lakescout.app.network.models.LakeDetail
import com.lakescout.app.network.models.LakeUpdateRequest
import com.lakescout.app.network.models.MapItem
import com.lakescout.app.network.models.UserProfileResponse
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

data class MapUiState(
    val items: List<MapItem> = emptyList(),
    val totalCount: Int = 0,
    val zoom: Double = MapManager.DEFAULT_ROMANIA_ZOOM,
    val isLoading: Boolean = false
)

data class SelectedLakeState(
    val item: MapItem,
    val detail: LakeDetail? = null,
    val isLoadingDetail: Boolean = false
)

data class SearchUiState(
    val query: String = "",
    val results: List<Lake> = emptyList(),
    val isSearching: Boolean = false,
    val hasSearched: Boolean = false
)

sealed class MapErrorEvent {
    data class SearchFailed(val detail: String) : MapErrorEvent()
    data class SearchUnreachable(val detail: String) : MapErrorEvent()
    data class LakesLoadFailed(val detail: String) : MapErrorEvent()
    data class BackendUnreachable(val detail: String) : MapErrorEvent()
    data class ActionFailed(val detail: String) : MapErrorEvent()
}

sealed class MapActionEvent {
    data class LakeCreated(val message: String, val item: MapItem) : MapActionEvent()
    data class LakeUpdated(val message: String) : MapActionEvent()
    data class LakeDeleted(val message: String) : MapActionEvent()
    data class ProfileRefreshed(val profile: UserProfileResponse) : MapActionEvent()
}

class MapViewModel(
    private val lakeRepository: LakeRepository = LakeRepository(),
    private val authRepository: AuthRepository = AuthRepository()
) : ViewModel() {

    private val _mapState = MutableStateFlow(MapUiState())
    val mapState: StateFlow<MapUiState> = _mapState.asStateFlow()

    private val _selectedLake = MutableStateFlow<SelectedLakeState?>(null)
    val selectedLake: StateFlow<SelectedLakeState?> = _selectedLake.asStateFlow()

    private val _searchState = MutableStateFlow(SearchUiState())
    val searchState: StateFlow<SearchUiState> = _searchState.asStateFlow()

    private val _errors = MutableSharedFlow<MapErrorEvent>(extraBufferCapacity = 4)
    val errors: SharedFlow<MapErrorEvent> = _errors.asSharedFlow()

    private val _actions = MutableSharedFlow<MapActionEvent>(extraBufferCapacity = 4)
    val actions: SharedFlow<MapActionEvent> = _actions.asSharedFlow()

    private var lakeLoadJob: Job? = null
    private var lakeSearchJob: Job? = null
    private var detailJob: Job? = null

    fun refreshProfile() {
        viewModelScope.launch {
            try {
                val response = authRepository.getCurrentProfile()
                if (response.isSuccessful) {
                    response.body()?.let { profile ->
                        _actions.tryEmit(MapActionEvent.ProfileRefreshed(profile))
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
            }
        }
    }

    fun scheduleMapLoad(
        zoomLevel: Double,
        minLatitude: Double,
        minLongitude: Double,
        maxLatitude: Double,
        maxLongitude: Double
    ) {
        lakeLoadJob?.cancel()
        lakeLoadJob = viewModelScope.launch {
            delay(MAP_LOAD_DEBOUNCE_MS)

            val padded = expandBounds(
                minLat = minLatitude,
                minLon = minLongitude,
                maxLat = maxLatitude,
                maxLon = maxLongitude,
                paddingFraction = VIEWPORT_PADDING_FRACTION
            )
            _mapState.value = _mapState.value.copy(isLoading = true, zoom = zoomLevel)

            try {
                val response = lakeRepository.getMapItems(
                    minLatitude = padded.minLat,
                    minLongitude = padded.minLon,
                    maxLatitude = padded.maxLat,
                    maxLongitude = padded.maxLon,
                    zoom = zoomLevel
                )
                if (response.isSuccessful) {
                    val body = response.body()
                    val serverItems = body?.items.orEmpty()
                    val mergedItems = ensureSelectedLakePresent(serverItems)
                    _mapState.value = MapUiState(
                        items = mergedItems,
                        totalCount = body?.totalCount ?: mergedItems.sumOf { it.count },
                        zoom = zoomLevel,
                        isLoading = false
                    )
                } else {
                    _mapState.value = _mapState.value.copy(isLoading = false)
                    _errors.tryEmit(
                        MapErrorEvent.LakesLoadFailed(
                            response.errorMessage("HTTP ${response.code()}")
                        )
                    )
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _mapState.value = _mapState.value.copy(isLoading = false)
                _errors.tryEmit(MapErrorEvent.BackendUnreachable(e.message.orEmpty()))
            }
        }
    }

    fun createLake(request: LakeCreateRequest, photoUrl: String? = null) {
        viewModelScope.launch {
            try {
                val response = lakeRepository.createLake(request)
                if (response.isSuccessful) {
                    val body = response.body()
                    if (body != null) {
                        if (!photoUrl.isNullOrBlank()) {
                            runCatching {
                                lakeRepository.addLakePhoto(body.lakeId, photoUrl.trim())
                            }
                        }
                        val createdItem = MapItem(
                            type = MapItem.TYPE_LAKE,
                            id = "lake:${body.lakeId}",
                            lakeId = body.lakeId,
                            name = request.name,
                            county = request.county,
                            pricePerDay = request.pricePerDay,
                            ownerId = body.ownerId,
                            count = 1,
                            lat = request.lat,
                            lon = request.lon
                        )
                        selectLake(createdItem)
                        _actions.tryEmit(MapActionEvent.LakeCreated(body.message, createdItem))
                    }
                } else {
                    _errors.tryEmit(
                        MapErrorEvent.ActionFailed(
                            response.errorMessage("HTTP ${response.code()}")
                        )
                    )
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _errors.tryEmit(MapErrorEvent.ActionFailed(e.message.orEmpty()))
            }
        }
    }

    fun updateLake(lakeId: Long, request: LakeUpdateRequest, photoUrl: String? = null) {
        viewModelScope.launch {
            try {
                val response = lakeRepository.updateLake(lakeId, request)
                if (response.isSuccessful) {
                    val msg = response.body()?.message ?: "A tó adatai sikeresen frissültek!"
                    if (!photoUrl.isNullOrBlank()) {
                        runCatching {
                            lakeRepository.addLakePhoto(lakeId, photoUrl.trim())
                        }
                    }
                    val current = _selectedLake.value?.item
                    if (current != null && current.lakeId == lakeId) {
                        selectLake(
                            current.copy(
                                name = request.name ?: current.name,
                                county = request.county ?: current.county,
                                pricePerDay = request.pricePerDay ?: current.pricePerDay
                            )
                        )
                    }
                    _actions.tryEmit(MapActionEvent.LakeUpdated(msg))
                } else {
                    _errors.tryEmit(
                        MapErrorEvent.ActionFailed(
                            response.errorMessage("HTTP ${response.code()}")
                        )
                    )
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _errors.tryEmit(MapErrorEvent.ActionFailed(e.message.orEmpty()))
            }
        }
    }

    fun deleteLake(lakeId: Long) {
        viewModelScope.launch {
            try {
                val response = lakeRepository.deleteLake(lakeId)
                if (response.isSuccessful) {
                    val msg = response.body()?.message ?: "Horgásztó törölve."
                    clearSelection()
                    val filtered = _mapState.value.items.filterNot { it.lakeId == lakeId }
                    _mapState.value = _mapState.value.copy(
                        items = filtered,
                        totalCount = (_mapState.value.totalCount - 1).coerceAtLeast(0)
                    )
                    _actions.tryEmit(MapActionEvent.LakeDeleted(msg))
                } else {
                    _errors.tryEmit(
                        MapErrorEvent.ActionFailed(
                            response.errorMessage("HTTP ${response.code()}")
                        )
                    )
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _errors.tryEmit(MapErrorEvent.ActionFailed(e.message.orEmpty()))
            }
        }
    }

    fun selectLake(item: MapItem) {
        if (!item.isLake) return
        detailJob?.cancel()
        _selectedLake.value = SelectedLakeState(
            item = item,
            detail = null,
            isLoadingDetail = item.lakeId != null
        )

        val current = _mapState.value
        if (current.items.none { it.id == item.id }) {
            _mapState.value = current.copy(items = current.items + item)
        }

        val lakeId = item.lakeId ?: return
        detailJob = viewModelScope.launch {
            try {
                val response = lakeRepository.getLakeDetail(lakeId)
                val detail = if (response.isSuccessful) response.body() else null
                val latest = _selectedLake.value
                if (latest?.item?.id == item.id) {
                    _selectedLake.value = latest.copy(
                        item = latest.item.copy(ownerId = detail?.ownerId ?: latest.item.ownerId),
                        detail = detail,
                        isLoadingDetail = false
                    )
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                val latest = _selectedLake.value
                if (latest?.item?.id == item.id) {
                    _selectedLake.value = latest.copy(isLoadingDetail = false)
                }
            }
        }
    }

    fun selectSearchedLake(lake: Lake) {
        val item = MapItem.fromLake(lake)
        // Update zoom to SEARCH_FOCUS_ZOOM immediately so the selected lake renders right away
        // as a prominent coral teardrop pin with its pill label instead of a tiny dot.
        val current = _mapState.value
        val updatedItems = if (current.items.any { it.id == item.id }) {
            current.items
        } else {
            current.items + item
        }
        _mapState.value = current.copy(
            items = updatedItems,
            zoom = SEARCH_FOCUS_ZOOM
        )
        selectLake(item)
    }

    fun clearSelection() {
        detailJob?.cancel()
        _selectedLake.value = null
    }

    fun searchLakes(query: String) {
        lakeSearchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.length < MIN_SEARCH_LENGTH) {
            _searchState.value = SearchUiState(query = trimmed)
            return
        }

        _searchState.value = _searchState.value.copy(
            query = trimmed,
            isSearching = true
        )

        lakeSearchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            try {
                val response = lakeRepository.searchLakes(trimmed)
                if (response.isSuccessful) {
                    _searchState.value = SearchUiState(
                        query = trimmed,
                        results = response.body().orEmpty(),
                        isSearching = false,
                        hasSearched = true
                    )
                } else {
                    _searchState.value = _searchState.value.copy(
                        isSearching = false,
                        hasSearched = true
                    )
                    _errors.tryEmit(
                        MapErrorEvent.SearchFailed(
                            response.errorMessage("HTTP ${response.code()}")
                        )
                    )
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _searchState.value = _searchState.value.copy(
                    isSearching = false,
                    hasSearched = true
                )
                _errors.tryEmit(MapErrorEvent.SearchUnreachable(e.message.orEmpty()))
            }
        }
    }

    fun clearSearchResults() {
        lakeSearchJob?.cancel()
        _searchState.value = SearchUiState()
    }

    private fun ensureSelectedLakePresent(items: List<MapItem>): List<MapItem> {
        val selected = _selectedLake.value?.item ?: return items
        return if (items.any { it.id == selected.id }) items else items + selected
    }

    data class GeoBounds(
        val minLat: Double,
        val minLon: Double,
        val maxLat: Double,
        val maxLon: Double
    )

    companion object {
        const val MIN_SEARCH_LENGTH = 2
        const val MAP_LOAD_DEBOUNCE_MS = 220L
        const val SEARCH_DEBOUNCE_MS = 150L
        const val SEARCH_FOCUS_ZOOM = 15.5
        const val VIEWPORT_PADDING_FRACTION = 0.20

        fun expandBounds(
            minLat: Double,
            minLon: Double,
            maxLat: Double,
            maxLon: Double,
            paddingFraction: Double = VIEWPORT_PADDING_FRACTION
        ): GeoBounds {
            val latSpan = (maxLat - minLat).coerceAtLeast(0.001)
            val latPad = latSpan * paddingFraction
            val paddedMinLat = (minLat - latPad).coerceAtLeast(-85.0)
            val paddedMaxLat = (maxLat + latPad).coerceAtMost(85.0)

            return if (minLon < maxLon) {
                val lonSpan = (maxLon - minLon).coerceAtLeast(0.001)
                val lonPad = lonSpan * paddingFraction
                GeoBounds(
                    minLat = paddedMinLat,
                    minLon = (minLon - lonPad).coerceAtLeast(-180.0),
                    maxLat = paddedMaxLat,
                    maxLon = (maxLon + lonPad).coerceAtMost(180.0)
                )
            } else {
                GeoBounds(
                    minLat = paddedMinLat,
                    minLon = minLon,
                    maxLat = paddedMaxLat,
                    maxLon = maxLon
                )
            }
        }
    }
}
