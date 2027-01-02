package dev.sysmoon.harbour.tv.net

import org.junit.Assert.assertEquals
import org.junit.Test

class DescriptionTest {
    /** As long as Silo lets one be, with [end] as the last of it. */
    private fun cut(end: String) = "a ".repeat(200).take(280 - end.length) + end

    @Test fun `one that Silo has cut short ends with a whole word`() {
        assertEquals("a boat, which\u2026", SiloTv.whole(cut(" a boat, which inevi")).takeLast(14))
        assertEquals("no comma before the dots", "a boat\u2026", SiloTv.whole(cut(" a boat, whi")).takeLast(7))
        assertEquals("the sea\u2026", SiloTv.whole(cut(" by the sea ")).takeLast(8))
        assertEquals("the sea.", SiloTv.whole(cut(" by the sea.")).takeLast(8))
        assertEquals("A short one without a stop", SiloTv.whole("A short one without a stop"))
    }
}
