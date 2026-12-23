package com.example.callmonitor.util

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

object PhoneNumberFormatter {

    /**
     * Normalizes a phone number by trimming whitespace and removing common formatting
     * characters while keeping a leading '+' and digits.
     */
    fun normalize(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""

        val hasLeadingPlus = trimmed.startsWith("+")
        val digitsOnly = buildString {
            for (ch in trimmed) {
                if (ch.isDigit()) append(ch)
            }
        }
        return when {
            digitsOnly.isEmpty() -> trimmed
            hasLeadingPlus -> "+$digitsOnly"
            else -> digitsOnly
        }
    }

    /**
     * Returns a URL-safe encoded representation of the phone number.
     */
    fun encodeForUrl(number: String): String {
        return URLEncoder.encode(number, StandardCharsets.UTF_8.name())
    }
}
