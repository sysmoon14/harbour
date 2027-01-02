package dev.sysmoon.harbour.tv.data

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class SkyLineupTest {
    @get:Rule val dir = TemporaryFolder()
    private var there = true
    private var asked = 0
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        asked++
        if (!there) throw IOException("offline")
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body("""{"services":[{"c":"101","sg":"3","t":"BBC One HD","sid":"2002"}]}""".toResponseBody()).build()
    }.build()
    private val sky get() = SkyLineup(http, dir.root)
    private val copy get() = dir.root.resolve("sky_lineup_v3_45.json")

    @Test fun aCopyThatCantBeReadIsntThere() {
        for (bad in listOf("""[{"number":101,"title":"BBC""", "", "[]")) {
            copy.writeText(bad); there = true
            assertEquals(bad, listOf(101), sky.channels(45).map { it.number })
            there = false
            assertEquals("and there's a good one again", listOf(101), sky.channels(45).map { it.number })
            copy.writeText(bad); assertThrows(IllegalStateException::class.java) { sky.channels(45) }
        }
        assertEquals("nothing half written is left behind", listOf(copy.name), dir.root.list()!!.toList())
    }

    @Test fun aDayOldIsBetterThanNothing() {
        sky.channels(45); val once = asked
        sky.channels(45); assertEquals("It's fresh", once, asked)
        copy.setLastModified(System.currentTimeMillis() - 2 * 86_400_000L); there = false
        assertEquals(listOf(101), sky.channels(45).map { it.number })
    }
}
