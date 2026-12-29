package dev.sysmoon.harbour.channels

import org.junit.Assert.assertEquals
import org.junit.Test

class SiloTest {
    @Test fun aNameStaysOnItsLine() = assertEquals("Fish 'n' Chips, TV", Silo.plain("Fish 'n' Chips,\nTV\u0000"))
    @Test fun quotesCantEndAnAttribute() = assertEquals("The 'Best' TV", Silo.plain("The \"Best\" TV"))
    @Test fun whatXmlCantHaveIsLeftOut() = assertEquals("Tom &amp; Jerry &lt;3 \uD83D\uDC31 caf\u00e9", Silo.xml("Tom & Jerry <3 \uD83D\uDC31\u0001 caf\u00e9\uD800"))
}
