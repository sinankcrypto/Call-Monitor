package com.example.callmonitor.data

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive

/**
 * Parses flexible JSON responses from arbitrary caller-lookup API endpoints into
 * [CallerLookupResult.Known], [CallerLookupResult.New], or [CallerLookupResult.Error].
 */
object CallerLookupParser {

    private val WRAPPER_KEYS = listOf(
        "data", "user", "caller", "contact", "customer", "result", "profile", "record"
    )

    private val EXISTS_KEYS = listOf(
        "exists", "found", "isExisting", "is_existing", "matched", "isKnown", "is_known"
    )

    private val NAME_KEYS = listOf(
        "name", "fullName", "full_name", "displayName", "display_name",
        "customerName", "customer_name", "userName", "user_name", "username"
    )

    private val FIRST_NAME_KEYS = listOf("firstName", "first_name", "givenName", "given_name")
    private val LAST_NAME_KEYS = listOf("lastName", "last_name", "familyName", "family_name")

    private val SUBTITLE_KEYS = listOf(
        "company", "organization", "org", "role", "title", "jobTitle", "job_title",
        "type", "category", "label", "tier", "plan", "department"
    )

    private val EMAIL_KEYS = listOf("email", "emailAddress", "email_address")
    private val PHONE_KEYS = listOf("phone", "phoneNumber", "phone_number", "number", "mobile")
    private val NOTES_KEYS = listOf("notes", "note", "description", "comment", "comments", "bio", "remarks")

    private val IGNORED_META_KEYS = setOf(
        "exists", "found", "isexisting", "is_existing", "matched", "isknown", "is_known",
        "success", "ok", "status", "statuscode", "status_code", "code", "message", "msg", "error"
    )

    private const val MAX_EXTRA_DETAILS = 6

    fun parseResponse(
        phoneNumber: String,
        statusCode: Int,
        body: String?
    ): CallerLookupResult {
        if (statusCode == 404) {
            return CallerLookupResult.New(phoneNumber)
        }

        if (statusCode !in 200..299) {
            val message = extractErrorMessage(body) ?: "Server returned HTTP $statusCode"
            return CallerLookupResult.Error(phoneNumber, message, statusCode)
        }

        val trimmed = body?.trim().orEmpty()
        if (statusCode == 204 || trimmed.isEmpty()) {
            return CallerLookupResult.New(phoneNumber)
        }

        val root = try {
            JsonParser.parseString(trimmed)
        } catch (e: Exception) {
            return CallerLookupResult.Error(
                phoneNumber = phoneNumber,
                message = "Invalid JSON response",
                statusCode = statusCode
            )
        }

        return parseElement(phoneNumber, root)
    }

    private fun parseElement(phoneNumber: String, element: JsonElement): CallerLookupResult {
        if (element.isJsonNull) return CallerLookupResult.New(phoneNumber)

        if (element.isJsonPrimitive) {
            val primitive = element.asJsonPrimitive
            return when {
                primitive.isBoolean && !primitive.asBoolean -> CallerLookupResult.New(phoneNumber)
                primitive.isString && isEmptyOrNotFoundString(primitive.asString) -> {
                    CallerLookupResult.New(phoneNumber)
                }
                primitive.isString -> CallerLookupResult.Known(
                    phoneNumber = phoneNumber,
                    profile = CallerProfile(name = primitive.asString.trim(), phoneNumber = phoneNumber)
                )
                else -> CallerLookupResult.New(phoneNumber)
            }
        }

        if (element.isJsonArray) {
            val array = element.asJsonArray
            if (array.isEmpty) return CallerLookupResult.New(phoneNumber)
            return parseElement(phoneNumber, array[0])
        }

        val rootObject = element.asJsonObject
        if (rootObject.size() == 0) return CallerLookupResult.New(phoneNumber)

        // Check explicit boolean flags such as {"exists": false} or {"found": false}
        for (key in EXISTS_KEYS) {
            val value = findFieldCaseInsensitive(rootObject, key)
            if (value != null && value.isJsonPrimitive && value.asJsonPrimitive.isBoolean) {
                if (!value.asJsonPrimitive.asBoolean) {
                    return CallerLookupResult.New(phoneNumber)
                }
            }
        }

        // Unwrap common envelope objects like {"data": {...}} or {"user": {...}}
        val targetObject = unwrapUserObject(rootObject)
            ?: return CallerLookupResult.New(phoneNumber)

        if (targetObject.size() == 0) return CallerLookupResult.New(phoneNumber)

        // Check explicit boolean flags on the inner object too
        for (key in EXISTS_KEYS) {
            val value = findFieldCaseInsensitive(targetObject, key)
            if (value != null && value.isJsonPrimitive && value.asJsonPrimitive.isBoolean) {
                if (!value.asJsonPrimitive.asBoolean) {
                    return CallerLookupResult.New(phoneNumber)
                }
            }
        }

        val usedKeys = mutableSetOf<String>()

        val name = extractFirstString(targetObject, NAME_KEYS, usedKeys)
            ?: extractCombinedName(targetObject, usedKeys)
        val subtitle = extractFirstString(targetObject, SUBTITLE_KEYS, usedKeys)
        val email = extractFirstString(targetObject, EMAIL_KEYS, usedKeys)
        val responsePhone = extractFirstString(targetObject, PHONE_KEYS, usedKeys)
        val notes = extractFirstString(targetObject, NOTES_KEYS, usedKeys)

        val extraDetails = collectExtraDetails(targetObject, usedKeys)

        val hasAnyProfileData = !name.isNullOrBlank() ||
            !subtitle.isNullOrBlank() ||
            !email.isNullOrBlank() ||
            !notes.isNullOrBlank() ||
            extraDetails.isNotEmpty()

        if (!hasAnyProfileData) {
            return CallerLookupResult.New(phoneNumber)
        }

        val profile = CallerProfile(
            name = name ?: "Existing Caller",
            subtitle = subtitle,
            phoneNumber = responsePhone ?: phoneNumber,
            email = email,
            notes = notes,
            details = extraDetails
        )

        return CallerLookupResult.Known(phoneNumber, profile)
    }

