package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TastesTest {
    private fun said(vararg all: Triple<String, Any, String>) = Tastes.of(JSONObject().put("items", JSONArray(all.map { (k, v, from) -> JSONObject().put("key", k).put("value", v).put("source", from) })))

    @Test fun `someone who has never said anything has it as it always was`() {
        assertEquals(Tastes(), Tastes.of(JSONObject("{}")))
        // Silo fills in what its own apps would do, and that isn't what they asked for.
        val t = said(Triple("player.video_skip_back_seconds", 10, "default"), Triple("player.video_skip_forward_seconds", 30, "default"), Triple("playback.next_up_prompt_seconds", 30, "default"), Triple("playback.auto_play_next", true, "default"), Triple("playback.next_up_enabled", true, "default"), Triple("playback.intro_skip_mode", "ask", "default"))
        assertEquals(Tastes(), t); assertEquals("as the credits begin", 1400.0, t.offer(1400.0, 1500.0, true), 0.0); assertEquals(1470.0, t.offer(0.0, 1500.0, true), 0.0)
    }

    @Test fun `what they've chosen is what they get`() {
        val t = said(Triple("player.video_skip_back_seconds", 5, "profile"), Triple("player.video_skip_forward_seconds", 30, "profile"), Triple("playback.next_up_prompt_seconds", 60, "profile_device"), Triple("playback.auto_play_next", false, "profile"), Triple("playback.next_up_enabled", false, "profile"),
            Triple("playback.intro_skip_mode", "always", "profile"), Triple("playback.auto_skip_recap", true, "profile"), Triple("catalog.hide_unwatched_episode_images", true, "profile"), Triple("catalog.hide_unwatched_episode_overviews", true, "profile"), Triple("catalog.show_advisory_age", true, "profile"))
        assertEquals(Tastes(Skips("always", recap = true), 5.0, 30.0, 60, offers = false, goesOn = false, veils = true, hushes = true, ages = true), t)
        assertTrue(t.skips.byItself(Mark.Kind.INTRO)); assertFalse(t.skips.byItself(Mark.Kind.CREDITS))
        assertEquals("the credits have nothing to do with it", 1440.0, t.offer(1400.0, 1500.0, true), 0.0)
        // At the very end, which is no use to anyone if it has to be said yes to.
        val last = said(Triple("playback.next_up_prompt_seconds", 0, "profile")); assertEquals(1500.0, last.offer(1400.0, 1500.0, true), 0.0); assertEquals(1490.0, last.offer(1400.0, 1500.0, false), 0.0)
    }

    @Test fun `an older Silo is asked for less`() {
        assertEquals(5, Tastes.ASKS.size); assertTrue("next_up_enabled" in Tastes.ASKS[0] && "hide_unwatched" in Tastes.ASKS[0])
        assertTrue("next_up_enabled" !in Tastes.ASKS[1] && "hide_unwatched" in Tastes.ASKS[1]); assertTrue("advisory" in Tastes.ASKS[2] && "hide_unwatched" !in Tastes.ASKS[2]); assertTrue("video_skip_back" in Tastes.ASKS[3] && "advisory" !in Tastes.ASKS[3])
        assertEquals("/settings/values/effective?keys=playback.intro_skip_mode&keys=playback.auto_skip_recap&keys=playback.auto_skip_credits&keys=playback.auto_play_next&keys=playback.next_up_prompt_seconds", Tastes.ASKS.last())
    }

    @Test fun `a press goes as far as they like, and holding as it always has`() {
        assertEquals(130.0, Skip.to(100.0, true, 0, 5000.0, 30.0), 0.0); assertEquals(95.0, Skip.to(100.0, false, 0, 5000.0, 5.0), 0.0)
        assertEquals("not half a minute, over and over", 110.0, Skip.to(100.0, true, 1, 5000.0, 90.0), 0.0); assertEquals(130.0, Skip.to(100.0, true, 40, 5000.0, 5.0), 0.0)
        assertEquals("where the next press would go, either way", listOf(90.0, 95.0, 100.0, 130.0, 160.0), Skip.round(100.0, 5.0, 5000.0, 2, 30.0))
    }

    private val some = """{"items":[
        {"content_id":"a","season_number":1,"episode_number":1,"title":"Begun","overview":"She finds it.","still_url":"/a.jpg","files":[{}],"user_data":{"position_seconds":60,"duration_seconds":1500}},
        {"content_id":"b","season_number":1,"episode_number":2,"title":"Seen","overview":"She loses it.","still_url":"/b.jpg","files":[{}],"user_data":{"played":true}},
        {"content_id":"c","season_number":1,"episode_number":3,"title":"New","overview":"He had it.","still_url":"/c.jpg","files":[{}],"user_data":{"played":false,"position_seconds":0}},
        {"content_id":"d","season_number":1,"episode_number":4,"title":"Newer","still_url":"/show.jpg","still_is_episode_still":false,"files":[{}]}]}"""

    @Test fun `episodes they haven't begun can be kept from them`() {
        val all = Episode.list(JSONObject(some), "http://silo"); val shy = Tastes(veils = true, hushes = true)
        assertEquals(listOf("http://silo/a.jpg", "http://silo/b.jpg", "veil:http://silo/c.jpg", "http://silo/show.jpg"), all.map { it.picture(shy) })
        assertEquals("nothing's hidden that isn't there", listOf("She finds it.", "She loses it.", Episode.HIDDEN, ""), all.map { it.about(shy) })
        assertEquals("not unless they ask", listOf("http://silo/c.jpg", "He had it."), all[2].let { listOf(it.picture(Tastes()), it.about(Tastes())) })
        assertEquals("one without the other", listOf("http://silo/c.jpg", Episode.HIDDEN), all[2].let { listOf(it.picture(Tastes(hushes = true)), it.about(Tastes(hushes = true))) })
        assertEquals("http://silo/c.jpg", all[2].copy(seen = true).picture(shy))
        assertEquals("http://silo/c.jpg", Veil.under(all[2].picture(shy))); assertNull(Veil.under(all[2].still)); assertEquals("", Veil.over(""))
    }

    @Test fun `nor are they given away on a card`() {
        fun card(more: String, veils: Boolean = true, type: String = "episode"): String {
            val o = JSONObject("""{"content_id":"e","type":"$type","title":"New","series_title":"Show","season_number":1,"episode_number":3,"backdrop_url":"/own.jpg","series_backdrop_url":"/show.jpg","poster_url":"/tall.jpg"}""")
            JSONObject("{$more}").let { m -> m.keys().forEach { o.put(it, m.get(it)) } }
            return SiloCards.titles(JSONArray().put(o), "http://silo", veils).single().art
        }
        assertEquals("http://silo/show.jpg", card("")); assertEquals("http://silo/own.jpg", card("", veils = false))
        assertEquals("they're part way through it", "http://silo/own.jpg", card(""""position_seconds":60,"duration_seconds":1500"""))
        assertEquals("http://silo/own.jpg", card(""""user_state":{"played":true}""")); assertEquals("it's the show's already", "http://silo/own.jpg", card(""""backdrop_is_episode_still":false"""))
        assertEquals("a film isn't an episode", "http://silo/own.jpg", card("", type = "movie"))
        // Nothing of the show's own to put there instead.
        assertEquals("", card(""""series_backdrop_url":null""")); assertEquals("http://silo/tall.jpg", card(""""series_backdrop_url":null,"poster_is_episode_still":false"""))
        val t = SiloLibrary.titles(JSONObject("""{"items":[{"content_id":"e","type":"episode","title":"New","season_number":1,"episode_number":3,"poster_url":"/tall.jpg"}]}"""), "http://silo", true).cards.single()!!
        assertEquals("", t.tall)
    }

    @Test fun `what comes next says whether it would give anything away`() {
        assertTrue(Following.of(JSONObject(some), 2)!!.unseen); assertFalse("it's a picture of the show", Following.of(JSONObject(some), 3)!!.unseen); assertFalse(Following.of(JSONObject(some), 0)!!.unseen)
        fun picked(more: String) = Following.picked(JSONObject("""{"content_id":"e","type":"episode","title":"New","season_number":1,"episode_number":3$more}"""), "http://silo").unseen
        assertTrue(picked(""","poster_url":"/p.jpg","poster_is_episode_still":true""")); assertTrue(picked(""","backdrop_url":"/b.jpg"""")); assertFalse(picked(""","backdrop_url":"/b.jpg","backdrop_is_episode_still":false""")); assertFalse(picked(""","series_backdrop_url":"/s.jpg""""))
    }

    @Test fun `what age it's suggested for, for those who like to know`() {
        val o = JSONObject("""{"content_id":"m","type":"movie","title":"M","year":2020,"content_rating":"12A","genres":["Drama"],"advisory_age":11,"advisory_source":"commonsense"}""")
        val a = About.of(o, "http://silo", ages = true); assertEquals("2020 \u00b7 12A \u00b7 Suggested for 11+ \u00b7 Drama", a.facts()); assertTrue("Common Sense Media suggests it for 11 and over" in a.lines)
        val b = About.of(o, "http://silo"); assertEquals("2020 \u00b7 12A \u00b7 Drama", b.facts()); assertTrue(b.lines.none { "suggest" in it })
        val c = About.of(JSONObject(o.toString()).put("advisory_age", JSONObject.NULL), "http://silo", ages = true); assertEquals("nobody has suggested one", "2020 \u00b7 12A \u00b7 Drama", c.facts())
    }
}
