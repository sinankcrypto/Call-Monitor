package com.example.callmonitor.data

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
    val endpointUrl: String = "",
    val method: HttpMethod = HttpMethod.GET,
    val authHeaderName: String = "Authorization",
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
}
