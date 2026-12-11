package com.example.fishing_lake_android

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
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import kotlin.coroutines.cancellation.CancellationException

class MainActivity : AppCompatActivity() {

    private lateinit var mapView: MapView
    private lateinit var mapManager: MapManager
    private lateinit var mapListener: MapListener
    private lateinit var lakeSearchInput: AutoCompleteTextView
    private lateinit var lakeSearchAdapter: ArrayAdapter<Lake>
    private var lakeLoadJob: Job? = null
    private var lakeSearchJob: Job? = null
    private var hasCenteredOnLocation = false

    private val LOCATION_PERMISSION_REQUEST_CODE = 1001
    private val MIN_LAKE_ZOOM = 12.0
    private val LAKE_LOAD_DEBOUNCE_MS = 250L
    private val STATE_CENTER_LATITUDE = "map_center_latitude"
    private val STATE_CENTER_LONGITUDE = "map_center_longitude"
    private val STATE_ZOOM = "map_zoom"
    private val STATE_HAS_CENTERED_ON_LOCATION = "has_centered_on_location"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapManager.configure(this)
        setContentView(R.layout.activity_main)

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
        setupMapListener()
        mapView.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val sizeChanged =
                right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop
            if (sizeChanged && right > left && bottom > top) {
                scheduleLakeLoad()
            }
        }
        checkAndEnableLocation()
    }

    private fun setupLakeSearch() {
        lakeSearchAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_dropdown_item_1line,
            mutableListOf()
        )
        lakeSearchInput.setAdapter(lakeSearchAdapter)

        lakeSearchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchLakes(s?.toString().orEmpty())
            }

            override fun afterTextChanged(s: Editable?) = Unit
        })

        lakeSearchInput.setOnItemClickListener { _, _, position, _ ->
            val lake = lakeSearchAdapter.getItem(position) ?: return@setOnItemClickListener
            lakeSearchInput.dismissDropDown()
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .hideSoftInputFromWindow(lakeSearchInput.windowToken, 0)
            mapManager.displayLakes(listOf(lake))
            mapManager.centerOnLocation(GeoPoint(lake.lat, lake.lon), 15.0)
        }

        lakeSearchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                lakeSearchInput.dismissDropDown()
                (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                    .hideSoftInputFromWindow(lakeSearchInput.windowToken, 0)
                true
            } else {
                false
            }
        }
    }

    private fun searchLakes(query: String) {
        lakeSearchJob?.cancel()
        if (query.trim().length < 2) {
            lakeSearchAdapter.clear()
            lakeSearchInput.dismissDropDown()
            return
        }

        lakeSearchJob = lifecycleScope.launch {
            delay(300)
            try {
                val response = LakeRepository().searchLakes(query.trim())
                if (response.isSuccessful) {
                    lakeSearchAdapter.clear()
                    lakeSearchAdapter.addAll(response.body().orEmpty())
                    lakeSearchAdapter.notifyDataSetChanged()
                    if (lakeSearchInput.hasFocus() && lakeSearchAdapter.count > 0) {
                        lakeSearchInput.showDropDown()
                    } else {
                        lakeSearchInput.dismissDropDown()
                    }
                } else {
                    Toast.makeText(
                        this@MainActivity,
                        "A keresés sikertelen: ${response.errorMessage("HTTP ${response.code()}")}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Toast.makeText(
                    this@MainActivity,
                    "Nem sikerült elérni a keresést: ${e.message}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun setupMapListener() {
        mapListener = object : MapListener {
            override fun onScroll(event: ScrollEvent?): Boolean {
                scheduleLakeLoad()
                return true
            }

            override fun onZoom(event: ZoomEvent?): Boolean {
                scheduleLakeLoad()
                return true
            }
        }
        mapView.addMapListener(mapListener)
    }

    private fun scheduleLakeLoad() {
        lakeLoadJob?.cancel()
        lakeLoadJob = lifecycleScope.launch {
            delay(LAKE_LOAD_DEBOUNCE_MS)
            if (mapManager.zoomLevel() < MIN_LAKE_ZOOM) {
                mapManager.displayLakes(emptyList())
                return@launch
            }

            val bounds = mapManager.boundingBox()
            try {
                val response = LakeRepository().getLakes(
                    minLatitude = bounds.latSouth,
                    minLongitude = bounds.lonWest,
                    maxLatitude = bounds.latNorth,
                    maxLongitude = bounds.lonEast
                )
                if (response.isSuccessful) {
                    val lakes = response.body().orEmpty()
                    mapManager.displayLakes(lakes)
                } else {
                    Toast.makeText(
                        this@MainActivity,
                        "A tavak betöltése sikertelen: ${response.errorMessage("HTTP ${response.code()}")}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Toast.makeText(
                    this@MainActivity,
                    "Nem sikerült elérni ezt a backend címet: ${BuildConfig.BACKEND_BASE_URL}\n${e.message}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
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
                    scheduleLakeLoad()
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
                Toast.makeText(this, "Helymeghatározási engedély megtagadva.", Toast.LENGTH_SHORT).show()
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
}