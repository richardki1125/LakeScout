package com.lakescout.app.ui.map

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.text.Editable
import android.text.Spannable
import android.text.SpannableString
import android.text.TextWatcher
import android.text.method.LinkMovementMethod
import android.text.style.URLSpan
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.lakescout.app.BuildConfig
import com.lakescout.app.R
import com.lakescout.app.data.model.Lake
import com.lakescout.app.data.session.SessionManager
import com.lakescout.app.map.MapManager
import kotlinx.coroutines.launch
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView

class MainActivity : AppCompatActivity() {

    private lateinit var mapView: MapView
    private lateinit var mapManager: MapManager
    private lateinit var mapListener: MapListener
    private lateinit var lakeSearchInput: AutoCompleteTextView
    private lateinit var lakeSearchAdapter: ArrayAdapter<Lake>
    private lateinit var viewModel: MainViewModel
    private val sessionManager by lazy { SessionManager(this) }

    private var hasCenteredOnLocation = false
    private var suppressNextSearch = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapManager.configure(this)
        setContentView(R.layout.activity_main)

        viewModel = ViewModelProvider(this)[MainViewModel::class.java]
        sessionManager.getCurrentSession()

        mapView = findViewById(R.id.map)
        val attribution = findViewById<TextView>(R.id.map_attribution)
        attribution.text = SpannableString(getString(R.string.map_attribution)).apply {
            setSpan(
                URLSpan("https://www.openstreetmap.org/copyright"),
                0,
                length,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        attribution.movementMethod = LinkMovementMethod.getInstance()
        lakeSearchInput = findViewById(R.id.lake_search)
        setupLakeSearch()
        mapManager = MapManager(this, mapView)

        mapManager.initMap(
            centerLatitude = savedInstanceState?.getDouble(STATE_CENTER_LATITUDE),
            centerLongitude = savedInstanceState?.getDouble(STATE_CENTER_LONGITUDE),
            zoom = savedInstanceState?.getDouble(STATE_ZOOM)
        )
        hasCenteredOnLocation =
            savedInstanceState?.getBoolean(STATE_HAS_CENTERED_ON_LOCATION) ?: false
        observeViewModel()
        setupMapListener()
        mapView.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val sizeChanged =
                right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop
            if (sizeChanged && right > left && bottom > top) {
                requestVisibleLakes()
            }
        }
        checkAndEnableLocation()
    }

