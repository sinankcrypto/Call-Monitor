package com.example.callmonitor

import com.example.callmonitor.util.PhoneNumberFormatter
import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneNumberFormatterTest {

    @Test
    fun normalize_preservesLeadingPlusAndStripsFormatting() {
        assertEquals("+15551234567", PhoneNumberFormatter.normalize(" +1 (555) 123-4567 "))
    }

    @Test
    fun normalize_stripsDashesAndSpacesWithoutPlus() {
        assertEquals("9876543210", PhoneNumberFormatter.normalize("98765-43210"))
    }

    @Test
    fun normalize_handlesBlankInput() {
        assertEquals("", PhoneNumberFormatter.normalize("   "))
    }

    @Test
    fun encodeForUrl_encodesPlusSign() {
        assertEquals("%2B15551234567", PhoneNumberFormatter.encodeForUrl("+15551234567"))
    }
}