    private fun unwrapUserObject(root: JsonObject): JsonObject? {
        for (wrapperKey in WRAPPER_KEYS) {
            val entry = root.entrySet().firstOrNull { it.key.equals(wrapperKey, ignoreCase = true) }
                ?: continue
            val value = entry.value
            return when {
                value.isJsonNull -> null
                value.isJsonObject -> value.asJsonObject
                value.isJsonArray -> {
                    val array = value.asJsonArray
                    if (array.isEmpty) return null
                    val first = array[0]
                    if (first.isJsonObject) first.asJsonObject else return null
                }
                else -> continue
            }
        }
        return root
    }

    private fun extractFirstString(
        obj: JsonObject,
        candidates: List<String>,
        usedKeys: MutableSet<String>
    ): String? {
        for (candidate in candidates) {
            val entry = obj.entrySet().firstOrNull { it.key.equals(candidate, ignoreCase = true) }
                ?: continue
            val str = primitiveToCleanString(entry.value) ?: continue
            usedKeys.add(entry.key.lowercase())
            return str
        }
        return null
    }

    private fun extractCombinedName(obj: JsonObject, usedKeys: MutableSet<String>): String? {
        val first = extractFirstString(obj, FIRST_NAME_KEYS, usedKeys)
        val last = extractFirstString(obj, LAST_NAME_KEYS, usedKeys)
        return listOfNotNull(first, last)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .takeIf { it.isNotBlank() }
    }

    private fun collectExtraDetails(
        obj: JsonObject,
        usedKeys: Set<String>
    ): List<CallerDetail> {
        val details = mutableListOf<CallerDetail>()
        for ((key, value) in obj.entrySet()) {
            if (details.size >= MAX_EXTRA_DETAILS) break
            val lower = key.lowercase()
            if (lower in usedKeys || lower in IGNORED_META_KEYS) continue

            val displayValue = when {
                value.isJsonNull -> null
                value.isJsonPrimitive -> primitiveToCleanString(value)
                value.isJsonArray -> {
                    value.asJsonArray
                        .mapNotNull { primitiveToCleanString(it) }
                        .takeIf { it.isNotEmpty() }
                        ?.joinToString(", ")
                }
                else -> null
            } ?: continue

            details.add(CallerDetail(label = formatLabel(key), value = displayValue))
        }
        return details
    }

    private fun findFieldCaseInsensitive(obj: JsonObject, name: String): JsonElement? {
        return obj.entrySet().firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
    }

    private fun primitiveToCleanString(element: JsonElement): String? {
        if (!element.isJsonPrimitive) return null
        val p: JsonPrimitive = element.asJsonPrimitive
        return when {
            p.isString -> p.asString.trim().takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
            p.isBoolean -> p.asBoolean.toString()
            p.isNumber -> p.asString
            else -> null
        }
    }

    private fun extractErrorMessage(body: String?): String? {
        val trimmed = body?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return try {
            val element = JsonParser.parseString(trimmed)
            if (element.isJsonObject) {
                val obj = element.asJsonObject
                findFieldCaseInsensitive(obj, "message")?.let { primitiveToCleanString(it) }
                    ?: findFieldCaseInsensitive(obj, "error")?.let { primitiveToCleanString(it) }
            } else null
        } catch (_: Exception) {
            null
        }
    }

    private fun isEmptyOrNotFoundString(value: String): Boolean {
        val lower = value.trim().lowercase()
        return lower.isEmpty() || lower == "null" || lower == "not found" || lower == "none"
    }

    private fun formatLabel(rawKey: String): String {
        val spaced = rawKey
            .replace('_', ' ')
            .replace('-', ' ')
            .replace(Regex("([a-z])([A-Z])"), "$1 $2")
            .trim()
        return spaced.split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
            .joinToString(" ") { word ->
                word.replaceFirstChar { it.uppercaseChar() }
            }
    }
}
