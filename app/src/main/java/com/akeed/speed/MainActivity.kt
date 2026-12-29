package com.akeed.speed

import android.Manifest
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.format.DateFormat
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import com.akeed.speed.data.City
import com.akeed.speed.data.LocalSpeedLimitRepository
import com.akeed.speed.data.OfflineZoneStore
import com.akeed.speed.data.SpeedZone
import com.akeed.speed.databinding.ActivityMainBinding
import com.akeed.speed.domain.GpsState
import com.akeed.speed.domain.SpeedStatus
import com.akeed.speed.domain.SpeedStatusResolver
import com.akeed.speed.settings.AppSettings
import com.akeed.speed.settings.AppSettingsRepository
import com.akeed.speed.settings.AppTheme
import com.akeed.speed.ui.ClockView
import com.akeed.speed.ui.SpeedGaugeView
import com.akeed.speed.update.AppUpdater
import com.akeed.speed.update.RegionPackManager
import com.akeed.speed.update.SpeedPackUpdater
import com.akeed.speed.update.UpdateManifest
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val offlineZoneStore by lazy { OfflineZoneStore(this) }
    private var repository = LocalSpeedLimitRepository()
    private val settingsRepository by lazy { AppSettingsRepository(this) }
    private val clockHandler = Handler(Looper.getMainLooper())

    private var latestSnapshot = MonitorSnapshot()
    private var zoneList: List<SpeedZone> = emptyList()
    private var selectedCity = City.JEDDAH
    private var updatingUi = false
    private var suppressSpinnerCallbacks = false
    private var suppressAppearanceCallbacks = false
    private var panelOpen = false
    private var restorePanelPending = false
    private var lastRenderedBannerStatus = SpeedStatus.NORMAL
    private var idleModeShown = false
    private var idleDismissedByTouch = false
    private var idleDriftAnimator: ValueAnimator? = null
    private var lastDockAnchor = floatArrayOf(0f, 0f, 0.35f)
    private val appUpdater by lazy { AppUpdater(this) }
    private var availableUpdate: UpdateManifest? = null
    private var updatePromptPending = false
    private var updateBusy = false
    private var pendingInstallApk: File? = null
    private var updateDialog: AlertDialog? = null
    private var gaugeStyleToast: Toast? = null
    private val speedPackUpdater by lazy { SpeedPackUpdater(this) }
    private var speedPackBusy = false
    private val regionPackManager by lazy { RegionPackManager.get(this) }

    private val regionPackListener = object : RegionPackManager.Listener {
        override fun onStatusChanged(status: RegionPackManager.Status) {
            if (isDestroyed) return
            renderRegionPackStatus(status)
        }
    }

    private val stateListener: (MonitorSnapshot) -> Unit = { snapshot ->
        latestSnapshot = snapshot
        render(snapshot)
    }

    private val clockTicker = object : Runnable {
        override fun run() {
            updateClock()
            syncAutoTheme()
            clockHandler.postDelayed(this, CLOCK_TICK_MS)
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (!latestSnapshot.demoEnabled) {
            SpeedMonitorService.refresh(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        restorePanelPending = savedInstanceState?.getBoolean(KEY_PANEL_OPEN, false) == true
        repository = LocalSpeedLimitRepository(offlineZoneStore.loadZones())

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()

        setupSettingsControls()
        setupAppearanceControls()
        setupBackgroundControls()
        setupApiKeyControls()
        setupOfflineControls()
        setupDemoPanel()
        setupUpdateControls()
        setupClickListeners()
        updateClock()
        SpeedMonitorService.start(this)
        appUpdater.deleteInstalledDownloads()
        if (appUpdater.isAutoCheckDue()) checkForUpdate(userInitiated = false)
        if (speedPackUpdater.isAutoCheckDue()) updateSpeedPack(userInitiated = false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_PANEL_OPEN, panelOpen)
    }

    override fun onDestroy() {
        updateDialog?.dismiss()
        appUpdater.shutdown()
        speedPackUpdater.shutdown()
        super.onDestroy()
    }

    override fun onStart() {
        super.onStart()
        startedActivities += 1
        MonitorState.uiVisible = true
        MonitorState.addListener(stateListener)
        regionPackManager.addListener(regionPackListener)
        clockHandler.post(clockTicker)
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        syncOverlaySwitch()
        SpeedMonitorService.refresh(this)
        pendingInstallApk?.let { apk ->
            if (appUpdater.canInstallPackages()) {
                pendingInstallApk = null
                launchInstaller(apk)
            }
        }
    }

    override fun onStop() {
        startedActivities = (startedActivities - 1).coerceAtLeast(0)
        if (!isChangingConfigurations) MonitorState.uiVisible = startedActivities > 0
        clockHandler.removeCallbacks(clockTicker)
        MonitorState.removeListener(stateListener)
        regionPackManager.removeListener(regionPackListener)
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    private fun setupSettingsControls() {
        binding.toleranceSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                binding.toleranceValue.text = getString(R.string.settings_tolerance_value, progress)
                settingsRepository.setToleranceKmh(progress)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        binding.calibrationSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val percent = progress + AppSettings.MIN_CALIBRATION_PERCENT
                binding.calibrationValue.text = formatCalibrationPercent(percent)
                settingsRepository.setCalibrationPercent(percent)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
    }

    private fun populateSettingsControls() {
        val settings = settingsRepository.current()
        binding.toleranceSeek.progress = settings.toleranceKmh
        binding.toleranceValue.text = getString(R.string.settings_tolerance_value, settings.toleranceKmh)
        binding.calibrationSeek.progress =
            settings.calibrationPercent - AppSettings.MIN_CALIBRATION_PERCENT
        binding.calibrationValue.text = formatCalibrationPercent(settings.calibrationPercent)
        suppressAppearanceCallbacks = true
        binding.themeModeSpinner.setSelection(settings.themeMode, false)
        binding.gaugeStyleSpinner.setSelection(settings.gaugeStyle, false)
        binding.clockThemeSpinner.setSelection(settings.clockTheme, false)
        suppressAppearanceCallbacks = false
        binding.switchAutoStart.isChecked = settings.autoStartOnBoot
        binding.switchOverlay.isChecked = settings.overlayEnabled
        binding.switchIdleClock.isChecked = settings.idleClockEnabled
        binding.switchOfflineMode.isChecked = settings.offlineMode
        binding.switchRegionPackAuto.isChecked = settings.regionPackAutoDownload
        binding.apiKeyInput.setText(settings.tomtomApiKey)
        renderApiKeyStatus()
        renderOfflineDataStatus()
        renderRegionPackStatus(regionPackManager.status())
    }

    private fun setupApiKeyControls() {
        binding.saveApiKeyButton.setOnClickListener { saveApiKey() }
        binding.apiKeyInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                saveApiKey()
                true
            } else {
                false
            }
        }
        renderApiKeyStatus()
    }

    private fun saveApiKey() {
        val key = binding.apiKeyInput.text?.toString()?.trim().orEmpty()
        binding.apiKeyInput.setText(key)
        binding.apiKeyInput.setSelection(key.length)
        settingsRepository.setTomTomApiKey(key)
        SpeedMonitorService.refresh(this)
        renderApiKeyStatus()
        val toastRes = if (key.isEmpty()) R.string.api_key_cleared_toast else R.string.api_key_saved_toast
        Toast.makeText(this, toastRes, Toast.LENGTH_SHORT).show()
        hideApiKeyKeyboard()
    }

    private fun hideApiKeyKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(binding.apiKeyInput.windowToken, 0)
        binding.apiKeyInput.clearFocus()
    }

    private fun renderApiKeyStatus() {
        val stored = settingsRepository.current().tomtomApiKey.trim()
        val statusRes = if (stored.isNotEmpty()) {
            R.string.api_key_status_saved
        } else {
            R.string.api_key_status_missing
        }
        binding.apiKeyStatus.setText(statusRes)
    }

    private fun setupOfflineControls() {
        binding.switchOfflineMode.setOnCheckedChangeListener { _, isChecked ->
            if (updatingUi) return@setOnCheckedChangeListener
            settingsRepository.setOfflineMode(isChecked)
        }
        binding.switchRegionPackAuto.setOnCheckedChangeListener { _, isChecked ->
            if (updatingUi) return@setOnCheckedChangeListener
            settingsRepository.setRegionPackAutoDownload(isChecked)
        }
        binding.downloadRegionPackButton.setOnClickListener { requestRegionPackSync() }
        binding.clearOfflineDataButton.setOnClickListener { confirmClearOfflineData() }
        binding.updateSpeedPackButton.setOnClickListener { updateSpeedPack(userInitiated = true) }
        renderOfflineDataStatus()
        renderSpeedPackStatus()
        renderRegionPackStatus(regionPackManager.status())
    }

    private fun requestRegionPackSync() {
        val status = regionPackManager.status()
        when (status.phase) {
            RegionPackManager.Phase.SYNCING -> return
            RegionPackManager.Phase.WAITING_LOCATION -> {
                Toast.makeText(this, R.string.region_pack_waiting_toast, Toast.LENGTH_SHORT).show()
            }

            else -> {
                Toast.makeText(this, R.string.region_pack_syncing_toast, Toast.LENGTH_SHORT).show()
                SpeedMonitorService.syncRegionPacks(this)
            }
        }
    }

    private fun renderRegionPackStatus(status: RegionPackManager.Status) {
        val text = when (status.phase) {
            RegionPackManager.Phase.WAITING_LOCATION ->
                getString(R.string.region_pack_status_waiting)

            RegionPackManager.Phase.SYNCING ->
                getString(R.string.region_pack_status_syncing)

            RegionPackManager.Phase.READY ->
                if (status.requiredCells > 0) {
                    getString(
                        R.string.region_pack_status_ready,
                        status.requiredCells,
                        status.installedCells
                    )
                } else {
                    getString(R.string.region_pack_status_ready_base, status.installedCells)
                }

            RegionPackManager.Phase.NEEDS_DOWNLOAD ->
                getString(
                    R.string.region_pack_status_needs,
                    status.readyCells,
                    status.requiredCells
                )

            RegionPackManager.Phase.OFFLINE -> getString(R.string.region_pack_status_offline)
            RegionPackManager.Phase.FAILED -> getString(R.string.region_pack_status_failed)
        }
        binding.regionPackStatus.text = text
        val syncing = status.phase == RegionPackManager.Phase.SYNCING
        binding.downloadRegionPackButton.isEnabled = !syncing
        binding.downloadRegionPackButton.alpha = if (syncing) 0.45f else 1f
    }

    private fun renderSpeedPackStatus() {
        speedPackUpdater.installedVersion { version ->
            if (isDestroyed) return@installedVersion
            binding.speedPackStatus.text = if (version > 0) {
                getString(R.string.speed_pack_status, formatPackVersion(version))
            } else {
                getString(R.string.speed_pack_status_missing)
            }
        }
        binding.updateSpeedPackButton.isEnabled = !speedPackBusy
        binding.updateSpeedPackButton.alpha = if (speedPackBusy) 0.45f else 1f
    }

    private fun formatPackVersion(version: Int): String =
        "%04d-%02d-%02d".format(Locale.US, version / 10000, version / 100 % 100, version % 100)

    private fun updateSpeedPack(userInitiated: Boolean) {
        if (speedPackBusy) return
        speedPackBusy = true
        renderSpeedPackStatus()
        if (userInitiated) Toast.makeText(this, R.string.speed_pack_updating, Toast.LENGTH_SHORT).show()
        speedPackUpdater.checkAndUpdate { result ->
            if (isDestroyed) return@checkAndUpdate
            speedPackBusy = false
            if (result is SpeedPackUpdater.Result.Updated) SpeedMonitorService.reloadOfflineData(this)
            renderSpeedPackStatus()
            val messageRes = when (result) {
                is SpeedPackUpdater.Result.Updated -> R.string.speed_pack_updated
                SpeedPackUpdater.Result.UpToDate -> R.string.speed_pack_up_to_date
                SpeedPackUpdater.Result.Failed -> R.string.speed_pack_update_failed
            }
            if (userInitiated || result is SpeedPackUpdater.Result.Updated) {
                Toast.makeText(this, messageRes, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun renderOfflineDataStatus() {
        val imported = offlineZoneStore.importedCount()
        binding.offlineDataStatus.text = getString(R.string.offline_data_status, imported)
        binding.offlineDataStatus.isVisible = imported > 0
        binding.clearOfflineDataButton.isVisible = imported > 0
    }

    private fun confirmClearOfflineData() {
        AlertDialog.Builder(this)
            .setTitle(R.string.offline_clear_title)
            .setMessage(R.string.offline_clear_message)
            .setPositiveButton(R.string.offline_clear_confirm) { _, _ -> clearOfflineData() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun clearOfflineData() {
        offlineZoneStore.clear()
        applyOfflineDataChange(getString(R.string.offline_clear_done))
    }

    private fun applyOfflineDataChange(message: String) {
        repository = LocalSpeedLimitRepository(offlineZoneStore.loadZones())
        SpeedMonitorService.reloadOfflineData(this)
        if (panelOpen) {
            populateZones(selectedCity, preferredZoneId = latestSnapshot.zoneId, sendSelection = false)
        }
        renderOfflineDataStatus()
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun setupUpdateControls() {
        binding.installedVersionText.text =
            getString(R.string.update_installed_version, appUpdater.installedVersionName)
        binding.updateActionButton.setOnClickListener {
            val update = availableUpdate
            if (update == null) checkForUpdate(userInitiated = true) else downloadAndInstall(update)
        }
        renderUpdateButton()
    }

    private fun checkForUpdate(userInitiated: Boolean) {
        if (updateBusy) return
        updateBusy = true
        if (userInitiated) showUpdateStatus(getString(R.string.update_status_checking))
        renderUpdateButton()
        appUpdater.checkForUpdate { result ->
            if (isDestroyed) return@checkForUpdate
            updateBusy = false
            when (result) {
                is AppUpdater.CheckResult.Available -> {
                    availableUpdate = result.manifest
                    updatePromptPending = !userInitiated
                    showUpdateStatus(getString(R.string.update_status_available, result.manifest.versionName))
                }
                AppUpdater.CheckResult.UpToDate ->
                    if (userInitiated) showUpdateStatus(getString(R.string.update_status_up_to_date))
                AppUpdater.CheckResult.Failed ->
                    if (userInitiated) showUpdateStatus(getString(R.string.update_status_failed))
            }
            renderUpdateButton()
            maybePromptForUpdate()
        }
    }

    private fun maybePromptForUpdate() {
        if (!updatePromptPending || isMoving() || updateBusy) return
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        val update = availableUpdate ?: return
        updatePromptPending = false
        val notes = update.notes.ifBlank { getString(R.string.update_dialog_default_notes) }
        updateDialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.update_dialog_title, update.versionName))
            .setMessage(notes)
            .setPositiveButton(R.string.update_dialog_install) { _, _ -> downloadAndInstall(update) }
            .setNegativeButton(R.string.update_dialog_later, null)
            .show()
    }

    private fun downloadAndInstall(update: UpdateManifest) {
        if (updateBusy) return
        if (isMoving()) {
            Toast.makeText(this, R.string.update_blocked_while_driving, Toast.LENGTH_LONG).show()
            return
        }
        updateBusy = true
        renderUpdateButton()
        showUpdateStatus(getString(R.string.update_status_downloading, 0))
        appUpdater.download(
            update,
            onProgress = { percent ->
                if (!isDestroyed) showUpdateStatus(getString(R.string.update_status_downloading, percent))
            }
        ) { apk ->
            if (isDestroyed) return@download
            updateBusy = false
            renderUpdateButton()
            if (apk == null) {
                showUpdateStatus(getString(R.string.update_status_download_failed))
                return@download
            }
            showUpdateStatus(getString(R.string.update_status_ready))
            installApk(apk)
        }
    }

    private fun installApk(apk: File) {
        if (appUpdater.canInstallPackages()) {
            launchInstaller(apk)
            return
        }
        pendingInstallApk = apk
        Toast.makeText(this, R.string.update_allow_install_toast, Toast.LENGTH_LONG).show()
        val opened = runCatching { startActivity(appUpdater.installPermissionIntent()) }.isSuccess
        if (!opened) {
            pendingInstallApk = null
            Toast.makeText(this, R.string.update_no_installer, Toast.LENGTH_LONG).show()
        }
    }

    private fun launchInstaller(apk: File) {
        val opened = runCatching { startActivity(appUpdater.installIntent(apk)) }.isSuccess
        if (!opened) Toast.makeText(this, R.string.update_no_installer, Toast.LENGTH_LONG).show()
    }

    private fun renderUpdateButton() {
        val update = availableUpdate
        binding.updateActionButton.text = if (update != null) {
            getString(R.string.update_install_button, update.versionName)
        } else {
            getString(R.string.update_check_button)
        }
        binding.updateActionButton.isEnabled = !updateBusy
        binding.updateActionButton.alpha = if (updateBusy) 0.45f else 1f
    }

    private fun showUpdateStatus(message: String) {
        binding.updateStatusText.isVisible = true
        binding.updateStatusText.text = message
    }

    private fun isMoving(): Boolean =
        !latestSnapshot.demoEnabled && (latestSnapshot.speedKmh ?: 0f) >= MOVING_SPEED_KMH

    private fun setupBackgroundControls() {
        binding.switchAutoStart.setOnCheckedChangeListener { _, isChecked ->
            if (updatingUi) return@setOnCheckedChangeListener
            settingsRepository.setAutoStartOnBoot(isChecked)
        }
        binding.switchOverlay.setOnCheckedChangeListener { _, isChecked ->
            if (updatingUi) return@setOnCheckedChangeListener
            settingsRepository.setOverlayEnabled(isChecked)
            if (isChecked && !Settings.canDrawOverlays(this)) {
                openOverlayPermissionSettings()
            }
        }
        binding.switchIdleClock.setOnCheckedChangeListener { _, isChecked ->
            if (updatingUi) return@setOnCheckedChangeListener
            settingsRepository.setIdleClockEnabled(isChecked)
            render(latestSnapshot)
        }
    }

    private fun syncOverlaySwitch() {
        val settings = settingsRepository.current()
        val granted = Settings.canDrawOverlays(this)
        if (settings.overlayEnabled && !granted) {
            settingsRepository.setOverlayEnabled(false)
        }
        val effective = settings.overlayEnabled && granted
        if (binding.switchOverlay.isChecked != effective) {
            updatingUi = true
            binding.switchOverlay.isChecked = effective
            updatingUi = false
        }
    }

    private fun openOverlayPermissionSettings() {
        val packageUri = Uri.parse("package:$packageName")
        val opened = runCatching {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri))
        }.isSuccess
        if (!opened) {
            runCatching { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)) }
        }
    }

    private fun formatCalibrationPercent(percent: Int): String =
        if (percent > 0) "+$percent%" else "$percent%"

    private fun gaugeStyleNames(): List<String> = listOf(
        getString(R.string.gauge_style_classic),
        getString(R.string.gauge_style_minimal),
        getString(R.string.gauge_style_sport),
        getString(R.string.gauge_style_modern)
    )

    private fun setupAppearanceControls() {
        binding.themeModeSpinner.adapter = createSpinnerAdapter(
            listOf(
                getString(R.string.theme_mode_night),
                getString(R.string.theme_mode_day),
                getString(R.string.theme_mode_auto)
            )
        )
        binding.themeModeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressAppearanceCallbacks || updatingUi) return
                if (settingsRepository.current().themeMode == position) return
                settingsRepository.setThemeMode(position)
                AppTheme.applyToApp(this@MainActivity)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        binding.gaugeStyleSpinner.adapter = createSpinnerAdapter(gaugeStyleNames())
        binding.gaugeStyleSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressAppearanceCallbacks) return
                settingsRepository.setGaugeStyle(position)
                render(latestSnapshot)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        binding.clockThemeSpinner.adapter = createSpinnerAdapter(
            listOf(
                getString(R.string.clock_theme_classic),
                getString(R.string.clock_theme_neon),
                getString(R.string.clock_theme_analog)
            )
        )
        binding.clockThemeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressAppearanceCallbacks) return
                settingsRepository.setClockTheme(position)
                updateClock()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun setupDemoPanel() {
        binding.citySpinner.adapter = createSpinnerAdapter(
            listOf(getString(R.string.city_jeddah), getString(R.string.city_makkah))
        )
        binding.citySpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressSpinnerCallbacks) return
                selectedCity = if (position == 0) City.JEDDAH else City.MAKKAH
                populateZones(selectedCity, preferredZoneId = null, sendSelection = true)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        binding.zoneSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressSpinnerCallbacks) return
                val zone = zoneList.getOrNull(position) ?: return
                SpeedMonitorService.setDemoZone(this@MainActivity, zone.id)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        binding.switchDemo.setOnCheckedChangeListener { _, isChecked ->
            if (updatingUi) return@setOnCheckedChangeListener
            syncDemoControlsEnabled(isChecked)
            SpeedMonitorService.setDemoEnabled(this, isChecked)
            if (!isChecked && !hasFineLocationPermission()) {
                requestLocationPermissions()
            }
        }

        binding.demoSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                binding.demoSpeedValue.text = getString(R.string.demo_speed_value, progress)
                SpeedMonitorService.setDemoSpeed(this@MainActivity, progress)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
    }

    private fun setupClickListeners() {
        binding.settingsButton.setOnClickListener { openPanel() }
        binding.statusChip.setOnClickListener { openPanel() }
        binding.clockCard.setOnClickListener { cycleClockTheme() }
        binding.speedArea.setOnLongClickListener {
            cycleGaugeStyle()
            true
        }
        ViewCompat.replaceAccessibilityAction(
            binding.speedArea,
            AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
            getString(R.string.cd_gauge_style_hint),
            null
        )
        binding.idleContainer.setOnClickListener {
            if (idleModeShown) {
                idleDismissedByTouch = true
                renderIdleMode(false)
            }
        }
        binding.panelScrim.setOnClickListener { closePanel() }
        binding.closePanelButton.setOnClickListener { closePanel() }

        binding.permissionPrimaryButton.setOnClickListener { handlePermissionPrimary() }
        binding.permissionSecondaryButton.setOnClickListener {
            SpeedMonitorService.setDemoEnabled(this, true)
        }

        binding.quick60.setOnClickListener { applyQuickSpeed(60) }
        binding.quick80.setOnClickListener { applyQuickSpeed(80) }
        binding.quick100.setOnClickListener { applyQuickSpeed(100) }
        binding.quick120.setOnClickListener { applyQuickSpeed(120) }
    }

    private fun createSpinnerAdapter(items: List<String>): ArrayAdapter<String> =
        ArrayAdapter(this, R.layout.item_spinner_selected, items).apply {
            setDropDownViewResource(R.layout.item_spinner_dropdown)
        }

    private fun populateZones(city: City, preferredZoneId: String?, sendSelection: Boolean) {
        val zones = repository.zonesForCity(city)
        zoneList = zones
        val previousSuppress = suppressSpinnerCallbacks
        suppressSpinnerCallbacks = true
        binding.zoneSpinner.adapter = createSpinnerAdapter(
            zones.map { "${it.nameAr} • ${it.limitKmh} كم/س" }
        )
        val selectedIndex = zones.indexOfFirst { it.id == preferredZoneId }.takeIf { it >= 0 } ?: 0
        binding.zoneSpinner.setSelection(selectedIndex, false)
        suppressSpinnerCallbacks = previousSuppress
        if (sendSelection) {
            zones.getOrNull(selectedIndex)?.let { SpeedMonitorService.setDemoZone(this, it.id) }
        }
    }

    override fun onBackPressed() {
        if (panelOpen) {
            closePanel()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::binding.isInitialized) applySettingsColumnsLayout()
    }

    private fun applySettingsColumnsLayout() {
        val config = resources.configuration
        val singleColumn = config.screenWidthDp < SETTINGS_TWO_COLUMN_MIN_WIDTH_DP ||
            config.fontScale >= SETTINGS_TWO_COLUMN_MAX_FONT_SCALE
        binding.settingsColumns.orientation =
            if (singleColumn) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        val one = binding.settingsColumnOne.layoutParams as LinearLayout.LayoutParams
        val two = binding.settingsColumnTwo.layoutParams as LinearLayout.LayoutParams
        val horizontalGap = (SETTINGS_COLUMN_HORIZONTAL_GAP_DP * resources.displayMetrics.density).roundToInt()
        val verticalGap = (SETTINGS_COLUMN_VERTICAL_GAP_DP * resources.displayMetrics.density).roundToInt()
        if (singleColumn) {
            one.width = LinearLayout.LayoutParams.MATCH_PARENT
            one.weight = 0f
            two.width = LinearLayout.LayoutParams.MATCH_PARENT
            two.weight = 0f
            two.marginStart = 0
            two.topMargin = verticalGap
        } else {
            one.width = 0
            one.weight = 1f
            two.width = 0
            two.weight = 1f
            two.marginStart = horizontalGap
            two.topMargin = 0
        }
        binding.settingsColumnOne.layoutParams = one
        binding.settingsColumnTwo.layoutParams = two
    }

    private fun openPanel() {
        if (panelOpen) return
        panelOpen = true
        applySettingsColumnsLayout()
        binding.demoPanel.animate().cancel()
        populatePanelFrom(latestSnapshot)
        binding.panelScrim.isVisible = true
        binding.demoPanel.isVisible = true
        binding.panelScrim.alpha = 1f
        binding.demoPanel.alpha = 0f
        binding.demoPanel.animate()
            .alpha(1f)
            .setDuration(200L)
            .start()
    }

    private fun closePanel() {
        if (!panelOpen) return
        panelOpen = false
        hideApiKeyKeyboard()
        binding.demoPanel.animate().cancel()
        binding.panelScrim.animate().cancel()
        binding.demoPanel.animate()
            .alpha(0f)
            .setDuration(150L)
            .withEndAction {
                if (!panelOpen) {
                    binding.demoPanel.isVisible = false
                    binding.panelScrim.isVisible = false
                }
            }
            .start()
    }

    private fun hidePanelImmediately() {
        panelOpen = false
        binding.demoPanel.animate().cancel()
        binding.panelScrim.animate().cancel()
        binding.demoPanel.isVisible = false
        binding.panelScrim.isVisible = false
    }

    private fun populatePanelFrom(snapshot: MonitorSnapshot) {
        updatingUi = true
        populateSettingsControls()
        binding.switchDemo.isChecked = snapshot.demoEnabled
        binding.demoSeek.progress = snapshot.demoSpeedKmh
        binding.demoSpeedValue.text = getString(R.string.demo_speed_value, snapshot.demoSpeedKmh)
        syncDemoControlsEnabled(snapshot.demoEnabled)

        val zone = snapshot.zoneId?.let(repository::zoneById)
        val city = if (zone?.city == City.MAKKAH) City.MAKKAH else City.JEDDAH
        selectedCity = city
        suppressSpinnerCallbacks = true
        binding.citySpinner.setSelection(if (city == City.JEDDAH) 0 else 1, false)
        suppressSpinnerCallbacks = false
        populateZones(city, preferredZoneId = zone?.id, sendSelection = false)
        updatingUi = false
    }

    private fun syncPanelControls(snapshot: MonitorSnapshot) {
        if (!panelOpen) return
        if (binding.switchDemo.isChecked != snapshot.demoEnabled) {
            updatingUi = true
            binding.switchDemo.isChecked = snapshot.demoEnabled
            updatingUi = false
        }
        syncDemoControlsEnabled(snapshot.demoEnabled)
    }

    private fun syncDemoControlsEnabled(enabled: Boolean) {
        val alpha = if (enabled) 1f else 0.45f
        binding.demoSeek.isEnabled = enabled
        binding.demoSeek.alpha = alpha
        binding.demoSpeedValue.alpha = alpha
        listOf(binding.quick60, binding.quick80, binding.quick100, binding.quick120).forEach {
            it.isEnabled = enabled
            it.alpha = alpha
        }
    }

    private fun applyQuickSpeed(speedKmh: Int) {
        if (!latestSnapshot.demoEnabled) return
        binding.demoSeek.progress = speedKmh
        binding.demoSpeedValue.text = getString(R.string.demo_speed_value, speedKmh)
        SpeedMonitorService.setDemoSpeed(this, speedKmh)
    }

    private fun cycleClockTheme() {
        val current = settingsRepository.current().clockTheme
        val next = (current + 1) % AppSettings.CLOCK_THEME_COUNT
        settingsRepository.setClockTheme(next)
        updateClock()
        if (panelOpen) {
            suppressAppearanceCallbacks = true
            binding.clockThemeSpinner.setSelection(next, false)
            suppressAppearanceCallbacks = false
        }
    }

    private fun cycleGaugeStyle() {
        val current = settingsRepository.current().gaugeStyle
        val next = (current + 1) % AppSettings.GAUGE_STYLE_COUNT
        settingsRepository.setGaugeStyle(next)
        render(latestSnapshot)
        if (panelOpen) {
            suppressAppearanceCallbacks = true
            binding.gaugeStyleSpinner.setSelection(next, false)
            suppressAppearanceCallbacks = false
        }
        gaugeStyleToast?.cancel()
        gaugeStyleToast = Toast.makeText(
            this,
            getString(R.string.gauge_style_changed_toast, gaugeStyleNames()[next]),
            Toast.LENGTH_SHORT
        ).also { it.show() }
    }

    private fun render(snapshot: MonitorSnapshot) {
        latestSnapshot = snapshot
        val status = SpeedStatusResolver.resolve(
            snapshot.speedKmh,
            snapshot.limitKmh,
            snapshot.toleranceKmh,
            snapshot.visualAlertActive
        )

        renderStatus(snapshot)
        renderDashboard(snapshot, status)
        renderFooter(snapshot, status)
        renderPermissionOverlay(snapshot)

        if (status != lastRenderedBannerStatus) {
            val wasNormal = lastRenderedBannerStatus == SpeedStatus.NORMAL
            lastRenderedBannerStatus = status
            if (status != SpeedStatus.NORMAL && wasNormal) {
                binding.alertBanner.animate().cancel()
                binding.alertBanner.alpha = 0f
                binding.alertBanner.animate().alpha(1f).setDuration(150L).start()
            } else if (status == SpeedStatus.NORMAL) {
                binding.alertBanner.animate().cancel()
                binding.alertBanner.alpha = 1f
            }
        }

        syncPanelControls(snapshot)
        maybePromptForUpdate()
        if (restorePanelPending) {
            restorePanelPending = false
            if (!panelOpen) openPanel()
        }
    }

    private fun renderStatus(snapshot: MonitorSnapshot) {
        val label: String
        val colorRes: Int
        val backgroundRes: Int
        when {
            snapshot.demoEnabled -> {
                label = getString(R.string.status_demo)
                colorRes = R.color.accent
                backgroundRes = R.drawable.bg_chip
            }

            snapshot.gpsState == GpsState.PERMISSION_REQUIRED -> {
                label = getString(R.string.status_permission)
                colorRes = R.color.danger
                backgroundRes = R.drawable.bg_chip_danger
            }

            snapshot.gpsState == GpsState.DISABLED -> {
                label = getString(R.string.status_gps_disabled)
                colorRes = R.color.warning
                backgroundRes = R.drawable.bg_chip_warn
            }

            snapshot.gpsState == GpsState.ACTIVE -> {
                label = getString(R.string.status_gps_connected)
                colorRes = R.color.good
                backgroundRes = R.drawable.bg_chip_good
            }

            else -> {
                label = getString(R.string.status_gps_searching)
                colorRes = R.color.warning
                backgroundRes = R.drawable.bg_chip_warn
            }
        }
        val color = ContextCompat.getColor(this, colorRes)
        binding.statusChip.setBackgroundResource(backgroundRes)
        binding.statusChipText.text = label
        binding.statusChipText.setTextColor(color)
        binding.statusIcon.imageTintList = ColorStateList.valueOf(color)
        binding.statusSignalBars.isVisible = !snapshot.demoEnabled
        if (!snapshot.demoEnabled) {
            val level = if (snapshot.gpsState == GpsState.ACTIVE) accuracyLevel(snapshot.gpsAccuracyMeters) else 0
            binding.statusSignalBars.setSignal(level, color)
        }
    }

    private fun accuracyLevel(accuracyMeters: Float?): Int = when {
        accuracyMeters == null -> 1
        accuracyMeters <= 10f -> 4
        accuracyMeters <= 20f -> 3
        accuracyMeters <= 35f -> 2
        else -> 1
    }

    private fun accuracyColorRes(accuracyMeters: Float?): Int = when {
        accuracyMeters == null -> R.color.warning
        accuracyMeters <= 20f -> R.color.good
        else -> R.color.warning
    }

    private fun statusColorRes(status: SpeedStatus): Int = when (status) {
        SpeedStatus.NORMAL -> R.color.accent
        SpeedStatus.APPROACHING -> R.color.warning
        SpeedStatus.EXCEEDING -> R.color.danger
    }

    private fun renderDashboard(snapshot: MonitorSnapshot, status: SpeedStatus) {
        if (!snapshot.isIdle) idleDismissedByTouch = false
        val showIdle = snapshot.isIdle &&
            !idleDismissedByTouch &&
            settingsRepository.current().idleClockEnabled
        renderIdleMode(showIdle)

        val roundedSpeed = snapshot.speedKmh?.let { it.roundToInt().coerceAtLeast(0) }
        val statusColor = ContextCompat.getColor(this, statusColorRes(status))
        val gaugeStyle = SpeedGaugeView.Style.fromIndex(settingsRepository.current().gaugeStyle)
        binding.speedValue.text = roundedSpeed?.toString() ?: getString(R.string.speed_placeholder)
        binding.speedValue.setTextColor(
            if (gaugeStyle == SpeedGaugeView.Style.MODERN && status == SpeedStatus.NORMAL) {
                ContextCompat.getColor(this, R.color.speed_value)
            } else {
                statusColor
            }
        )
        binding.speedLabel.isVisible = gaugeStyle == SpeedGaugeView.Style.MODERN

        binding.gaugeView.setStyle(gaugeStyle)
        binding.gaugeView.setState(snapshot.speedKmh, snapshot.limitKmh, status)
        binding.limitSign.setLimit(snapshot.limitKmh, status == SpeedStatus.EXCEEDING)

        val street = snapshot.streetName
        val city = snapshot.cityName
        if (street != null || city != null) {
            binding.streetNameText.text = street ?: getString(R.string.street_unknown)
            binding.cityText.text = city.orEmpty()
        } else {
            when {
                snapshot.demoEnabled -> {
                    binding.streetNameText.text = getString(R.string.street_unknown)
                    binding.cityText.text = ""
                }

                snapshot.gpsState == GpsState.SEARCHING -> {
                    binding.streetNameText.text = getString(R.string.gps_waiting_hint)
                    binding.cityText.text = getString(R.string.gps_searching_hint)
                }

                snapshot.gpsState == GpsState.ACTIVE -> {
                    binding.streetNameText.text = getString(R.string.street_unknown)
                    binding.cityText.text = getString(
                        if (snapshot.usingLiveProvider) R.string.city_unknown_live else R.string.city_unknown
                    )
                }

                else -> {
                    binding.streetNameText.text = getString(R.string.street_not_available)
                    binding.cityText.text = ""
                }
            }
        }

        renderAccuracyCard(snapshot)
        renderRoadCard(snapshot)
    }

    private fun renderAccuracyCard(snapshot: MonitorSnapshot) {
        val accuracy = snapshot.gpsAccuracyMeters
        val text: String
        val valueColorRes: Int
        val level: Int
        val barsColorRes: Int
        when {
            snapshot.demoEnabled -> {
                text = getString(R.string.accuracy_demo)
                valueColorRes = R.color.text_secondary
                level = 0
                barsColorRes = R.color.stroke
            }

            snapshot.gpsState == GpsState.ACTIVE && accuracy != null -> {
                text = getString(R.string.accuracy_value, accuracy.roundToInt().coerceAtLeast(1))
                valueColorRes = accuracyColorRes(accuracy)
                level = accuracyLevel(accuracy)
                barsColorRes = valueColorRes
            }

            snapshot.gpsState == GpsState.ACTIVE -> {
                text = getString(R.string.accuracy_no_fix)
                valueColorRes = R.color.warning
                level = 1
                barsColorRes = R.color.warning
            }

            snapshot.gpsState == GpsState.SEARCHING -> {
                text = getString(R.string.accuracy_searching)
                valueColorRes = R.color.warning
                level = 0
                barsColorRes = R.color.warning
            }

            snapshot.gpsState == GpsState.PERMISSION_REQUIRED -> {
                text = getString(R.string.accuracy_permission)
                valueColorRes = R.color.danger
                level = 0
                barsColorRes = R.color.danger
            }

            snapshot.gpsState == GpsState.DISABLED -> {
                text = getString(R.string.accuracy_disabled)
                valueColorRes = R.color.warning
                level = 0
                barsColorRes = R.color.warning
            }

            else -> {
                text = getString(R.string.accuracy_unavailable)
                valueColorRes = R.color.text_secondary
                level = 0
                barsColorRes = R.color.stroke
            }
        }
        val valueColor = ContextCompat.getColor(this, valueColorRes)
        binding.accuracyValue.text = text
        binding.accuracyValue.setTextColor(valueColor)
        binding.accuracyIcon.imageTintList = ColorStateList.valueOf(valueColor)
        binding.accuracySignalBars.setSignal(level, ContextCompat.getColor(this, barsColorRes))
    }

    private fun renderRoadCard(snapshot: MonitorSnapshot) {
        val text: String
        val valueColorRes: Int
        val iconColorRes: Int
        when {
            snapshot.demoEnabled -> {
                text = getString(R.string.road_status_demo)
                valueColorRes = R.color.accent
                iconColorRes = R.color.accent
            }

            snapshot.gpsState == GpsState.ACTIVE -> {
                if (snapshot.limitKmh != null) {
                    text = getString(R.string.road_status_known)
                    valueColorRes = R.color.good
                    iconColorRes = R.color.accent
                } else {
                    text = getString(R.string.road_status_unknown_limit)
                    valueColorRes = R.color.warning
                    iconColorRes = R.color.warning
                }
            }

            snapshot.gpsState == GpsState.SEARCHING -> {
                text = getString(R.string.road_status_searching)
                valueColorRes = R.color.warning
                iconColorRes = R.color.warning
            }

            snapshot.gpsState == GpsState.PERMISSION_REQUIRED -> {
                text = getString(R.string.road_status_permission)
                valueColorRes = R.color.danger
                iconColorRes = R.color.danger
            }

            snapshot.gpsState == GpsState.DISABLED -> {
                text = getString(R.string.road_status_disabled)
                valueColorRes = R.color.warning
                iconColorRes = R.color.warning
            }

            else -> {
                text = getString(R.string.road_status_unknown_limit)
                valueColorRes = R.color.text_secondary
                iconColorRes = R.color.text_secondary
            }
        }
        binding.roadStatusValue.text = text
        binding.roadStatusValue.setTextColor(ContextCompat.getColor(this, valueColorRes))
        binding.roadIcon.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(this, iconColorRes))
    }

    private fun renderFooter(snapshot: MonitorSnapshot, status: SpeedStatus) {
        val showBanner = status != SpeedStatus.NORMAL
        binding.normalFooter.isVisible = !showBanner
        binding.alertBanner.isVisible = showBanner

        if (!showBanner) return
        val exceeding = status == SpeedStatus.EXCEEDING
        binding.alertBanner.setBackgroundResource(
            if (exceeding) R.drawable.bg_alert else R.drawable.bg_alert_warn
        )
        binding.alertIcon.imageTintList = ColorStateList.valueOf(
            ContextCompat.getColor(this, if (exceeding) R.color.alert_icon else R.color.alert_warn_icon)
        )
        binding.alertTitleText.setTextColor(ContextCompat.getColor(this, R.color.alert_title))
        binding.alertSubtitleText.setTextColor(
            ContextCompat.getColor(this, if (exceeding) R.color.alert_subtitle else R.color.alert_warn_subtitle)
        )
        binding.alertTitleText.text = getString(
            if (exceeding) R.string.alert_overspeed_title else R.string.alert_approach_title
        )
        binding.alertSubtitleText.text = getString(
            if (exceeding) R.string.alert_subtitle else R.string.alert_approach_subtitle
        )
        val speed = snapshot.speedKmh?.roundToInt()?.coerceAtLeast(0) ?: 0
        val limit = snapshot.limitKmh ?: 0
        val excess = speed - limit
        if (exceeding && excess > 0) {
            binding.alertDeltaValue.text = getString(R.string.alert_delta_value, excess)
            binding.alertDeltaValue.setTextColor(ContextCompat.getColor(this, R.color.alert_delta))
            binding.alertDeltaUnit.setTextColor(ContextCompat.getColor(this, R.color.alert_delta))
            binding.alertDeltaBlock.isVisible = true
        } else {
            binding.alertDeltaBlock.isVisible = false
        }
    }

    private fun renderPermissionOverlay(snapshot: MonitorSnapshot) {
        val permissionNeeded =
            !snapshot.demoEnabled && snapshot.gpsState == GpsState.PERMISSION_REQUIRED
        val gpsDisabled = !snapshot.demoEnabled && snapshot.gpsState == GpsState.DISABLED
        val showOverlay = permissionNeeded || gpsDisabled

        if (!showOverlay) {
            binding.permissionOverlay.isVisible = false
            return
        }

        if (panelOpen) hidePanelImmediately()
        binding.permissionOverlay.isVisible = true
        if (permissionNeeded) {
            binding.permissionTitle.text = getString(R.string.permission_title)
            binding.permissionMessage.text = getString(R.string.permission_message)
            binding.permissionPrimaryButton.text = getString(
                if (canRequestLocationPermission()) R.string.permission_allow
                else R.string.permission_open_settings
            )
        } else {
            binding.permissionTitle.text = getString(R.string.gps_disabled_title)
            binding.permissionMessage.text = getString(R.string.gps_disabled_message)
            binding.permissionPrimaryButton.text = getString(R.string.gps_open_settings)
        }
    }

    private fun renderIdleMode(shouldShowIdle: Boolean) {
        if (shouldShowIdle == idleModeShown) return
        idleModeShown = shouldShowIdle
        binding.mainColumn.animate().cancel()
        binding.idleContainer.animate().cancel()
        binding.idleClock.animate().cancel()
        cancelIdleDrift()

        if (shouldShowIdle) {
            val anchor = dockedClockAnchor()
            lastDockAnchor = anchor
            val frame = binding.root
            binding.mainColumn.animate()
                .alpha(0f)
                .setDuration(220L)
                .withEndAction {
                    if (idleModeShown) binding.mainColumn.isVisible = false
                }
                .start()
            binding.idleContainer.isVisible = true
            binding.idleContainer.alpha = 1f
            binding.idleClock.pivotX = frame.width / 2f
            binding.idleClock.pivotY = frame.height / 2f
            binding.idleClock.alpha = 0f
            binding.idleClock.translationX = anchor[0]
            binding.idleClock.translationY = anchor[1]
            binding.idleClock.scaleX = anchor[2]
            binding.idleClock.scaleY = anchor[2]
            binding.idleClock.animate()
                .alpha(1f)
                .translationX(0f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(420L)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction {
                    if (idleModeShown) startIdleDrift()
                }
                .start()
        } else {
            binding.idleClock.animate()
                .alpha(0f)
                .translationX(lastDockAnchor[0])
                .translationY(lastDockAnchor[1])
                .scaleX(lastDockAnchor[2])
                .scaleY(lastDockAnchor[2])
                .setDuration(220L)
                .setInterpolator(AccelerateInterpolator())
                .withEndAction {
                    if (!idleModeShown) {
                        binding.idleContainer.isVisible = false
                        binding.idleClock.alpha = 1f
                        binding.idleClock.translationX = 0f
                        binding.idleClock.translationY = 0f
                        binding.idleClock.scaleX = 1f
                        binding.idleClock.scaleY = 1f
                    }
                }
                .start()
            binding.mainColumn.isVisible = true
            binding.mainColumn.alpha = 0f
            binding.mainColumn.animate()
                .alpha(1f)
                .setDuration(220L)
                .setStartDelay(80L)
                .start()
        }
    }

    private fun startIdleDrift() {
        cancelIdleDrift()
        val driftPx = IDLE_DRIFT_DP * resources.displayMetrics.density
        idleDriftAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = IDLE_DRIFT_DURATION_MS
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { animator ->
                val f = animator.animatedValue as Float
                binding.idleClock.scaleX = 1f + IDLE_DRIFT_SCALE * f
                binding.idleClock.scaleY = 1f + IDLE_DRIFT_SCALE * f
                binding.idleClock.translationY = -driftPx * f
            }
            start()
        }
    }

    private fun cancelIdleDrift() {
        idleDriftAnimator?.cancel()
        idleDriftAnimator = null
    }

    private fun dockedClockAnchor(): FloatArray {
        val frame = binding.root
        val dock = binding.dockedClock
        if (frame.width <= 0 || frame.height <= 0 || dock.width <= 0 || dock.height <= 0) {
            return floatArrayOf(0f, 0f, 0.35f)
        }
        val frameLoc = IntArray(2)
        val dockLoc = IntArray(2)
        frame.getLocationInWindow(frameLoc)
        dock.getLocationInWindow(dockLoc)
        val dx = (dockLoc[0] + dock.width / 2f) - (frameLoc[0] + frame.width / 2f)
        val dy = (dockLoc[1] + dock.height / 2f) - (frameLoc[1] + frame.height / 2f)
        val scale = minOf(
            dock.width / frame.width.toFloat(),
            dock.height / frame.height.toFloat()
        ).coerceIn(0.15f, 0.9f)
        return floatArrayOf(dx, dy, scale)
    }

    private fun syncAutoTheme() {
        if (settingsRepository.current().themeMode == AppTheme.MODE_AUTO) {
            AppTheme.applyToApp(this)
        }
    }

    private fun updateClock() {
        val now = Calendar.getInstance()
        val is24Hour = DateFormat.is24HourFormat(this)
        val pattern = if (is24Hour) "HH:mm" else "h:mm"
        val time = SimpleDateFormat(pattern, Locale.US).format(now.time)
        val period = if (is24Hour) {
            ""
        } else {
            val suffix = if (now.get(Calendar.AM_PM) == Calendar.AM) {
                getString(R.string.clock_period_am)
            } else {
                getString(R.string.clock_period_pm)
            }
            " $suffix"
        }
        val date = formatArabicDate(now.time)
        val style = ClockView.Style.fromIndex(settingsRepository.current().clockTheme)
        val hour = now.get(Calendar.HOUR_OF_DAY)
        val minute = now.get(Calendar.MINUTE)
        val second = now.get(Calendar.SECOND)
        listOf(binding.dockedClock, binding.idleClock).forEach { clock ->
            clock.setStyle(style)
            clock.setTime(hour, minute, second, "$time$period", date)
        }
    }

    private fun formatArabicDate(date: Date): String {
        val formatted = SimpleDateFormat("EEEE، d MMMM yyyy", Locale("ar", "SA")).format(date)
        return buildString(formatted.length) {
            formatted.forEach { ch ->
                when (ch) {
                    in '\u0660'..'\u0669' -> append('0' + (ch - '\u0660'))
                    in '\u06F0'..'\u06F9' -> append('0' + (ch - '\u06F0'))
                    else -> append(ch)
                }
            }
        }
    }

    private fun handlePermissionPrimary() {
        when {
            !latestSnapshot.demoEnabled &&
                latestSnapshot.gpsState == GpsState.PERMISSION_REQUIRED -> {
                if (canRequestLocationPermission()) {
                    requestLocationPermissions()
                } else {
                    openAppSettings()
                }
            }

            !latestSnapshot.demoEnabled && latestSnapshot.gpsState == GpsState.DISABLED -> {
                runCatching {
                    startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                }
            }
        }
    }

    private fun canRequestLocationPermission(): Boolean {
        if (hasFineLocationPermission()) return true
        val asked = uiPrefs().getBoolean(KEY_ASKED_LOCATION, false)
        return !asked || shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    private fun requestLocationPermissions() {
        uiPrefs().edit().putBoolean(KEY_ASKED_LOCATION, true).apply()
        permissionLauncher.launch(locationPermissionsToRequest())
    }

    private fun openAppSettings() {
        runCatching {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName")
                )
            )
        }
    }

    private fun locationPermissionsToRequest(): Array<String> {
        val permissions = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return permissions.toTypedArray()
    }

    private fun hasFineLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun uiPrefs() = getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE)

    companion object {
        private const val CLOCK_TICK_MS = 1_000L
        private const val MOVING_SPEED_KMH = 5f
        private const val UI_PREFS_NAME = "akeed_speed_ui"
        private const val KEY_ASKED_LOCATION = "asked_location"
        private const val KEY_PANEL_OPEN = "panel_open"
        private const val IDLE_DRIFT_DP = 6f
        private const val IDLE_DRIFT_SCALE = 0.02f
        private const val IDLE_DRIFT_DURATION_MS = 6_000L
        private const val SETTINGS_TWO_COLUMN_MIN_WIDTH_DP = 600
        private const val SETTINGS_TWO_COLUMN_MAX_FONT_SCALE = 1.3f
        private const val SETTINGS_COLUMN_HORIZONTAL_GAP_DP = 16
        private const val SETTINGS_COLUMN_VERTICAL_GAP_DP = 12
        private var startedActivities = 0
    }
}
