package com.example.callmonitor.data

import com.example.callmonitor.BuildConfig

enum class HttpMethod {
    GET,
    POST
}

enum class PopupPosition {
    TOP,
    CENTER,
    BOTTOM
}

data class ApiConfig(
    val endpointUrl: String = incomingCallEndpoint(),
    val method: HttpMethod = HttpMethod.POST,
    val authHeaderName: String = AUTH_HEADER_NAME,
    val authHeaderValue: String = "",
    val isScreeningEnabled: Boolean = true,
    val autoDismissOnCallEnd: Boolean = true,
    val popupDurationSeconds: Int = 60,
    val popupPosition: PopupPosition = PopupPosition.TOP
) {
    val isConfigured: Boolean
        get() = endpointUrl.trim().let {
            it.startsWith("https://", ignoreCase = true) ||
                it.startsWith("http://", ignoreCase = true)
        }

    companion object {
        const val AUTH_HEADER_NAME = "Authorization"
        const val INCOMING_CALL_PATH = "api/calls/incoming/"
        private const val TOKEN_PREFIX = "Token "

        fun incomingCallEndpoint(baseUrl: String = BuildConfig.API_BASE_URL): String {
            return "${baseUrl.trim().trimEnd('/')}/$INCOMING_CALL_PATH"
        }

        fun formatAuthHeaderValue(rawToken: String): String {
            val trimmed = rawToken.trim()
            if (trimmed.isEmpty()) return ""
            return if (trimmed.startsWith(TOKEN_PREFIX, ignoreCase = true)) {
                val key = trimmed.substring(TOKEN_PREFIX.length).trim()
                if (key.isEmpty()) "" else "$TOKEN_PREFIX$key"
            } else {
                "$TOKEN_PREFIX$trimmed"
            }
        }

        fun stripTokenPrefix(authHeaderValue: String): String {
            val trimmed = authHeaderValue.trim()
            return if (trimmed.startsWith(TOKEN_PREFIX, ignoreCase = true)) {
                trimmed.substring(TOKEN_PREFIX.length).trim()
            } else {
                trimmed
            }
        }
    }
}
