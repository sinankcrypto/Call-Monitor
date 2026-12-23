package com.example.callmonitor.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import com.example.callmonitor.MainActivity
import com.example.callmonitor.R
import com.example.callmonitor.data.ApiConfig
import com.example.callmonitor.data.CallHistoryEntry
import com.example.callmonitor.data.CallMonitorPreferences
import com.example.callmonitor.data.CallerApiClient
import com.example.callmonitor.data.CallerDetail
import com.example.callmonitor.data.CallerLookupResult
import com.example.callmonitor.data.CallerProfile
import com.example.callmonitor.data.HistoryStatus
import com.example.callmonitor.data.PopupPosition
import com.example.callmonitor.databinding.OverlayCallerPopupBinding
import com.example.callmonitor.util.PermissionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Manages the caller-lookup API call and displays the floating popup overlay
 * (or falls back to a heads-up notification when overlay permission is missing).
 */
class CallerOverlayService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var preferences: CallMonitorPreferences
    private lateinit var apiClient: CallerApiClient
    private lateinit var windowManager: WindowManager
    private lateinit var notificationManager: NotificationManager

    private var overlayBinding: OverlayCallerPopupBinding? = null
    private var overlayLayoutParams: WindowManager.LayoutParams? = null
    private var activeLookupJob: Job? = null

    private var telephonyCallback: Any? = null
    @Suppress("DEPRECATION")
    private var legacyPhoneStateListener: PhoneStateListener? = null
    private var observedActiveCallState = false

    private val autoDismissRunnable = Runnable {
        dismissAndStop()
    }

    override fun onCreate() {
        super.onCreate()
        preferences = CallMonitorPreferences(applicationContext)
        apiClient = CallerApiClient()
        windowManager = getSystemService(WindowManager::class.java)
        notificationManager = getSystemService(NotificationManager::class.java)
        ensureNotificationChannels()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_LOOKUP
        if (action == ACTION_DISMISS) {
            dismissAndStop()
            return START_NOT_STICKY
        }

        val config = preferences.getConfig()
        val phoneNumber = intent?.getStringExtra(EXTRA_PHONE_NUMBER).orEmpty()
        val fromCallScreening = intent?.getBooleanExtra(EXTRA_FROM_CALL_SCREENING, false) ?: false

        promoteToForeground(
            title = getString(R.string.notification_service_title),
            text = if (phoneNumber.isNotBlank()) phoneNumber else getString(R.string.status_checking_database)
        )

        when (action) {
            ACTION_SIMULATE_KNOWN -> {
                val sampleNumber = phoneNumber.ifBlank { "+15551234567" }
                val sampleProfile = CallerProfile(
                    name = "Alex Rivera",
                    subtitle = "Enterprise Customer · Acme Corp",
                    phoneNumber = sampleNumber,
                    email = "alex.rivera@acmecorp.example",
                    notes = "Account renewal due next week. Prefers morning callbacks.",
                    details = listOf(
                        CallerDetail("Account ID", "ACM-4092"),
                        CallerDetail("Plan", "Pro Annual"),
                        CallerDetail("City", "Austin, TX")
                    )
                )
                presentResult(
                    result = CallerLookupResult.Known(sampleNumber, sampleProfile),
                    config = config,
                    recordHistory = false,
                    watchCallState = false
                )
            }

            ACTION_SIMULATE_NEW -> {
                val sampleNumber = phoneNumber.ifBlank { "+15559876543" }
                presentResult(
                    result = CallerLookupResult.New(sampleNumber),
                    config = config,
                    recordHistory = false,
                    watchCallState = false
                )
            }

            else -> {
                startRealLookup(
                    phoneNumber = phoneNumber,
                    config = config,
                    watchCallState = fromCallScreening
                )
            }
        }

        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int) {
        dismissAndStop()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        dismissAndStop()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(autoDismissRunnable)
        unregisterCallStateMonitor()
        removeOverlayView()
        activeLookupJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startRealLookup(
        phoneNumber: String,
        config: ApiConfig,
        watchCallState: Boolean
    ) {
        activeLookupJob?.cancel()

        if (watchCallState && config.autoDismissOnCallEnd) {
            registerCallStateMonitor()
        }

        if (PermissionHelper.canDrawOverlays(this)) {
            val binding = ensureOverlayView(config.popupPosition)
            renderLoading(binding, phoneNumber)
        }

        scheduleAutoDismiss(config.popupDurationSeconds)

        activeLookupJob = serviceScope.launch {
            val result = apiClient.lookupCaller(config, phoneNumber)
            presentResult(
                result = result,
                config = config,
                recordHistory = true,
                watchCallState = watchCallState
            )
        }
    }

    private fun presentResult(
        result: CallerLookupResult,
        config: ApiConfig,
        recordHistory: Boolean,
        watchCallState: Boolean
    ) {
        if (recordHistory) {
            saveHistory(result)
            notifyHistoryUpdated()
        }

        if (watchCallState && config.autoDismissOnCallEnd) {
            registerCallStateMonitor()
        }

        if (PermissionHelper.canDrawOverlays(this)) {
            val binding = ensureOverlayView(config.popupPosition)
            renderResult(binding, result)
        } else {
            postFallbackNotification(result)
        }

        scheduleAutoDismiss(config.popupDurationSeconds)
    }

    private fun ensureOverlayView(position: PopupPosition): OverlayCallerPopupBinding {
        overlayBinding?.let { return it }

        val themedContext = ContextThemeWrapper(this, R.style.Theme_CallMonitor)
        val binding = OverlayCallerPopupBinding.inflate(LayoutInflater.from(themedContext))

        val verticalOffset = dpToPx(56)
        val gravity = when (position) {
            PopupPosition.TOP -> Gravity.TOP or Gravity.CENTER_HORIZONTAL
            PopupPosition.CENTER -> Gravity.CENTER
            PopupPosition.BOTTOM -> Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            this.gravity = gravity
            this.x = 0
            this.y = if (position == PopupPosition.CENTER) 0 else verticalOffset
        }

        binding.btnClosePopup.setOnClickListener {
            dismissAndStop()
        }

        installVerticalDragHandler(binding.dragArea, params, binding.root)

        runCatching {
            windowManager.addView(binding.root, params)
            overlayBinding = binding
            overlayLayoutParams = params
        }

        return binding
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun installVerticalDragHandler(
        handle: View,
        params: WindowManager.LayoutParams,
        rootView: View
    ) {
        var initialY = 0
        var initialTouchY = 0f

        handle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialY = params.y
                    initialTouchY = event.rawY
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val deltaY = (event.rawY - initialTouchY).toInt()
                    val isBottom = (params.gravity and Gravity.VERTICAL_GRAVITY_MASK) == Gravity.BOTTOM
                    params.y = if (isBottom) initialY - deltaY else initialY + deltaY
                    runCatching {
                        windowManager.updateViewLayout(rootView, params)
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun renderLoading(binding: OverlayCallerPopupBinding, phoneNumber: String) {
        val accent = ContextCompat.getColor(this, R.color.status_loading)
        val badgeBg = ContextCompat.getColor(this, R.color.status_loading_bg)

        binding.accentStrip.setBackgroundColor(accent)
        binding.tvStatusBadge.text = getString(R.string.badge_checking)
        binding.tvStatusBadge.setTextColor(accent)
        binding.tvStatusBadge.background?.mutate()?.setTint(badgeBg)

        binding.progressLookup.isVisible = true
        binding.tvCallerTitle.text = getString(R.string.status_checking_database)
        binding.tvPhoneNumber.text = phoneNumber
        binding.tvSubtitle.isVisible = false
        binding.tvMessage.isVisible = false
        binding.tvEmail.isVisible = false
        binding.tvNotes.isVisible = false
        binding.detailsContainer.isVisible = false
        binding.detailsContainer.removeAllViews()
    }

    private fun renderResult(binding: OverlayCallerPopupBinding, result: CallerLookupResult) {
        binding.progressLookup.isVisible = false
        binding.detailsContainer.removeAllViews()

        when (result) {
            is CallerLookupResult.Known -> {
                val accent = ContextCompat.getColor(this, R.color.status_known)
                val badgeBg = ContextCompat.getColor(this, R.color.status_known_bg)
                val profile = result.profile

                binding.accentStrip.setBackgroundColor(accent)
                binding.tvStatusBadge.text = getString(R.string.badge_existing)
                binding.tvStatusBadge.setTextColor(accent)
                binding.tvStatusBadge.background?.mutate()?.setTint(badgeBg)

                binding.tvCallerTitle.text = profile.name
                binding.tvPhoneNumber.text = profile.phoneNumber ?: result.phoneNumber

                binding.tvSubtitle.text = profile.subtitle
                binding.tvSubtitle.isVisible = !profile.subtitle.isNullOrBlank()

                binding.tvMessage.isVisible = false

                binding.tvEmail.text = profile.email?.let { getString(R.string.popup_email_format, it) }
                binding.tvEmail.isVisible = !profile.email.isNullOrBlank()

                binding.tvNotes.text = profile.notes
                binding.tvNotes.isVisible = !profile.notes.isNullOrBlank()

                if (profile.details.isNotEmpty()) {
                    binding.detailsContainer.isVisible = true
                    profile.details.forEach { detail ->
                        binding.detailsContainer.addView(createDetailRow(detail))
                    }
                } else {
                    binding.detailsContainer.isVisible = false
                }
            }

            is CallerLookupResult.New -> {
                val accent = ContextCompat.getColor(this, R.color.status_new)
                val badgeBg = ContextCompat.getColor(this, R.color.status_new_bg)

                binding.accentStrip.setBackgroundColor(accent)
                binding.tvStatusBadge.text = getString(R.string.badge_new)
                binding.tvStatusBadge.setTextColor(accent)
                binding.tvStatusBadge.background?.mutate()?.setTint(badgeBg)

                binding.tvCallerTitle.text = getString(R.string.popup_new_caller_title)
                binding.tvPhoneNumber.text = result.phoneNumber
                binding.tvSubtitle.isVisible = false
                binding.tvMessage.text = getString(R.string.popup_new_caller_message)
                binding.tvMessage.isVisible = true
                binding.tvEmail.isVisible = false
                binding.tvNotes.isVisible = false
                binding.detailsContainer.isVisible = false
            }

            is CallerLookupResult.Error -> {
                val accent = ContextCompat.getColor(this, R.color.status_error)
                val badgeBg = ContextCompat.getColor(this, R.color.status_error_bg)

                binding.accentStrip.setBackgroundColor(accent)
                binding.tvStatusBadge.text = getString(R.string.badge_error)
                binding.tvStatusBadge.setTextColor(accent)
                binding.tvStatusBadge.background?.mutate()?.setTint(badgeBg)

                binding.tvCallerTitle.text = getString(R.string.popup_error_title)
                binding.tvPhoneNumber.text = result.phoneNumber
                binding.tvSubtitle.isVisible = false
                binding.tvMessage.text = result.message
                binding.tvMessage.isVisible = true
                binding.tvEmail.isVisible = false
                binding.tvNotes.isVisible = false
                binding.detailsContainer.isVisible = false
            }
        }
    }

    private fun createDetailRow(detail: CallerDetail): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dpToPx(4)
            }
        }

        val labelView = TextView(this).apply {
            text = "${detail.label}:"
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.popup_text_secondary))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dpToPx(6)
            }
        }

        val valueView = TextView(this).apply {
            text = detail.value
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.popup_text_primary))
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        }

        row.addView(labelView)
        row.addView(valueView)
        return row
    }

    private fun removeOverlayView() {
        val root = overlayBinding?.root ?: return
        runCatching {
            windowManager.removeView(root)
        }
        overlayBinding = null
        overlayLayoutParams = null
    }

    private fun saveHistory(result: CallerLookupResult) {
        val entry = when (result) {
            is CallerLookupResult.Known -> CallHistoryEntry(
                phoneNumber = result.phoneNumber,
                status = HistoryStatus.KNOWN,
                displayName = result.profile.name,
                subtitle = result.profile.subtitle ?: result.profile.email
            )

            is CallerLookupResult.New -> CallHistoryEntry(
                phoneNumber = result.phoneNumber,
                status = HistoryStatus.NEW,
                displayName = getString(R.string.popup_new_caller_title),
                subtitle = getString(R.string.popup_new_caller_message)
            )

            is CallerLookupResult.Error -> CallHistoryEntry(
                phoneNumber = result.phoneNumber,
                status = HistoryStatus.ERROR,
                displayName = getString(R.string.popup_error_title),
                subtitle = result.message
            )
        }
        preferences.addHistoryEntry(entry)
    }

    private fun notifyHistoryUpdated() {
        val intent = Intent(ACTION_HISTORY_UPDATED).setPackage(packageName)
        sendBroadcast(intent)
    }

    private fun registerCallStateMonitor() {
        if (!PermissionHelper.hasReadPhoneStatePermission(this)) return
        if (telephonyCallback != null || legacyPhoneStateListener != null) return

        val telephonyManager = getSystemService(TelephonyManager::class.java) ?: return
        observedActiveCallState = false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val callback = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                override fun onCallStateChanged(state: Int) {
                    handleCallStateChange(state)
                }
            }
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.READ_PHONE_STATE
                ) == PackageManager.PERMISSION_GRANTED
            ) {
                runCatching {
                    telephonyManager.registerTelephonyCallback(mainExecutor, callback)
                    telephonyCallback = callback
                }
            }
        } else {
            @Suppress("DEPRECATION")
            val listener = object : PhoneStateListener() {
                @Deprecated("Deprecated in Java")
                override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                    handleCallStateChange(state)
                }
            }
            @Suppress("DEPRECATION")
            runCatching {
                telephonyManager.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
                legacyPhoneStateListener = listener
            }
        }
    }

    private fun handleCallStateChange(state: Int) {
        when (state) {
            TelephonyManager.CALL_STATE_RINGING,
            TelephonyManager.CALL_STATE_OFFHOOK -> {
                observedActiveCallState = true
            }

            TelephonyManager.CALL_STATE_IDLE -> {
                if (observedActiveCallState) {
                    mainHandler.removeCallbacks(autoDismissRunnable)
                    mainHandler.postDelayed(autoDismissRunnable, CALL_END_DISMISS_DELAY_MS)
                }
            }
        }
    }

    private fun unregisterCallStateMonitor() {
        val telephonyManager = getSystemService(TelephonyManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val callback = telephonyCallback as? TelephonyCallback
            if (callback != null) {
                runCatching { telephonyManager.unregisterTelephonyCallback(callback) }
                telephonyCallback = null
            }
        } else {
            @Suppress("DEPRECATION")
            val listener = legacyPhoneStateListener
            if (listener != null) {
                @Suppress("DEPRECATION")
                runCatching { telephonyManager.listen(listener, PhoneStateListener.LISTEN_NONE) }
                legacyPhoneStateListener = null
            }
        }
    }

    private fun scheduleAutoDismiss(durationSeconds: Int) {
        mainHandler.removeCallbacks(autoDismissRunnable)
        val clampedMs = durationSeconds.coerceIn(10, 180) * 1000L
        mainHandler.postDelayed(autoDismissRunnable, clampedMs)
    }

    private fun dismissAndStop() {
        mainHandler.removeCallbacks(autoDismissRunnable)
        removeOverlayView()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun promoteToForeground(title: String, text: String) {
        val notification = buildServiceNotification(title, text)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    FOREGROUND_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
                )
            } else {
                startForeground(FOREGROUND_NOTIFICATION_ID, notification)
            }
        } catch (_: Exception) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                // Swallow ForegroundServiceStartNotAllowedException so caller fallback notification can still fire.
            }
        }
    }

    private fun buildServiceNotification(title: String, text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val dismissIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, CallerOverlayService::class.java).setAction(ACTION_DISMISS),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_call_monitor)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.action_dismiss), dismissIntent)
            .build()
    }

    private fun postFallbackNotification(result: CallerLookupResult) {
        if (!PermissionHelper.hasNotificationPermission(this)) return

        val (title, body) = when (result) {
            is CallerLookupResult.Known -> {
                val subtitle = result.profile.subtitle?.let { " · $it" }.orEmpty()
                "${result.profile.name}$subtitle" to listOfNotNull(
                    result.phoneNumber,
                    result.profile.email,
                    result.profile.notes
                ).joinToString(" • ")
            }

            is CallerLookupResult.New -> {
                getString(R.string.popup_new_caller_title) to
                    "${result.phoneNumber} — ${getString(R.string.popup_new_caller_message)}"
            }

            is CallerLookupResult.Error -> {
                getString(R.string.popup_error_title) to
                    "${result.phoneNumber} — ${result.message}"
            }
        }

        val openIntent = PendingIntent.getActivity(
            this,
            2,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_call_monitor)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()

        notificationManager.notify(ALERT_NOTIFICATION_ID, notification)
    }

    private fun ensureNotificationChannels() {
        val serviceChannel = NotificationChannel(
            CHANNEL_SERVICE,
            getString(R.string.channel_service_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.channel_service_description)
            setShowBadge(false)
        }

        val alertChannel = NotificationChannel(
            CHANNEL_ALERTS,
            getString(R.string.channel_alerts_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = getString(R.string.channel_alerts_description)
        }

        notificationManager.createNotificationChannel(serviceChannel)
        notificationManager.createNotificationChannel(alertChannel)
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    companion object {
        const val ACTION_LOOKUP = "com.example.callmonitor.ACTION_LOOKUP"
        const val ACTION_SIMULATE_KNOWN = "com.example.callmonitor.ACTION_SIMULATE_KNOWN"
        const val ACTION_SIMULATE_NEW = "com.example.callmonitor.ACTION_SIMULATE_NEW"
        const val ACTION_DISMISS = "com.example.callmonitor.ACTION_DISMISS"
        const val ACTION_HISTORY_UPDATED = "com.example.callmonitor.ACTION_HISTORY_UPDATED"

        const val EXTRA_PHONE_NUMBER = "extra_phone_number"
        const val EXTRA_FROM_CALL_SCREENING = "extra_from_call_screening"

        private const val CHANNEL_SERVICE = "caller_monitor_service"
        private const val CHANNEL_ALERTS = "caller_monitor_alerts"
        private const val FOREGROUND_NOTIFICATION_ID = 1001
        private const val ALERT_NOTIFICATION_ID = 1002
        private const val CALL_END_DISMISS_DELAY_MS = 1500L

        fun startLookup(
            context: Context,
            phoneNumber: String,
            fromCallScreening: Boolean
        ) {
            val intent = Intent(context, CallerOverlayService::class.java).apply {
                action = ACTION_LOOKUP
                putExtra(EXTRA_PHONE_NUMBER, phoneNumber)
                putExtra(EXTRA_FROM_CALL_SCREENING, fromCallScreening)
            }
            startSafely(context, intent)
        }

        fun startSimulation(context: Context, phoneNumber: String, known: Boolean) {
            val intent = Intent(context, CallerOverlayService::class.java).apply {
                action = if (known) ACTION_SIMULATE_KNOWN else ACTION_SIMULATE_NEW
                putExtra(EXTRA_PHONE_NUMBER, phoneNumber)
            }
            startSafely(context, intent)
        }

        private fun startSafely(context: Context, intent: Intent) {
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    e is ForegroundServiceStartNotAllowedException
                ) {
                    // Best-effort fallback if OS blocks FGS launch from background
                    runCatching { context.startService(intent) }
                } else {
                    runCatching { context.startService(intent) }
                }
            }
        }
    }
}
