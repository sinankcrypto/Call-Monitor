package com.example.callmonitor.data

import com.example.callmonitor.util.PhoneNumberFormatter
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

class CallerApiClient(
    private val client: OkHttpClient = defaultClient()
) {

    suspend fun lookupCaller(
        config: ApiConfig,
        rawPhoneNumber: String
    ): CallerLookupResult = withContext(Dispatchers.IO) {
        val normalized = PhoneNumberFormatter.normalize(rawPhoneNumber)
        if (normalized.isEmpty()) {
            return@withContext CallerLookupResult.Error(
                phoneNumber = rawPhoneNumber,
                message = "No caller phone number provided"
            )
        }

        if (!config.isConfigured) {
            return@withContext CallerLookupResult.Error(
                phoneNumber = normalized,
                message = "API endpoint URL is not configured"
            )
        }

        val request = try {
            buildRequest(config, normalized)
        } catch (e: IllegalArgumentException) {
            return@withContext CallerLookupResult.Error(
                phoneNumber = normalized,
                message = e.message ?: "Invalid API endpoint URL"
            )
        }

        try {
            client.newCall(request).execute().use { response ->
                val body = response.body.string()
                CallerLookupParser.parseResponse(
                    phoneNumber = normalized,
                    statusCode = response.code,
                    body = body
                )
            }
        } catch (_: SocketTimeoutException) {
            CallerLookupResult.Error(normalized, "API request timed out")
        } catch (_: UnknownHostException) {
            CallerLookupResult.Error(normalized, "Cannot reach server host")
        } catch (e: IOException) {
            CallerLookupResult.Error(normalized, e.message ?: "Network error")
        } catch (e: Exception) {
            CallerLookupResult.Error(normalized, e.message ?: "Unexpected error")
        }
    }

    internal fun buildRequest(config: ApiConfig, normalizedNumber: String): Request {
        val rawUrl = config.endpointUrl.trim()
        val hasPlaceholder = rawUrl.contains("{number}", ignoreCase = true) ||
            rawUrl.contains("{phone}", ignoreCase = true)

        val encodedNumber = PhoneNumberFormatter.encodeForUrl(normalizedNumber)
        val resolvedUrlString = if (hasPlaceholder) {
            rawUrl
                .replace("{number}", encodedNumber, ignoreCase = true)
                .replace("{phone}", encodedNumber, ignoreCase = true)
        } else {
            rawUrl
        }

        val parsedUrl = resolvedUrlString.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid endpoint URL")

        val finalUrl = if (!hasPlaceholder && config.method == HttpMethod.GET &&
            parsedUrl.queryParameter("number") == null &&
            parsedUrl.queryParameter("phone") == null
        ) {
            parsedUrl.newBuilder()
                .addQueryParameter("number", normalizedNumber)
                .build()
        } else {
            parsedUrl
        }

        val builder = Request.Builder()
            .url(finalUrl)
            .header("Accept", "application/json")

        val headerName = config.authHeaderName.trim()
        val headerValue = config.authHeaderValue.trim()
        if (headerName.isNotEmpty() && headerValue.isNotEmpty()) {
            builder.header(headerName, headerValue)
        }

        if (config.method == HttpMethod.POST) {
            val payload = JsonObject().apply {
                addProperty("number", normalizedNumber)
                addProperty("phone", normalizedNumber)
            }
            builder.post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
        } else {
            builder.get()
        }

        return builder.build()
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(6, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .build()
    }
}
