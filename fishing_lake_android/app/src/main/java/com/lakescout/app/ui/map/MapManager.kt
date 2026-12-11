package com.lakescout.app.ui.map

import android.content.Context
import android.graphics.Point
import android.graphics.Rect
import com.lakescout.app.network.models.MapItem
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay
import kotlin.math.min
import kotlin.math.roundToInt

class MapManager(
    private val context: Context,
    private val mapView: MapView,
    private val onLakeClick: (MapItem) -> Unit = {},
    private val onClusterClick: (MapItem) -> Unit = {},
    private val onEmptyMapTap: () -> Unit = {}
) {

    private data class RenderedMarker(
        val marker: Marker,
        var signature: String,
        var item: MapItem
    )

    private val iconFactory = MapIconFactory(context)
    private val density = context.resources.displayMetrics.density
    private var myLocationOverlay: MyLocationNewOverlay? = null
    private var mapEventsOverlay: MapEventsOverlay? = null
    private val activeMarkers = mutableMapOf<String, RenderedMarker>()

    private var lastItems: List<MapItem> = emptyList()
    private var lastZoom: Double = DEFAULT_ROMANIA_ZOOM
    private var selectedLakeId: String? = null

    companion object {
        const val DEFAULT_ROMANIA_LAT = 45.9432
        const val DEFAULT_ROMANIA_LON = 24.9668
        const val DEFAULT_ROMANIA_ZOOM = 6.8

        const val ZOOM_MINI_DOT_MAX = 12.0
        const val ZOOM_LABEL_MIN = 14.5

        fun configure(context: Context) {
            val config = Configuration.getInstance()
            val sharedPrefs =
                context.getSharedPreferences("osmdroid_prefs", Context.MODE_PRIVATE)
            config.load(context, sharedPrefs)
            config.userAgentValue = "LakeScout/1.0 (Android)"
            config.setMapViewHardwareAccelerated(true)
            config.setTileDownloadThreads(4.toShort())
            config.setCacheMapTileCount(64.toShort())
            config.setCacheMapTileOvershoot(12.toShort())
        }
    }

    fun initMap(
        centerLatitude: Double? = null,
        centerLongitude: Double? = null,
        zoom: Double? = null
    ) {
        val tileSource = XYTileSource(
            "OpenStreetMap",
            1, 19, 256, ".png",
            arrayOf("https://tile.openstreetmap.org/")
        )

        mapView.setTileSource(tileSource)
        mapView.setMultiTouchControls(true)
        mapView.zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
        mapView.minZoomLevel = 4.0
        mapView.maxZoomLevel = 19.0
        mapView.controller.setZoom(zoom ?: DEFAULT_ROMANIA_ZOOM)
        if (centerLatitude != null && centerLongitude != null) {
            mapView.controller.setCenter(GeoPoint(centerLatitude, centerLongitude))
        } else {
            mapView.controller.setCenter(GeoPoint(DEFAULT_ROMANIA_LAT, DEFAULT_ROMANIA_LON))
        }

        if (mapEventsOverlay == null) {
            val receiver = object : MapEventsReceiver {
                override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean {
                    onEmptyMapTap()
                    return false
                }

                override fun longPressHelper(p: GeoPoint?): Boolean = false
            }
            mapEventsOverlay = MapEventsOverlay(receiver)
            mapView.overlays.add(0, mapEventsOverlay)
        }
    }

    fun setSelectedLakeId(lakeItemId: String?) {
        if (selectedLakeId == lakeItemId) return
        selectedLakeId = lakeItemId
        displayMapItems(lastItems, lastZoom)
    }

    fun displayMapItems(items: List<MapItem>, zoom: Double) {
        lastItems = items
        lastZoom = zoom

        val labeledIds = computeNonOverlappingLabelIds(items, zoom)
        val currentIds = items.mapTo(mutableSetOf()) { it.id }
        var changed = false

        val removedIds = activeMarkers.keys.filterNot { it in currentIds }
        for (id in removedIds) {
            activeMarkers.remove(id)?.let { entry ->
                mapView.overlays.remove(entry.marker)
            }
            changed = true
        }

        var selectedMarker: Marker? = null

        for (item in items) {
            val isSelected = item.isLake && item.id == selectedLakeId
            val showLabel = item.isLake && (item.id in labeledIds)
            val iconSpec = buildIconSpec(item, zoom, isSelected, showLabel)
            val signature = buildSignature(item, zoom, isSelected, showLabel)

            val existing = activeMarkers[item.id]
            if (existing == null) {
                val marker = Marker(mapView).apply {
                    position = GeoPoint(item.lat, item.lon)
                    title = item.name.orEmpty()
                    infoWindow = null
                    icon = iconSpec.drawable
                    setAnchor(iconSpec.anchorU, iconSpec.anchorV)
                    setOnMarkerClickListener { _, _ ->
                        val currentItem = activeMarkers[item.id]?.item ?: item
                        if (currentItem.isCluster) {
                            onClusterClick(currentItem)
                        } else {
                            onLakeClick(currentItem)
                        }
                        true
                    }
                }
                activeMarkers[item.id] = RenderedMarker(marker, signature, item)
                mapView.overlays.add(marker)
                if (isSelected) selectedMarker = marker
                changed = true
            } else {
                existing.item = item
                if (existing.signature != signature) {
                    existing.marker.position = GeoPoint(item.lat, item.lon)
                    existing.marker.title = item.name.orEmpty()
                    existing.marker.icon = iconSpec.drawable
                    existing.marker.setAnchor(iconSpec.anchorU, iconSpec.anchorV)
                    existing.signature = signature
                    changed = true
                }
                if (isSelected) selectedMarker = existing.marker
            }
        }

        // Keep selected marker rendered above neighboring markers
        if (selectedMarker != null) {
            val overlays = mapView.overlays
            if (overlays.lastOrNull() !== selectedMarker) {
                overlays.remove(selectedMarker)
                overlays.add(selectedMarker)
                changed = true
            }
        }

        if (changed) mapView.invalidate()
    }

    private fun buildIconSpec(
        item: MapItem,
        zoom: Double,
        isSelected: Boolean,
        showLabel: Boolean
    ): PinIcon {
        if (item.isCluster) {
            return iconFactory.createClusterIcon(item.count)
        }
        if (zoom < ZOOM_MINI_DOT_MAX && !isSelected) {
            return iconFactory.createMiniDotIcon(selected = false)
        }
        val label = if (showLabel) item.name else null
        return iconFactory.createLakePinIcon(label = label, selected = isSelected)
    }

    private fun buildSignature(
        item: MapItem,
        zoom: Double,
        isSelected: Boolean,
        showLabel: Boolean
    ): String {
        val tier = when {
            item.isCluster -> "c:${item.count}"
            zoom < ZOOM_MINI_DOT_MAX && !isSelected -> "dot"
            showLabel -> "lbl:${item.name}"
            else -> "pin"
        }
        return "$tier:$isSelected:${item.lat}:${item.lon}"
    }

    /**
     * Screen-space greedy collision avoidance for pill labels when zoomed in closely.
     * The selected lake always receives highest priority so its label is never hidden.
     */
    private fun computeNonOverlappingLabelIds(items: List<MapItem>, zoom: Double): Set<String> {
        if (zoom < ZOOM_LABEL_MIN || mapView.width == 0 || mapView.height == 0) {
            return emptySet()
        }

        val lakes = items.filter { it.isLake && !it.name.isNullOrBlank() }
        if (lakes.isEmpty()) return emptySet()

        val prioritized = lakes.sortedByDescending { it.id == selectedLakeId }
        val projection = mapView.projection
        val screenPoint = Point()
        val occupiedRects = mutableListOf<Rect>()
        val result = mutableSetOf<String>()

        val halfLabelWidth = (66f * density).roundToInt()
        val labelTopOffset = (4f * density).roundToInt()
        val labelHeight = (28f * density).roundToInt()
        val pinHeadTopOffset = (36f * density).roundToInt()

        for (lake in prioritized) {
            projection.toPixels(GeoPoint(lake.lat, lake.lon), screenPoint)
            val labelRect = Rect(
                screenPoint.x - halfLabelWidth,
                screenPoint.y - pinHeadTopOffset,
                screenPoint.x + halfLabelWidth,
                screenPoint.y + labelTopOffset + labelHeight
            )
            val collides = occupiedRects.any { Rect.intersects(it, labelRect) }
            if (!collides || lake.id == selectedLakeId) {
                occupiedRects.add(labelRect)
                result.add(lake.id)
            }
        }
        return result
    }

    fun zoomToCluster(cluster: MapItem) {
        val minLat = cluster.minLat
        val maxLat = cluster.maxLat
        val minLon = cluster.minLon
        val maxLon = cluster.maxLon
        val currentZoom = zoomLevel()

        if (minLat != null && maxLat != null && minLon != null && maxLon != null &&
            (maxLat - minLat > 0.002 || maxLon - minLon > 0.002)
        ) {
            val box = BoundingBox(maxLat, maxLon, minLat, minLon)
            val padding = (min(mapView.width, mapView.height) * 0.16f).roundToInt()
                .coerceAtLeast((48 * density).roundToInt())
            mapView.zoomToBoundingBox(box, true, padding)
            // Ensure zoom advances meaningfully even if cluster spans most of the viewport
            if (mapView.zoomLevelDouble <= currentZoom + 0.5) {
                val targetZoom = (currentZoom + 2.0).coerceAtMost(15.5)
                mapView.controller.animateTo(GeoPoint(cluster.lat, cluster.lon), targetZoom, 450L)
            }
        } else {
            val targetZoom = (currentZoom + 2.5).coerceAtMost(15.5)
            mapView.controller.animateTo(GeoPoint(cluster.lat, cluster.lon), targetZoom, 450L)
        }
    }

    fun centerOnLocation(location: GeoPoint, zoom: Double) {
        mapView.controller.animateTo(location, zoom, 450L)
    }

    /**
     * Immediately centers the map on the exact target coordinates and zoom level without
     * osmdroid's long-distance animateTo drift, so searched pins land dead-center.
     */
    fun focusOnExactLocation(location: GeoPoint, zoom: Double) {
        mapView.controller.stopAnimation(false)
        mapView.controller.setZoom(zoom)
        mapView.controller.setCenter(location)
        mapView.invalidate()
    }

    fun zoomIn() {
        mapView.controller.zoomIn()
    }

    fun zoomOut() {
        mapView.controller.zoomOut()
    }

    fun currentUserLocation(): GeoPoint? = myLocationOverlay?.myLocation

    fun setupLocationOverlay(onFirstFix: (GeoPoint) -> Unit) {
        if (myLocationOverlay != null) return

        val dotBitmap = iconFactory.createUserLocationDotBitmap()
        val directionBitmap = iconFactory.createUserDirectionBitmap()

        myLocationOverlay = MyLocationNewOverlay(GpsMyLocationProvider(context), mapView).apply {
            setPersonIcon(dotBitmap)
            setPersonAnchor(0.5f, 0.5f)
            setDirectionIcon(directionBitmap)
            setDirectionAnchor(0.5f, 0.5f)
            isDrawAccuracyEnabled = true
            enableMyLocation()
            runOnFirstFix {
                myLocation?.let { location ->
                    onFirstFix(location)
                }
            }
        }
        mapView.overlays.add(myLocationOverlay)
    }

    fun boundingBox() = mapView.boundingBox

    fun zoomLevel() = mapView.zoomLevelDouble

    fun onResume() {
        mapView.onResume()
        myLocationOverlay?.enableMyLocation()
    }

    fun onPause() {
        mapView.onPause()
        myLocationOverlay?.disableMyLocation()
    }

    fun onDestroy() {
        myLocationOverlay?.disableMyLocation()
        myLocationOverlay = null
        mapEventsOverlay = null
        activeMarkers.clear()
        lastItems = emptyList()
    }
}
