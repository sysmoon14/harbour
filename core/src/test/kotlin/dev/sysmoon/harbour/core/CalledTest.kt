package dev.sysmoon.harbour.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CalledTest {
    private fun channel(vararg said: String) = Called.Channel(said.toList())

    @Test fun `every address leads somewhere`() {
        assertEquals(channel("tvg:BBCOne.uk"), Called.of("harbour://tvg/BBCOne.uk"))
        assertEquals("Ferry's too", channel("tvg:BBCOne.uk"), Called.of("ferry://tvg/BBCOne.uk"))
        assertEquals(channel("name:BBC One"), Called.of("harbour://name/BBC%20One"))
        assertEquals(channel("name:BBC One"), Called.of("harbour://name/BBC One"))
        assertEquals(channel("name:Film4+1"), Called.of("harbour://name/Film4+1"))
        assertEquals("a name can have anything in it", channel("name:BBC One/Two"), Called.of("harbour://name/BBC%20One%2FTwo"))
        assertEquals(channel("number:101"), Called.of("harbour://number/101"))
        assertEquals(channel("id:3fa2", "tvg:BBCOne.uk"), Called.of("harbour://channel/3fa2?tvg=BBCOne.uk"))
        assertEquals(channel("id:=3fa2"), Called.of("harbour://stream/3fa2"))
        assertEquals(Called.Last, Called.of("harbour://last")); assertEquals(Called.Guide, Called.of("harbour://guide/"))
        assertEquals(Called.Football(null), Called.of("ferry://sports")); assertEquals(Called.Football("740123"), Called.of("harbour://football/740123"))
    }

    @Test fun `and nothing else does`() {
        for (a in listOf("", "harbour", "https://tvg/BBCOne.uk", "harbour://", "harbour://tvg", "harbour://tvg/", "harbour://settings/wipe")) assertNull(a, Called.of(a))
    }
}
