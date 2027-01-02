package dev.sysmoon.harbour.core

import org.junit.Assert.assertEquals
import org.junit.Test

class AddressesTest {
    @Test fun `an address is made whole, however it was typed`() {
        assertEquals("http://192.168.1.10:8096", address(" 192.168.1.10:8096/ "))
        assertEquals("http://silo.local", address("silo.local"))
        assertEquals("https://silo.example/tv", address("https://silo.example/tv/"))
        assertEquals("HTTP://silo.local", address("HTTP://silo.local"))
        assertEquals("", address("  "))
    }
}
