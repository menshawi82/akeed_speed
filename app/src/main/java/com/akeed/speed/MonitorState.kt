package com.akeed.speed

import android.os.Handler
import android.os.Looper
import com.akeed.speed.domain.AlertConfig
import com.akeed.speed.domain.GpsState
import java.util.concurrent.CopyOnWriteArraySet

data class MonitorSnapshot(
    val speedKmh: Float? = null,
    val limitKmh: Int? = null,
    val streetName: String? = null,
    val cityName: String? = null,
    val zoneId: String? = null,
    val demoEnabled: Boolean = true,
    val demoSpeedKmh: Int = 64,
    val gpsState: GpsState = GpsState.DEMO,
    val gpsAccuracyMeters: Float? = null,
    val alertActive: Boolean = false,
    val visualAlertActive: Boolean = false,
    val overByKmh: Int? = null,
    val isIdle: Boolean = false,
    val toleranceKmh: Int = AlertConfig.DEFAULT_TOLERANCE_KMH,
    val usingLiveProvider: Boolean = false
)

object MonitorState {
    private val listeners = CopyOnWriteArraySet<(MonitorSnapshot) -> Unit>()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var current: MonitorSnapshot = MonitorSnapshot()
        private set

    @Volatile
    var uiVisible: Boolean = false

    fun update(snapshot: MonitorSnapshot) {
        current = snapshot
        if (Looper.myLooper() == Looper.getMainLooper()) {
            notifyListeners(snapshot)
        } else {
            mainHandler.post { notifyListeners(snapshot) }
        }
    }

    fun addListener(listener: (MonitorSnapshot) -> Unit) {
        listeners.add(listener)
        mainHandler.post { listener(current) }
    }

    fun removeListener(listener: (MonitorSnapshot) -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyListeners(snapshot: MonitorSnapshot) {
        listeners.forEach { it(snapshot) }
    }
}
