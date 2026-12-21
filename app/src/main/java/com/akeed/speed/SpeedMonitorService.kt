package com.akeed.speed

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.akeed.speed.audio.AlertSoundPlayer
import com.akeed.speed.data.City
import com.akeed.speed.data.GeoPoint
import com.akeed.speed.data.LocalSpeedLimitRepository
import com.akeed.speed.data.OfflineZoneStore
import com.akeed.speed.data.SpeedLimitProvider
import com.akeed.speed.data.SpeedLimitResult
import com.akeed.speed.data.SpeedZone
import com.akeed.speed.data.TomTomSpeedLimitProvider
import com.akeed.speed.data.pack.RoadMatcher
import com.akeed.speed.data.pack.SpeedPackStore
import com.akeed.speed.domain.AlertConfig
import com.akeed.speed.domain.AlertEngine
import com.akeed.speed.domain.AlertEvaluation
import com.akeed.speed.domain.GpsState
import com.akeed.speed.domain.SpeedCalibration
import com.akeed.speed.overlay.SpeedOverlayController
import com.akeed.speed.settings.AppSettings
import com.akeed.speed.settings.AppSettingsRepository
import com.akeed.speed.util.GeoUtils
import java.util.concurrent.Executors
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

class SpeedMonitorService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private val settingsRepository: AppSettingsRepository by lazy { AppSettingsRepository(this) }
    private var settings = AppSettings()
    private var alertConfig = AlertConfig(toleranceKmh = settings.toleranceKmh)
    private var alertEngine = AlertEngine(alertConfig)
    private val soundPlayer = AlertSoundPlayer()
    private val overlayController by lazy { SpeedOverlayController(this) }
    private val notificationManager: NotificationManager by lazy {
        getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }
    private val offlineZoneStore by lazy { OfflineZoneStore(this) }
    private var repository: LocalSpeedLimitRepository = LocalSpeedLimitRepository()
    private val speedPackStore by lazy { SpeedPackStore(this) }
    private val packExecutor = Executors.newSingleThreadExecutor()
    private var roadMatcher: RoadMatcher? = null
    private var loadedPackVersion = 0
    private var packLoadGeneration = 0
    private var liveProvider: SpeedLimitProvider? = null
    private var liveProviderKey: String? = null
    private val lookupExecutor = Executors.newSingleThreadExecutor()
    private val locationManager: LocationManager by lazy {
        getSystemService(Context.LOCATION_SERVICE) as LocationManager
    }
    private val prefs by lazy {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private var demoEnabled = true
    private var demoSpeedKmh = DEFAULT_DEMO_SPEED_KMH
    private var demoZoneId = LocalSpeedLimitRepository.DEFAULT_ZONE_ID

    private var gpsStarted = false
    private var gpsState = GpsState.DEMO
    private var lastFixElapsedMs = 0L
    private var lastSpeedKmh: Float? = null
    private var lastLocation: Location? = null
    private var lastAccuracyMeters: Float? = null
    private var currentOffline: OfflineLimit? = null

    private var liveLookupInFlight = false
    private var liveLookupGeneration = 0
    private var lastLookupRequestElapsedMs = 0L
    private var lastLookupRequestPoint: GeoPoint? = null
    private var liveResult: SpeedLimitResult? = null

    private var stationarySinceMs: Long? = null
    private var isIdle = false
    private var lastAlertActive = false

    private var foregroundStarted = false
    private var foregroundType = 0
    private var lastNotificationText: String? = null

    private val settingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        applySettings(settingsRepository.current())
    }

    private val ticker = object : Runnable {
        override fun run() {
            tick()
            handler.postDelayed(this, TICK_MS)
        }
    }

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            handleLocation(location)
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

        override fun onProviderEnabled(provider: String) {
            if (!demoEnabled) refreshGpsState()
        }

        override fun onProviderDisabled(provider: String) {
            if (!demoEnabled) refreshGpsState()
        }
    }

    override fun onCreate() {
        super.onCreate()
        demoEnabled = prefs.getBoolean(KEY_DEMO_ENABLED, true)
        demoSpeedKmh = prefs.getInt(KEY_DEMO_SPEED, DEFAULT_DEMO_SPEED_KMH).coerceIn(0, MAX_DEMO_SPEED_KMH)
        demoZoneId = prefs.getString(KEY_DEMO_ZONE, LocalSpeedLimitRepository.DEFAULT_ZONE_ID)
            ?: LocalSpeedLimitRepository.DEFAULT_ZONE_ID
        settings = settingsRepository.current()
        alertConfig = AlertConfig(toleranceKmh = settings.toleranceKmh)
        alertEngine = AlertEngine(alertConfig)
        updateLiveProvider()
        repository = LocalSpeedLimitRepository(offlineZoneStore.loadZones())
        loadSpeedPack()
        settingsRepository.registerListener(settingsListener)
        createNotificationChannel()
        handler.post(ticker)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureForeground()
        when (intent?.action) {
            ACTION_SET_DEMO_ENABLED -> {
                setDemoEnabled(intent.getBooleanExtra(EXTRA_ENABLED, true))
            }

            ACTION_SET_DEMO_SPEED -> {
                setDemoSpeed(intent.getIntExtra(EXTRA_SPEED, demoSpeedKmh))
            }

            ACTION_SET_DEMO_ZONE -> {
                setDemoZone(intent.getStringExtra(EXTRA_ZONE_ID))
            }

            ACTION_RELOAD_OFFLINE_DATA -> {
                reloadOfflineZones()
            }

            ACTION_REFRESH, ACTION_START, null -> {
                if (!demoEnabled) refreshGpsState()
                tick()
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        settingsRepository.unregisterListener(settingsListener)
        stopGps()
        lookupExecutor.shutdownNow()
        packExecutor.shutdownNow()
        overlayController.release()
        runCatching { notificationManager.cancel(ALERT_NOTIFICATION_ID) }
        soundPlayer.release()
        super.onDestroy()
    }

    private fun tick() {
        val nowElapsedMs = SystemClock.elapsedRealtime()

        if (demoEnabled) {
            ensureForeground()
            gpsState = GpsState.DEMO
            val zone = resolveDemoZone()
            evaluateAndPublish(
                nowElapsedMs = nowElapsedMs,
                speedKmh = demoSpeedKmh.toFloat(),
                limitKmh = zone?.limitKmh,
                streetName = zone?.nameAr,
                cityName = zone?.let(::cityDisplayName),
                zoneId = zone?.id,
                isDemo = true,
                gpsStateForSnapshot = GpsState.DEMO,
                accuracyMeters = null
            )
            return
        }

        refreshGpsState()
        val hasFreshFix = lastFixElapsedMs > 0L && nowElapsedMs - lastFixElapsedMs <= FIX_STALE_MS
        if (!hasFreshFix) {
            lastSpeedKmh = null
            currentOffline = null
            lastAccuracyMeters = null
        }
        val accuracyMeters = if (hasFreshFix) lastAccuracyMeters else null
        val speedKmh = if (hasFreshFix) {
            lastSpeedKmh?.let { SpeedCalibration.apply(it, settings.calibrationPercent) }
        } else {
            null
        }

        val offline = if (hasFreshFix) currentOffline else null
        val resolved = if (liveProvider != null && !settings.offlineMode) {
            val live = if (hasFreshFix) liveResult else null
            when {
                live?.limitKmh != null -> OfflineLimit(live.limitKmh, live.roadName, live.municipality, null)
                offline != null -> offline.copy(
                    streetName = offline.streetName ?: live?.roadName,
                    cityName = offline.cityName ?: live?.municipality
                )
                else -> OfflineLimit(null, live?.roadName, live?.municipality, null)
            }
        } else {
            offline
        }

        evaluateAndPublish(
            nowElapsedMs = nowElapsedMs,
            speedKmh = speedKmh,
            limitKmh = resolved?.limitKmh,
            streetName = resolved?.streetName,
            cityName = resolved?.cityName,
            zoneId = resolved?.zoneId,
            isDemo = false,
            gpsStateForSnapshot = gpsState,
            accuracyMeters = accuracyMeters
        )
    }

    private fun resolveOffline(location: Location, speedKmh: Float?): OfflineLimit? {
        val packMatch = roadMatcher?.update(
            latitude = location.latitude,
            longitude = location.longitude,
            bearingDegrees = if (location.hasBearing()) location.bearing else null,
            speedKmh = speedKmh,
            accuracyMeters = if (location.hasAccuracy()) location.accuracy else null
        )
        repository.findZone(location.latitude, location.longitude, importedOnly = true)?.let {
            return it.toOfflineLimit()
        }
        if (roadMatcher != null) {
            return packMatch?.let { OfflineLimit(it.limitKmh, it.roadName, null, null) }
        }
        return repository.findZone(location.latitude, location.longitude)?.toOfflineLimit()
    }

    private fun SpeedZone.toOfflineLimit() = OfflineLimit(limitKmh, nameAr, cityDisplayName(this), id)

    private fun loadSpeedPack() {
        val generation = ++packLoadGeneration
        val alreadyLoaded = loadedPackVersion
        packExecutor.execute {
            if (alreadyLoaded > 0 && runCatching { speedPackStore.installedVersion() }.getOrDefault(0) == alreadyLoaded) {
                return@execute
            }
            val pack = runCatching { speedPackStore.load() }.getOrNull()
            handler.post {
                if (generation != packLoadGeneration || pack == null) return@post
                loadedPackVersion = pack.version
                roadMatcher = RoadMatcher(pack)
                lastLocation?.let { currentOffline = resolveOffline(it, lastSpeedKmh) }
                tick()
            }
        }
    }

    private fun evaluateAndPublish(
        nowElapsedMs: Long,
        speedKmh: Float?,
        limitKmh: Int?,
        streetName: String?,
        cityName: String?,
        zoneId: String?,
        isDemo: Boolean,
        gpsStateForSnapshot: GpsState,
        accuracyMeters: Float?
    ) {
        val evaluation = alertEngine.evaluate(speedKmh, limitKmh, nowElapsedMs)

        if (evaluation.shouldAlarm) {
            soundPlayer.playAlarm()
        }
        if (!evaluation.active && lastAlertActive) {
            soundPlayer.stop()
        }
        val alertBecameActive = evaluation.active && !lastAlertActive
        lastAlertActive = evaluation.active
        updateAlertNotification(
            evaluation = evaluation,
            speedKmh = speedKmh,
            limitKmh = limitKmh,
            alerting = evaluation.shouldAlarm || alertBecameActive
        )

        if (speedKmh == null || speedKmh >= MOVING_THRESHOLD_KMH) {
            stationarySinceMs = null
            isIdle = false
        } else {
            val since = stationarySinceMs ?: nowElapsedMs.also { stationarySinceMs = it }
            isIdle = nowElapsedMs - since >= IDLE_DELAY_MS && !evaluation.active
        }

        MonitorState.update(
            MonitorSnapshot(
                speedKmh = speedKmh,
                limitKmh = limitKmh,
                streetName = streetName,
                cityName = cityName,
                zoneId = zoneId,
                demoEnabled = isDemo,
                demoSpeedKmh = demoSpeedKmh,
                gpsState = gpsStateForSnapshot,
                gpsAccuracyMeters = accuracyMeters,
                alertActive = evaluation.active,
                visualAlertActive = evaluation.visualActive,
                overByKmh = evaluation.overByKmh,
                isIdle = isIdle,
                toleranceKmh = alertConfig.toleranceKmh,
                usingLiveProvider = !isDemo && liveProvider != null && !settings.offlineMode
            )
        )
        updateForegroundNotification(speedKmh, limitKmh)
        updateOverlay(speedKmh, limitKmh, evaluation.visualActive)
    }

    private fun updateOverlay(speedKmh: Float?, limitKmh: Int?, visualAlert: Boolean) {
        val shouldShow = settings.overlayEnabled &&
            !MonitorState.uiVisible &&
            Settings.canDrawOverlays(this)
        if (!shouldShow) {
            overlayController.hide()
            return
        }
        runCatching {
            overlayController.update(speedKmh, limitKmh, visualAlert)
            overlayController.show()
        }
    }

    private fun canPostNotifications(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun updateForegroundNotification(speedKmh: Float?, limitKmh: Int?) {
        if (!foregroundStarted) return
        val text = if (speedKmh != null) {
            getString(
                R.string.notification_text_speed,
                speedKmh.roundToInt().coerceAtLeast(0),
                limitKmh?.toString() ?: getString(R.string.notification_limit_unknown)
            )
        } else {
            getString(R.string.notification_text)
        }
        if (text == lastNotificationText) return
        lastNotificationText = text
        if (!canPostNotifications()) return
        runCatching { notificationManager.notify(NOTIFICATION_ID, buildNotification(text)) }
    }

    private fun updateAlertNotification(
        evaluation: AlertEvaluation,
        speedKmh: Float?,
        limitKmh: Int?,
        alerting: Boolean
    ) {
        if (!canPostNotifications()) return
        if (!evaluation.active) {
            runCatching { notificationManager.cancel(ALERT_NOTIFICATION_ID) }
            return
        }
        val speed = speedKmh?.roundToInt()?.coerceAtLeast(0) ?: 0
        val limit = limitKmh ?: 0
        val overBy = evaluation.overByKmh ?: (speed - limit).coerceAtLeast(0)
        val contentIntent = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_speed)
            .setContentTitle(getString(R.string.alert_overspeed_title))
            .setContentText(getString(R.string.alert_detail, speed, limit, overBy))
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(!alerting)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setColor(ContextCompat.getColor(this, R.color.danger))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            builder.setVibrate(ALERT_VIBRATE_PATTERN)
        }
        runCatching { notificationManager.notify(ALERT_NOTIFICATION_ID, builder.build()) }
    }

    private fun resolveDemoZone(): SpeedZone? {
        val zone = repository.zoneById(demoZoneId)
            ?: repository.zoneById(LocalSpeedLimitRepository.DEFAULT_ZONE_ID)
            ?: repository.zonesForCity(City.JEDDAH).firstOrNull()
        if (zone != null && zone.id != demoZoneId) {
            demoZoneId = zone.id
            prefs.edit().putString(KEY_DEMO_ZONE, demoZoneId).apply()
        }
        return zone
    }

    private fun cityDisplayName(zone: SpeedZone): String {
        zone.cityNameAr?.takeIf { it.isNotBlank() }?.let { return it }
        return when (zone.city) {
            City.JEDDAH -> getString(R.string.city_jeddah)
            City.MAKKAH -> getString(R.string.city_makkah)
            City.OTHER -> zone.nameAr
        }
    }

    private fun applySettings(newSettings: AppSettings) {
        if (newSettings == settings) return
        val toleranceChanged = newSettings.toleranceKmh != settings.toleranceKmh
        val offlineChanged = newSettings.offlineMode != settings.offlineMode
        val keyChanged = newSettings.tomtomApiKey != settings.tomtomApiKey
        settings = newSettings
        if (toleranceChanged) {
            alertConfig = AlertConfig(toleranceKmh = newSettings.toleranceKmh)
            alertEngine = AlertEngine(alertConfig)
            lastAlertActive = false
            soundPlayer.stop()
        }
        val providerChanged = keyChanged && updateLiveProvider()
        if (offlineChanged || providerChanged) {
            resetLiveLookup()
            if (!settings.offlineMode && !demoEnabled) {
                lastLocation?.let { location ->
                    requestLiveLookupIfNeeded(location, null, 0L, SystemClock.elapsedRealtime())
                }
            }
        }
        tick()
    }

    private fun updateLiveProvider(): Boolean {
        val storedKey = settings.tomtomApiKey.trim()
        val effectiveKey = storedKey.ifBlank { BuildConfig.TOMTOM_API_KEY.trim() }
        if (liveProviderKey == effectiveKey) return false
        liveProviderKey = effectiveKey
        liveProvider = effectiveKey.takeIf { it.isNotBlank() }
            ?.let { TomTomSpeedLimitProvider(it) }
        return true
    }

    private fun reloadOfflineZones() {
        repository = LocalSpeedLimitRepository(offlineZoneStore.loadZones())
        roadMatcher?.reset()
        lastLocation?.let { location -> currentOffline = resolveOffline(location, lastSpeedKmh) }
        resetLiveLookup()
        loadSpeedPack()
        tick()
    }

    private fun setDemoEnabled(enabled: Boolean) {
        if (demoEnabled == enabled) {
            if (!enabled) refreshGpsState()
            tick()
            return
        }

        demoEnabled = enabled
        prefs.edit().putBoolean(KEY_DEMO_ENABLED, enabled).apply()

        alertEngine.reset()
        soundPlayer.stop()
        lastAlertActive = false
        stationarySinceMs = null
        isIdle = false
        resetLiveLookup()

        if (enabled) {
            stopGps()
            gpsState = GpsState.DEMO
        } else {
            lastFixElapsedMs = 0L
            lastSpeedKmh = null
            lastLocation = null
            lastAccuracyMeters = null
            currentOffline = null
            roadMatcher?.reset()
            gpsState = if (hasFineLocationPermission()) GpsState.SEARCHING else GpsState.PERMISSION_REQUIRED
            refreshGpsState()
        }
        tick()
    }

    private fun setDemoSpeed(value: Int) {
        demoSpeedKmh = value.coerceIn(0, MAX_DEMO_SPEED_KMH)
        prefs.edit().putInt(KEY_DEMO_SPEED, demoSpeedKmh).apply()
        tick()
    }

    private fun setDemoZone(zoneId: String?) {
        val zone = repository.zoneById(zoneId ?: return) ?: return
        demoZoneId = zone.id
        prefs.edit().putString(KEY_DEMO_ZONE, demoZoneId).apply()
        tick()
    }

    private fun refreshGpsState() {
        if (demoEnabled) {
            gpsState = GpsState.DEMO
            return
        }

        ensureForeground()

        if (!hasFineLocationPermission()) {
            stopGps()
            clearFix()
            gpsState = GpsState.PERMISSION_REQUIRED
            return
        }

        val providerEnabled = runCatching {
            locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
        }.getOrDefault(false)
        if (!providerEnabled) {
            stopGps()
            clearFix()
            gpsState = GpsState.DISABLED
            return
        }

        if (!gpsStarted) {
            startGps()
        }

        val now = SystemClock.elapsedRealtime()
        val hasFreshFix = lastFixElapsedMs > 0L && now - lastFixElapsedMs <= FIX_STALE_MS
        if (!hasFreshFix) {
            gpsState = GpsState.SEARCHING
        }
    }

    @SuppressLint("MissingPermission")
    private fun startGps() {
        if (gpsStarted || !hasFineLocationPermission()) return
        runCatching {
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                LOCATION_INTERVAL_MS,
                0f,
                locationListener,
                Looper.getMainLooper()
            )
        }.onSuccess {
            gpsStarted = true
            gpsState = GpsState.SEARCHING
            lastFixElapsedMs = 0L
        }.onFailure {
            gpsStarted = false
            gpsState = GpsState.PERMISSION_REQUIRED
        }
    }

    private fun stopGps() {
        if (gpsStarted) {
            runCatching { locationManager.removeUpdates(locationListener) }
            gpsStarted = false
        }
    }

    private fun clearFix() {
        lastFixElapsedMs = 0L
        lastSpeedKmh = null
        currentOffline = null
        roadMatcher?.reset()
        lastLocation = null
        lastAccuracyMeters = null
        resetLiveLookup()
    }

    private fun resetLiveLookup() {
        liveLookupGeneration++
        liveLookupInFlight = false
        lastLookupRequestElapsedMs = 0L
        lastLookupRequestPoint = null
        liveResult = null
    }

    private fun handleLocation(location: Location) {
        if (demoEnabled || !hasFineLocationPermission()) return
        if (location.hasAccuracy() && location.accuracy > MAX_ACCURACY_METERS) return

        val nowElapsedMs = SystemClock.elapsedRealtime()
        val previousLocation = lastLocation
        val previousFixElapsedMs = lastFixElapsedMs
        val speedKmh = extractSpeedKmh(location)
        lastLocation = location
        lastAccuracyMeters = if (location.hasAccuracy()) location.accuracy else null
        lastSpeedKmh = speedKmh?.coerceAtLeast(0f)
        lastFixElapsedMs = nowElapsedMs
        currentOffline = resolveOffline(location, lastSpeedKmh)
        if (liveProvider != null && !settings.offlineMode) {
            requestLiveLookupIfNeeded(location, previousLocation, previousFixElapsedMs, nowElapsedMs)
        }
        gpsState = GpsState.ACTIVE
    }

    private fun requestLiveLookupIfNeeded(
        location: Location,
        previousLocation: Location?,
        previousFixElapsedMs: Long,
        nowElapsedMs: Long
    ) {
        val provider = liveProvider ?: return
        if (settings.offlineMode) return
        if (liveLookupInFlight) return
        if (lastLookupRequestElapsedMs > 0L &&
            nowElapsedMs - lastLookupRequestElapsedMs < LOOKUP_MIN_INTERVAL_MS
        ) {
            return
        }

        val point = GeoPoint(location.latitude, location.longitude)
        val lastRequestPoint = lastLookupRequestPoint
        if (lastRequestPoint != null &&
            GeoUtils.distanceMeters(lastRequestPoint, point) < LOOKUP_MIN_MOVE_METERS
        ) {
            return
        }

        val start = lookupTraceStart(point, location, previousLocation, previousFixElapsedMs, nowElapsedMs)
        val generation = liveLookupGeneration
        lastLookupRequestElapsedMs = nowElapsedMs
        lastLookupRequestPoint = point
        liveLookupInFlight = true

        lookupExecutor.execute {
            val result = provider.lookup(start, point)
            handler.post {
                if (generation != liveLookupGeneration) return@post
                liveLookupInFlight = false
                if (demoEnabled) return@post
                liveResult = result
            }
        }
    }

    private fun lookupTraceStart(
        point: GeoPoint,
        location: Location,
        previousLocation: Location?,
        previousFixElapsedMs: Long,
        nowElapsedMs: Long
    ): GeoPoint {
        if (previousLocation != null && previousFixElapsedMs > 0L &&
            nowElapsedMs - previousFixElapsedMs <= LOOKUP_TRACE_MAX_GAP_MS
        ) {
            val previousPoint = GeoPoint(previousLocation.latitude, previousLocation.longitude)
            val distance = GeoUtils.distanceMeters(previousPoint, point)
            if (distance in LOOKUP_TRACE_MIN_METERS..LOOKUP_TRACE_MAX_METERS) return previousPoint
        }
        val bearing = if (location.hasBearing()) location.bearing.toDouble() else null
        return pointBehind(point, bearing)
    }

    private fun pointBehind(origin: GeoPoint, bearingDegrees: Double?): GeoPoint {
        val bearingRad = Math.toRadians(bearingDegrees ?: 0.0)
        val northMeters = SYNTHETIC_TRACE_METERS * cos(bearingRad)
        val eastMeters = SYNTHETIC_TRACE_METERS * sin(bearingRad)
        val metersPerDegreeLon = METERS_PER_DEGREE_LATITUDE * cos(Math.toRadians(origin.latitude))
        return GeoPoint(
            latitude = origin.latitude - northMeters / METERS_PER_DEGREE_LATITUDE,
            longitude = origin.longitude - eastMeters / metersPerDegreeLon
        )
    }

    private fun extractSpeedKmh(location: Location): Float? {
        if (location.hasSpeed() && location.speed.isFinite() && location.speed >= 0f) {
            return location.speed * 3.6f
        }

        val previous = lastLocation ?: return null
        val elapsedSeconds = (location.elapsedRealtimeNanos - previous.elapsedRealtimeNanos) / 1_000_000_000.0
        if (elapsedSeconds !in 0.5..15.0) return null

        val meters = GeoUtils.distanceMeters(
            GeoPoint(previous.latitude, previous.longitude),
            GeoPoint(location.latitude, location.longitude)
        )
        val kmh = (meters / elapsedSeconds) * 3.6
        return if (kmh.isFinite()) kmh.toFloat() else null
    }

    private fun hasFineLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun ensureForeground() {
        val type = computeForegroundType()
        if (foregroundStarted && type == foregroundType) return
        if (tryStartForeground(type)) {
            foregroundStarted = true
            foregroundType = type
            return
        }
        val fallbackType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        if (fallbackType != type && tryStartForeground(fallbackType)) {
            foregroundStarted = true
            foregroundType = fallbackType
        }
    }

    private fun tryStartForeground(type: Int): Boolean = runCatching {
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), type)
    }.isSuccess

    private fun computeForegroundType(): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return if (hasFineLocationPermission()) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && hasFineLocationPermission()) {
            return ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        }
        return 0
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = notificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_text)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)

        val alertChannel = NotificationChannel(
            ALERT_CHANNEL_ID,
            getString(R.string.notification_channel_alert_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = getString(R.string.alert_overspeed_title)
            setSound(null, null)
            enableVibration(true)
            vibrationPattern = ALERT_VIBRATE_PATTERN
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(alertChannel)
    }

    private fun buildNotification(
        text: String = getString(R.string.notification_text)
    ): Notification {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_speed)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(text)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private data class OfflineLimit(
        val limitKmh: Int?,
        val streetName: String?,
        val cityName: String?,
        val zoneId: String?
    )

    companion object {
        private const val CHANNEL_ID = "speed_monitor"
        private const val NOTIFICATION_ID = 1001
        private const val ALERT_CHANNEL_ID = "speed_alert"
        private const val ALERT_NOTIFICATION_ID = 1002
        private val ALERT_VIBRATE_PATTERN = longArrayOf(0, 350, 180, 350, 180, 500)
        private const val PREFS_NAME = "akeed_speed_prefs"
        private const val KEY_DEMO_ENABLED = "demo_enabled"
        private const val KEY_DEMO_SPEED = "demo_speed"
        private const val KEY_DEMO_ZONE = "demo_zone"

        private const val DEFAULT_DEMO_SPEED_KMH = 64
        private const val MAX_DEMO_SPEED_KMH = 160

        private const val TICK_MS = 500L
        private const val LOCATION_INTERVAL_MS = 1_000L
        private const val FIX_STALE_MS = 5_000L
        private const val IDLE_DELAY_MS = 8_000L
        private const val MOVING_THRESHOLD_KMH = 3.0f
        private const val MAX_ACCURACY_METERS = 45f
        private const val LOOKUP_MIN_INTERVAL_MS = 5_000L
        private const val LOOKUP_MIN_MOVE_METERS = 60.0
        private const val LOOKUP_TRACE_MAX_GAP_MS = 10_000L
        private const val LOOKUP_TRACE_MIN_METERS = 1.0
        private const val LOOKUP_TRACE_MAX_METERS = 300.0
        private const val SYNTHETIC_TRACE_METERS = 12.0
        private const val METERS_PER_DEGREE_LATITUDE = 111_320.0

        const val ACTION_START = "com.akeed.speed.action.START"
        const val ACTION_SET_DEMO_ENABLED = "com.akeed.speed.action.SET_DEMO_ENABLED"
        const val ACTION_SET_DEMO_SPEED = "com.akeed.speed.action.SET_DEMO_SPEED"
        const val ACTION_SET_DEMO_ZONE = "com.akeed.speed.action.SET_DEMO_ZONE"
        const val ACTION_REFRESH = "com.akeed.speed.action.REFRESH"
        const val ACTION_RELOAD_OFFLINE_DATA = "com.akeed.speed.action.RELOAD_OFFLINE_DATA"

        private const val EXTRA_ENABLED = "enabled"
        private const val EXTRA_SPEED = "speed"
        private const val EXTRA_ZONE_ID = "zone_id"

        fun start(context: Context) {
            send(context, Intent(context, SpeedMonitorService::class.java).setAction(ACTION_START))
        }

        fun setDemoEnabled(context: Context, enabled: Boolean) {
            send(
                context,
                Intent(context, SpeedMonitorService::class.java)
                    .setAction(ACTION_SET_DEMO_ENABLED)
                    .putExtra(EXTRA_ENABLED, enabled)
            )
        }

        fun setDemoSpeed(context: Context, speedKmh: Int) {
            send(
                context,
                Intent(context, SpeedMonitorService::class.java)
                    .setAction(ACTION_SET_DEMO_SPEED)
                    .putExtra(EXTRA_SPEED, speedKmh)
            )
        }

        fun setDemoZone(context: Context, zoneId: String) {
            send(
                context,
                Intent(context, SpeedMonitorService::class.java)
                    .setAction(ACTION_SET_DEMO_ZONE)
                    .putExtra(EXTRA_ZONE_ID, zoneId)
            )
        }

        fun refresh(context: Context) {
            send(context, Intent(context, SpeedMonitorService::class.java).setAction(ACTION_REFRESH))
        }

        fun reloadOfflineData(context: Context) {
            send(
                context,
                Intent(context, SpeedMonitorService::class.java).setAction(ACTION_RELOAD_OFFLINE_DATA)
            )
        }

        private fun send(context: Context, intent: Intent) {
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
