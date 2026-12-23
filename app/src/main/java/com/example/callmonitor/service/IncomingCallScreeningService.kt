package com.example.callmonitor.service

import android.telecom.Call
import android.telecom.CallScreeningService
import com.example.callmonitor.data.CallMonitorPreferences
import com.example.callmonitor.util.PhoneNumberFormatter

/**
 * Intercepts incoming call metadata, immediately allows the call to ring normally,
 * and triggers [CallerOverlayService] to query the configured API endpoint and show
 * the caller popup.
 */
class IncomingCallScreeningService : CallScreeningService() {

    override fun onScreenCall(callDetails: Call.Details) {
        // Always allow the call immediately so Android never delays ringing or tears down the service.
        val allowResponse = CallResponse.Builder()
            .setDisallowCall(false)
            .setRejectCall(false)
            .setSkipCallLog(false)
            .setSkipNotification(false)
            .build()
        respondToCall(callDetails, allowResponse)

        if (callDetails.callDirection != Call.Details.DIRECTION_INCOMING) {
            return
        }

        val prefs = CallMonitorPreferences(applicationContext)
        val config = prefs.getConfig()
        if (!config.isScreeningEnabled) {
            return
        }

        val rawNumber = callDetails.handle?.schemeSpecificPart.orEmpty()
        val normalizedNumber = PhoneNumberFormatter.normalize(rawNumber)
        if (normalizedNumber.isEmpty()) {
            return
        }

        CallerOverlayService.startLookup(
            context = applicationContext,
            phoneNumber = normalizedNumber,
            fromCallScreening = true
        )
    }
}
