package com.example.callmonitor

import com.example.callmonitor.data.CallerLookupParser
import com.example.callmonitor.data.CallerLookupResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CallerLookupParserTest {

    @Test
    fun parse404_returnsNewCaller() {
        val result = CallerLookupParser.parseResponse("+15551234567", 404, """{"message":"Not found"}""")
        assertTrue(result is CallerLookupResult.New)
        assertEquals("+15551234567", result.phoneNumber)
    }

    @Test
    fun parseEmptyBody200_returnsNewCaller() {
        val result = CallerLookupParser.parseResponse("+15551234567", 200, "   ")
        assertTrue(result is CallerLookupResult.New)
    }

    @Test
    fun parseExistsFalse_returnsNewCaller() {
        val body = """{"exists": false, "data": null}"""
        val result = CallerLookupParser.parseResponse("+15551234567", 200, body)
        assertTrue(result is CallerLookupResult.New)
    }

    @Test
    fun parseDirectUserObject_returnsKnownCallerWithDetails() {
        val body = """
            {
                "name": "Priya Nair",
                "company": "Northwind Logistics",
                "email": "priya@northwind.example",
                "notes": "VIP account",
                "account_id": "NW-882",
                "city": "Bengaluru"
            }
        """.trimIndent()

        val result = CallerLookupParser.parseResponse("+919876543210", 200, body)
        assertTrue(result is CallerLookupResult.Known)
        val profile = (result as CallerLookupResult.Known).profile
        assertEquals("Priya Nair", profile.name)
        assertEquals("Northwind Logistics", profile.subtitle)
        assertEquals("priya@northwind.example", profile.email)
        assertEquals("VIP account", profile.notes)
        assertEquals(2, profile.details.size)
        assertEquals("Account Id", profile.details[0].label)
        assertEquals("NW-882", profile.details[0].value)
    }

    @Test
    fun parseNestedDataEnvelopeWithFirstAndLastName_returnsKnownCaller() {
        val body = """
            {
                "success": true,
                "data": {
                    "first_name": "Alex",
                    "last_name": "Rivera",
                    "role": "Operations Lead"
                }
            }
        """.trimIndent()

        val result = CallerLookupParser.parseResponse("+15551234567", 200, body)
        assertTrue(result is CallerLookupResult.Known)
        val profile = (result as CallerLookupResult.Known).profile
        assertEquals("Alex Rivera", profile.name)
        assertEquals("Operations Lead", profile.subtitle)
    }

    @Test
    fun parseNestedNullData_returnsNewCaller() {
        val body = """{"success": true, "data": null}"""
        val result = CallerLookupParser.parseResponse("+15551234567", 200, body)
        assertTrue(result is CallerLookupResult.New)
    }

    @Test
    fun parseEmptyArray_returnsNewCaller() {
        val result = CallerLookupParser.parseResponse("+15551234567", 200, "[]")
        assertTrue(result is CallerLookupResult.New)
    }

    @Test
    fun parseServerError_returnsErrorResult() {
        val body = """{"error": "Database unavailable"}"""
        val result = CallerLookupParser.parseResponse("+15551234567", 503, body)
        assertTrue(result is CallerLookupResult.Error)
        val error = result as CallerLookupResult.Error
        assertEquals(503, error.statusCode)
        assertEquals("Database unavailable", error.message)
    }

    @Test
    fun parseInvalidJson_returnsErrorResult() {
        val result = CallerLookupParser.parseResponse("+15551234567", 200, "<html>error</html>")
        assertTrue(result is CallerLookupResult.Error)
    }
}
