package dev.sysmoon.harbour.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Base64

/** Against the plugin itself, when PLUGIN says where a script is that serves it. It isn't on most machines. */
class RealPluginTest {
    @Test fun `the plugin takes this TV's certificate, and what it says can be read`() {
        val how = System.getenv("PLUGIN").orEmpty()
        assumeTrue(how.isNotEmpty())
        val me = Passport.make()
        val pem = File.createTempFile("passport", ".pem").apply { writeText(me.pem) }
        val run = ProcessBuilder(how.split(' ') + listOf(pem.path, "47123")).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        try {
            val theirs = org.json.JSONObject(run.inputStream.bufferedReader().readLine()).getString("cert").lines().filter { !it.startsWith("-") }.joinToString("")
            val s = Steam(me, GamingPc("a", "PC", "127.0.0.1", cert = theirs), 47123)
            val l = s.library()
            assertEquals(listOf("over the hill", "Mario Kart World", "Brotato"), l.games.map { it.name })
            assertEquals(setOf(400L), l.hidden)
            assertEquals(l.mark, s.now().mark); assertEquals(mapOf(l.games[0].id to "Alex"), s.now().taken)
            val hero = s.picture(l.games[1].picture(Shot.HERO))
            assertTrue("${hero.size}", hero.size > 1000 && hero[0] == 0xFF.toByte())
            assertTrue(runCatching { Steam(Passport.make(), GamingPc("a", "PC", "127.0.0.1", cert = theirs), 47123).library() }.isFailure)
            assertEquals(false, Steam(Passport.make(), GamingPc("a", "PC", "127.0.0.1"), 47123).asks())
            Base64.getDecoder().decode(theirs)
        } finally { run.destroy(); pem.delete() }
    }
}
