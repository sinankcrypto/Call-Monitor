package com.example.callmonitor

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.callmonitor.data.ApiConfig
import com.example.callmonitor.data.CallMonitorPreferences
import com.example.callmonitor.data.HttpMethod
import com.example.callmonitor.data.PopupPosition
import com.example.callmonitor.databinding.ActivityMainBinding
import com.example.callmonitor.service.CallerOverlayService
import com.example.callmonitor.util.PermissionHelper
import com.example.callmonitor.util.PhoneNumberFormatter

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var preferences: CallMonitorPreferences
    private val historyAdapter = HistoryAdapter()

    private val roleLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        updatePermissionStatuses()
    }

    private val overlaySettingsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        updatePermissionStatuses()
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        updatePermissionStatuses()
    }

    private val phoneStatePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        updatePermissionStatuses()
    }

    private val historyUpdateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshHistory()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        preferences = CallMonitorPreferences(applicationContext)

        applyWindowInsets()
        setupHistoryList()
        loadConfigIntoUi()
        setupListeners()
        updatePermissionStatuses()
        refreshHistory()
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this,
            historyUpdateReceiver,
            IntentFilter(CallerOverlayService.ACTION_HISTORY_UPDATED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onResume() {
        super.onResume()
        updatePermissionStatuses()
        refreshHistory()
    }

    override fun onStop() {
        runCatching { unregisterReceiver(historyUpdateReceiver) }
        super.onStop()
    }

    private fun applyWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.main) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }
    }

    private fun setupHistoryList() {
        binding.rvHistory.layoutManager = LinearLayoutManager(this)
        binding.rvHistory.adapter = historyAdapter
    }

    private fun loadConfigIntoUi() {
        val config = preferences.getConfig()
        binding.switchScreeningEnabled.isChecked = config.isScreeningEnabled
        binding.switchAutoDismiss.isChecked = config.autoDismissOnCallEnd
        binding.etEndpointUrl.setText(config.endpointUrl)
        binding.etAuthHeaderName.setText(config.authHeaderName)
        binding.etAuthHeaderValue.setText(config.authHeaderValue)

        when (config.method) {
            HttpMethod.GET -> binding.toggleMethod.check(R.id.btnMethodGet)
            HttpMethod.POST -> binding.toggleMethod.check(R.id.btnMethodPost)
        }

        when (config.popupPosition) {
            PopupPosition.TOP -> binding.togglePosition.check(R.id.btnPosTop)
            PopupPosition.CENTER -> binding.togglePosition.check(R.id.btnPosCenter)
            PopupPosition.BOTTOM -> binding.togglePosition.check(R.id.btnPosBottom)
        }
    }

    private fun setupListeners() {
        binding.btnRequestScreeningRole.setOnClickListener {
            val intent = PermissionHelper.createCallScreeningRoleIntent(this)
            if (intent != null) {
                roleLauncher.launch(intent)
            } else {
                Toast.makeText(this, "Call screening role is unavailable on this device", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnRequestOverlay.setOnClickListener {
            overlaySettingsLauncher.launch(PermissionHelper.createOverlayPermissionIntent(this))
        }

        binding.btnRequestNotifications.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        binding.btnRequestPhoneState.setOnClickListener {
            phoneStatePermissionLauncher.launch(Manifest.permission.READ_PHONE_STATE)
        }

        binding.switchScreeningEnabled.setOnCheckedChangeListener { _, isChecked ->
            val current = preferences.getConfig()
            preferences.saveConfig(current.copy(isScreeningEnabled = isChecked))
        }

        binding.switchAutoDismiss.setOnCheckedChangeListener { _, isChecked ->
            val current = preferences.getConfig()
            preferences.saveConfig(current.copy(autoDismissOnCallEnd = isChecked))
        }

        binding.btnSaveSettings.setOnClickListener {
            saveConfigFromUi(showFeedback = true)
        }

        binding.btnTestApi.setOnClickListener {
            val rawNumber = binding.etTestNumber.text?.toString().orEmpty()
            val normalized = PhoneNumberFormatter.normalize(rawNumber)
            if (normalized.isEmpty()) {
                Toast.makeText(this, R.string.msg_enter_test_number, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            if (!saveConfigFromUi(showFeedback = false)) {
                return@setOnClickListener
            }

            warnIfOverlayMissing()
            CallerOverlayService.startLookup(
                context = applicationContext,
                phoneNumber = normalized,
                fromCallScreening = false
            )
        }

        binding.btnSimulateKnown.setOnClickListener {
            savePopupPositionPreference()
            warnIfOverlayMissing()
            val number = PhoneNumberFormatter.normalize(binding.etTestNumber.text?.toString().orEmpty())
            CallerOverlayService.startSimulation(applicationContext, number, known = true)
        }

        binding.btnSimulateNew.setOnClickListener {
            savePopupPositionPreference()
            warnIfOverlayMissing()
            val number = PhoneNumberFormatter.normalize(binding.etTestNumber.text?.toString().orEmpty())
            CallerOverlayService.startSimulation(applicationContext, number, known = false)
        }

        binding.btnClearHistory.setOnClickListener {
            preferences.clearHistory()
            refreshHistory()
        }
    }

    private fun savePopupPositionPreference() {
        val current = preferences.getConfig()
        preferences.saveConfig(current.copy(popupPosition = selectedPosition()))
    }

    private fun saveConfigFromUi(showFeedback: Boolean): Boolean {
        val endpoint = binding.etEndpointUrl.text?.toString().orEmpty().trim()
        val isValidUrl = endpoint.startsWith("https://", ignoreCase = true) ||
            endpoint.startsWith("http://", ignoreCase = true)

        if (!isValidUrl) {
            binding.tilEndpointUrl.error = getString(R.string.msg_invalid_url)
            return false
        }
        binding.tilEndpointUrl.error = null

        val current = preferences.getConfig()
        val updated = ApiConfig(
            endpointUrl = endpoint,
            method = if (binding.toggleMethod.checkedButtonId == R.id.btnMethodPost) {
                HttpMethod.POST
            } else {
                HttpMethod.GET
            },
            authHeaderName = binding.etAuthHeaderName.text?.toString().orEmpty().trim()
                .ifEmpty { "Authorization" },
            authHeaderValue = binding.etAuthHeaderValue.text?.toString().orEmpty().trim(),
            isScreeningEnabled = binding.switchScreeningEnabled.isChecked,
            autoDismissOnCallEnd = binding.switchAutoDismiss.isChecked,
            popupDurationSeconds = current.popupDurationSeconds,
            popupPosition = selectedPosition()
        )
        preferences.saveConfig(updated)

        if (showFeedback) {
            Toast.makeText(this, R.string.msg_settings_saved, Toast.LENGTH_SHORT).show()
        }
        return true
    }

    private fun selectedPosition(): PopupPosition {
        return when (binding.togglePosition.checkedButtonId) {
            R.id.btnPosCenter -> PopupPosition.CENTER
            R.id.btnPosBottom -> PopupPosition.BOTTOM
            else -> PopupPosition.TOP
        }
    }

    private fun warnIfOverlayMissing() {
        if (!PermissionHelper.canDrawOverlays(this)) {
            Toast.makeText(this, R.string.msg_overlay_fallback_hint, Toast.LENGTH_LONG).show()
        }
    }

    private fun updatePermissionStatuses() {
        val hasScreening = PermissionHelper.hasCallScreeningRole(this)
        setBadge(binding.badgeScreeningRole, hasScreening, optional = false)
        binding.btnRequestScreeningRole.isVisible = !hasScreening

        val hasOverlay = PermissionHelper.canDrawOverlays(this)
        setBadge(binding.badgeOverlay, hasOverlay, optional = false)
        binding.btnRequestOverlay.isVisible = !hasOverlay

        val hasNotifications = PermissionHelper.hasNotificationPermission(this)
        setBadge(binding.badgeNotifications, hasNotifications, optional = false)
        binding.btnRequestNotifications.isVisible = !hasNotifications

        val hasPhoneState = PermissionHelper.hasReadPhoneStatePermission(this)
        setBadge(binding.badgePhoneState, hasPhoneState, optional = true)
        binding.btnRequestPhoneState.isVisible = !hasPhoneState
    }

    private fun setBadge(badge: TextView, granted: Boolean, optional: Boolean) {
        val (textRes, textColorRes, bgColorRes) = when {
            granted -> Triple(R.string.status_granted, R.color.status_known, R.color.status_known_bg)
            optional -> Triple(R.string.status_optional, R.color.status_loading, R.color.status_loading_bg)
            else -> Triple(R.string.status_missing, R.color.status_new, R.color.status_new_bg)
        }
        badge.setText(textRes)
        badge.setTextColor(ContextCompat.getColor(this, textColorRes))
        badge.background?.mutate()?.setTint(ContextCompat.getColor(this, bgColorRes))
    }

    private fun refreshHistory() {
        val items = preferences.getHistory()
        historyAdapter.submitList(items)
        binding.tvEmptyHistory.isVisible = items.isEmpty()
        binding.rvHistory.isVisible = items.isNotEmpty()
        binding.btnClearHistory.isEnabled = items.isNotEmpty()
    }
}
