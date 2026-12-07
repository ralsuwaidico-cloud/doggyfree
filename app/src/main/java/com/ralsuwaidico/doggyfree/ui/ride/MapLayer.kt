package com.ralsuwaidico.doggyfree.ui.ride

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.ralsuwaidico.doggyfree.rides.TrackPoint
import com.ralsuwaidico.doggyfree.ui.LocalPalette
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/** Map styles from OpenFreeMap (no key, OpenStreetMap data, attribution shown by MapLibre). */
object MapStyles {
    const val DAY = "https://tiles.openfreemap.org/styles/liberty"
    const val NIGHT = "https://tiles.openfreemap.org/styles/dark"
}

data class MapContent(
    val track: List<TrackPoint>, val route: List<Pair<Double, Double>>, val waypoints: List<Pair<Double, Double>>,
    val position: Pair<Double, Double>?, val start: Pair<Double, Double>?,
)

/**
 * Lightweight map behind the navigation panel. Tiles download when online and stay in MapLibre's
 * on-device cache, so areas already seen keep working offline. Calls [onFailed] if the map style
 * cannot be loaded, so the caller can fall back to the plain track preview.
 */
@Composable
fun MapLayer(content: MapContent, modifier: Modifier, onFailed: () -> Unit) {
    val ctx = LocalContext.current
    val p = LocalPalette.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val styleUrl = if (p.isDay) MapStyles.DAY else MapStyles.NIGHT
    val holder = remember { arrayOfNulls<MapLibreMap>(1) }
    val loadedStyle = remember { arrayOfNulls<String>(1) }
    val mapView = remember {
        MapLibre.getInstance(ctx)
        MapView(ctx).apply {
            onCreate(null)
            addOnDidFailLoadingMapListener { onFailed() }
            getMapAsync { m ->
                holder[0] = m
                m.uiSettings.setAllGesturesEnabled(false)
                m.uiSettings.isCompassEnabled = false
            }
        }
    }
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, ev ->
            when (ev) {
                Lifecycle.Event.ON_START -> mapView.onStart(); Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause(); Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) { mapView.onStart() }
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) { mapView.onResume() }
        onDispose { lifecycle.removeObserver(obs); mapView.onPause(); mapView.onStop(); mapView.onDestroy() }
    }
    val trackColor = String.format("#%06X", 0xFFFFFF and p.track.toArgb())
    val routeColor = String.format("#%06X", 0xFFFFFF and p.route.toArgb())
    val okColor = String.format("#%06X", 0xFFFFFF and p.normal.toArgb())
    AndroidView({ mapView }, modifier) {
        val m = holder[0] ?: return@AndroidView
        if (loadedStyle[0] != styleUrl) {
            loadedStyle[0] = styleUrl
            m.setStyle(Style.Builder().fromUri(styleUrl)) { st ->
                st.addSource(GeoJsonSource("df-route")); st.addSource(GeoJsonSource("df-track")); st.addSource(GeoJsonSource("df-wps")); st.addSource(GeoJsonSource("df-me"))
                st.addLayer(LineLayer("df-route-l", "df-route").withProperties(PropertyFactory.lineColor(routeColor), PropertyFactory.lineWidth(4f), PropertyFactory.lineOpacity(0.85f)))
                st.addLayer(LineLayer("df-track-l", "df-track").withProperties(PropertyFactory.lineColor(trackColor), PropertyFactory.lineWidth(3.5f)))
                st.addLayer(CircleLayer("df-wps-l", "df-wps").withProperties(PropertyFactory.circleColor(okColor), PropertyFactory.circleRadius(5f),
                    PropertyFactory.circleStrokeColor("#FFFFFF"), PropertyFactory.circleStrokeWidth(1.5f)))
                st.addLayer(CircleLayer("df-me-l", "df-me").withProperties(PropertyFactory.circleColor("#2D8CFF"), PropertyFactory.circleRadius(7f),
                    PropertyFactory.circleStrokeColor("#FFFFFF"), PropertyFactory.circleStrokeWidth(2.5f)))
            }
        }
        val st = m.style ?: return@AndroidView
        if (!st.isFullyLoaded) return@AndroidView
        fun line(pts: List<Pair<Double, Double>>) = if (pts.size < 2) FeatureCollection.fromFeatures(emptyArray<Feature>())
            else FeatureCollection.fromFeature(Feature.fromGeometry(LineString.fromLngLats(pts.map { Point.fromLngLat(it.second, it.first) })))
        fun points(pts: List<Pair<Double, Double>>) = FeatureCollection.fromFeatures(pts.map { Feature.fromGeometry(Point.fromLngLat(it.second, it.first)) })
        st.getSourceAs<GeoJsonSource>("df-route")?.setGeoJson(line(content.route))
        st.getSourceAs<GeoJsonSource>("df-track")?.setGeoJson(line(content.track.map { it.lat to it.lon }))
        st.getSourceAs<GeoJsonSource>("df-wps")?.setGeoJson(points(content.waypoints + listOfNotNull(content.start)))
        st.getSourceAs<GeoJsonSource>("df-me")?.setGeoJson(points(listOfNotNull(content.position)))
        content.position?.let { (lat, lon) ->
            m.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder().target(LatLng(lat, lon)).zoom(14.0).build()))
        }
    }
}