    private fun observeViewModel() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.visibleLakes.collect { lakes ->
                        mapManager.displayLakes(lakes)
                    }
                }
                launch {
                    viewModel.searchResults.collect { results ->
                        lakeSearchAdapter.clear()
                        lakeSearchAdapter.addAll(results)
                        lakeSearchAdapter.notifyDataSetChanged()
                        if (lakeSearchInput.hasFocus() && results.isNotEmpty()) {
                            lakeSearchInput.showDropDown()
                        } else {
                            lakeSearchInput.dismissDropDown()
                        }
                    }
                }
                launch {
                    viewModel.errors.collect { event ->
                        when (event) {
                            is MapErrorEvent.SearchFailed -> Toast.makeText(
                                this@MainActivity,
                                getString(R.string.error_search_failed, event.detail),
                                Toast.LENGTH_SHORT
                            ).show()

                            is MapErrorEvent.SearchUnreachable -> Toast.makeText(
                                this@MainActivity,
                                getString(R.string.error_search_unreachable, event.detail),
                                Toast.LENGTH_SHORT
                            ).show()

                            is MapErrorEvent.LakesLoadFailed -> Toast.makeText(
                                this@MainActivity,
                                getString(R.string.error_lakes_load_failed, event.detail),
                                Toast.LENGTH_LONG
                            ).show()

                            is MapErrorEvent.BackendUnreachable -> Toast.makeText(
                                this@MainActivity,
                                getString(
                                    R.string.error_backend_unreachable,
                                    BuildConfig.BACKEND_BASE_URL,
                                    event.detail
                                ),
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            }
        }
    }

    private fun setupLakeSearch() {
        lakeSearchAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_dropdown_item_1line,
            mutableListOf()
        )
        lakeSearchInput.setAdapter(lakeSearchAdapter)

        lakeSearchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) =
                Unit

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (suppressNextSearch || lakeSearchInput.isPerformingCompletion) {
                    suppressNextSearch = false
                    return
                }
                viewModel.searchLakes(s?.toString().orEmpty())
            }

            override fun afterTextChanged(s: Editable?) = Unit
        })

        lakeSearchInput.setOnItemClickListener { _, _, position, _ ->
            val lake = lakeSearchAdapter.getItem(position) ?: return@setOnItemClickListener
            suppressNextSearch = true
            viewModel.clearSearchResults()
            lakeSearchInput.dismissDropDown()
            hideKeyboard()
            mapManager.displayLakes(listOf(lake))
            mapManager.centerOnLocation(GeoPoint(lake.lat, lake.lon), 15.0)
        }

        lakeSearchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                lakeSearchInput.dismissDropDown()
                hideKeyboard()
                true
            } else {
                false
            }
        }
    }

    private fun hideKeyboard() {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(lakeSearchInput.windowToken, 0)
    }

    private fun setupMapListener() {
        mapListener = object : MapListener {
            override fun onScroll(event: ScrollEvent?): Boolean {
                requestVisibleLakes()
                return true
            }

            override fun onZoom(event: ZoomEvent?): Boolean {
                requestVisibleLakes()
                return true
            }
        }
        mapView.addMapListener(mapListener)
    }

    private fun requestVisibleLakes() {
        val bounds = mapManager.boundingBox()
        viewModel.scheduleLakeLoad(
            zoomLevel = mapManager.zoomLevel(),
            minLatitude = bounds.latSouth,
            minLongitude = bounds.lonWest,
            maxLatitude = bounds.latNorth,
            maxLongitude = bounds.lonEast
        )
    }

    private fun checkAndEnableLocation() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ),
                LOCATION_PERMISSION_REQUEST_CODE
            )
        } else {
            enableLocation()
        }
    }

    private fun enableLocation() {
        mapManager.setupLocationOverlay { location ->
            runOnUiThread {
                if (!hasCenteredOnLocation) {
                    hasCenteredOnLocation = true
                    mapManager.centerOnLocation(location, 16.0)
                    requestVisibleLakes()
                }
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == LOCATION_PERMISSION_REQUEST_CODE) {
            if (grantResults.any { it == PackageManager.PERMISSION_GRANTED }) {
                enableLocation()
            } else {
                Toast.makeText(this, R.string.error_location_denied, Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::mapManager.isInitialized) mapManager.onResume()
    }

    override fun onPause() {
        super.onPause()
        if (::mapManager.isInitialized) mapManager.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        val center = mapView.mapCenter
        outState.putDouble(STATE_CENTER_LATITUDE, center.latitude)
        outState.putDouble(STATE_CENTER_LONGITUDE, center.longitude)
        outState.putDouble(STATE_ZOOM, mapManager.zoomLevel())
        outState.putBoolean(STATE_HAS_CENTERED_ON_LOCATION, hasCenteredOnLocation)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        if (::mapListener.isInitialized) mapView.removeMapListener(mapListener)
        if (::mapManager.isInitialized) mapManager.onDestroy()
        super.onDestroy()
    }

    private companion object {
        const val LOCATION_PERMISSION_REQUEST_CODE = 1001
        const val STATE_CENTER_LATITUDE = "map_center_latitude"
        const val STATE_CENTER_LONGITUDE = "map_center_longitude"
        const val STATE_ZOOM = "map_zoom"
        const val STATE_HAS_CENTERED_ON_LOCATION = "has_centered_on_location"
    }
}
