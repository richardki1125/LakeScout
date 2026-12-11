package com.lakescout.app.map

import android.content.Context
import com.lakescout.app.data.model.Lake
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay

class MapManager(private val context: Context, private val mapView: MapView) {

    private var myLocationOverlay: MyLocationNewOverlay? = null
    private val lakeMarkers = mutableMapOf<String, Marker>()

    companion object {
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
        mapView.controller.setZoom(zoom ?: 3.0)
        if (centerLatitude != null && centerLongitude != null) {
            mapView.controller.setCenter(GeoPoint(centerLatitude, centerLongitude))
        } else {
            mapView.controller.setCenter(GeoPoint(0.0, 0.0))
        }
    }

    fun displayLakes(lakes: List<Lake>) {
        val currentKeys = lakes.mapTo(mutableSetOf()) { lake ->
            lake.id?.let { "id:$it" } ?: "point:${lake.name}:${lake.lat}:${lake.lon}"
        }
        var changed = false

        val removedKeys = lakeMarkers.keys.filterNot { it in currentKeys }
        for (key in removedKeys) {
            lakeMarkers.remove(key)?.let(mapView.overlays::remove)
            changed = true
        }

        for (lake in lakes) {
            val key = lake.id?.let { "id:$it" }
                ?: "point:${lake.name}:${lake.lat}:${lake.lon}"
            val marker = lakeMarkers[key]
            if (marker == null) {
                val newMarker = Marker(mapView).apply {
                    position = GeoPoint(lake.lat, lake.lon)
                    title = lake.name
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                }
                lakeMarkers[key] = newMarker
                mapView.overlays.add(newMarker)
                changed = true
            } else if (
                marker.position.latitude != lake.lat ||
                marker.position.longitude != lake.lon ||
                marker.title != lake.name
            ) {
                marker.position = GeoPoint(lake.lat, lake.lon)
                marker.title = lake.name
                changed = true
            }
        }
        if (changed) mapView.invalidate()
    }

    fun centerOnLocation(location: GeoPoint, zoom: Double) {
        mapView.controller.setZoom(zoom)
        mapView.controller.animateTo(location)
    }

    fun setupLocationOverlay(onFirstFix: (GeoPoint) -> Unit) {
        if (myLocationOverlay != null) return

        myLocationOverlay = MyLocationNewOverlay(GpsMyLocationProvider(context), mapView).apply {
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
    }
}
