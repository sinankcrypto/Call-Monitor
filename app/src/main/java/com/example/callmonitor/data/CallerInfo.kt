package com.example.callmonitor.data

data class CallerDetail(
    val label: String,
    val value: String
)

data class CallerProfile(
    val name: String,
    val subtitle: String? = null,
    val phoneNumber: String? = null,
    val email: String? = null,
    val notes: String? = null,
    val details: List<CallerDetail> = emptyList()
)

sealed class CallerLookupResult {
    abstract val phoneNumber: String

    data class Known(
        override val phoneNumber: String,
        val profile: CallerProfile
    ) : CallerLookupResult()

    data class New(
        override val phoneNumber: String
    ) : CallerLookupResult()

    data class Error(
        override val phoneNumber: String,
        val message: String,
        val statusCode: Int? = null
    ) : CallerLookupResult()
}

enum class HistoryStatus {
    KNOWN,
    NEW,
    ERROR
}

data class CallHistoryEntry(
    val phoneNumber: String,
    val status: HistoryStatus,
    val displayName: String,
    val subtitle: String? = null,
    val timestampMillis: Long = System.currentTimeMillis()
)
