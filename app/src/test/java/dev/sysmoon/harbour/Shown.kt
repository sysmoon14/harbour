package dev.sysmoon.harbour

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.House
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.core.Row
import dev.sysmoon.harbour.core.Show
import dev.sysmoon.harbour.core.Socket
import dev.sysmoon.harbour.core.Sockets
import dev.sysmoon.harbour.core.Station
import dev.sysmoon.harbour.core.Weather
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What they're part way through, which is the first row on Films & shows. */
fun onward(): List<Card> = Hub.shelves[Hub.LIBRARY].firstOrNull { it.id == Hub.CARRY_ON }?.cards.orEmpty()
/** The rows after it. */
fun beyond(): List<Row> = Hub.shelves[Hub.LIBRARY].filter { it.id != Hub.CARRY_ON }
/** They're part way through [cards], and there's nothing else on Films & shows. */
fun onward(cards: List<Card>) = Hub.lay(if (cards.isEmpty()) emptyList() else listOf(Row(Hub.CARRY_ON, "", cards)), emptyList())

/** Nothing on any tab, whatever was there for the test before. */
fun bare() {
    for (tab in Hub.TABS.indices) Hub.put(tab, emptyList(), save = false)
    Hub.lay(emptyList(), emptyList())
}

/** A house with something on every tab, for screens that ought to be looked at full. HARBOUR_SHOW is a folder of other things to have on them. */
object Shown {
    private val other = System.getenv("HARBOUR_SHOW")?.let(::File)

    private val FILES = listOf("library", "live", "music", "games", "apps")

    /** A picture that's plainly itself: a sky, a hill and a moon, in colours of its own. */
    fun painted(name: String, w: Int, h: Int, colour: Int): String {
        val file = File(Hub.app.cacheDir, "painted-$name-${w}x$h.png")
        if (file.exists()) return file.path
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), colour, 0xFF0B1420.toInt(), Shader.TileMode.CLAMP); c.drawPaint(p); p.shader = null
        p.color = 0xFFF2E6C8.toInt(); c.drawCircle(w * .72f, h * .3f, minOf(w, h) * .12f, p)
        p.color = 0xFF17212B.toInt(); c.drawCircle(w * .4f, h * 1.5f, h * .8f, p)
        file.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file.path
    }

    private fun title(id: String, name: String, meta: String, colour: Int, progress: Float = -1f, quality: List<String> = emptyList()) =
        Card(id, CardKind.TITLE, name, "Silo", meta, "[OK] Watch", painted(id.filter(Char::isLetterOrDigit), 1280, 720, colour), progress = progress, target = id, colour = colour, quality = quality, tall = painted(id.filter(Char::isLetterOrDigit), 400, 600, colour))

    fun rows(tab: Int): List<Row> = other?.let { File(it, "row-${FILES[tab]}.json") }?.takeIf { it.exists() }?.let { Row.list(it.readText()) } ?: when (tab) {
        Hub.LIBRARY -> listOf(
            Row(Hub.CARRY_ON, "Carry on", listOf(title("movie:1", "The Lighthouse Keepers", "2018 \u00b7 1 h 6 min left", 0xFF7A3B2E.toInt(), .4f, listOf("4K", "Atmos")), title("ep:1", "Low Water", "Series 3, episode 22 \u00b7 The Pilot Boat \u00b7 12 min left", 0xFF2E6B62.toInt(), .7f),
                title("ep:2", "North by the Marsh, and Other Stories Told in the Winter by the Harbour Master", "Series 1, episode 1", 0xFF5B4A86.toInt()), title("ep:3", "The Quay", "Series 2, episode 4", 0xFF8A6A1F.toInt()), title("movie:2", "A Fair Wind", "2021", 0xFF2F5D8A.toInt()))),
            Row("a", "Recently added films", listOf(title("movie:3", "Salt", "2023", 0xFF405A7A.toInt()), title("movie:4", "Harbour Lights", "1998", 0xFF7A5A40.toInt()), title("ep:4", "Slack Tide", "Series 1, episode 2", 0xFF386641.toInt()))),
            Row("b", "Recently added shows", listOf(title("series:5", "The Pilots", "4 series", 0xFF40707A.toInt()), title("ep:5", "Moorings", "Series 4, episode 9", 0xFF6B2E5B.toInt()))))
        Hub.MUSIC -> listOf(Row("p", "Played lately", (1..5).map { Card("tune:$it", CardKind.MUSIC, "Record $it", "Playlist", "Playlist \u00b7 ${it * 9} songs", "[OK] Play", painted("tune$it", 500, 500, 0xFF000000.toInt() or it * 0x2A3F15)) }))
        Hub.GAMES -> listOf(Row("g", "Ready to play", (1..4).map { Card("game:$it", CardKind.GAME, "A Game of Boats $it", "Den PC", "Played yesterday", "[OK] Play", painted("game$it", 920, 430, 0xFF000000.toInt() or it * 0x35241A)) }))
        Hub.APPS -> listOf(Row("only", "Your apps", listOf("Player" to 0xFFB01064, "Videos" to 0xFFB3261E, "Songs" to 0xFF1F7A43, "Maps" to 0xFF2F5D8A, "Radio" to 0xFF6B2E5B, "Photos" to 0xFF8A6A1F, "A browser with a long name" to 0xFF405A7A, "Files" to 0xFF386641, "Games" to 0xFF5B4A86,
                "Weather" to 0xFF2E6B62, "Recipes" to 0xFF7A3B2E, "Notes" to 0xFF7A5A40, "Chat" to 0xFF40707A).map { (n, c) -> Card("app:$n", CardKind.APP, n, "App", hint = "[OK] Open", big = n, colour = c.toInt(), target = "none.$n") }),
            Row("inputs", "Inputs", Sockets.cards(listOf(Socket("com.tv/.hdmi/HW5", "HDMI 1", "", false), Socket("com.tv/.hdmi/HW6", "HDMI 2", "Blu-ray", false), Socket("com.tv/.hdmi/HW8", "HDMI 4", "Game Console", true)))))
        else -> live()
    }

    private fun live(): List<Row> {
        val minute = 60_000L
        val now = 1_780_000_000_000L
        val all = other?.let { File(it, "live.json") }?.takeIf { it.exists() }?.let { f -> JSONArray(f.readText()).let { a -> List(a.length()) { a.getJSONObject(it) } }.map { o ->
            val s = o.getJSONArray("show")
            Card.of(o.getJSONObject("card")) to LiveCards.Showing(s.getString(0), now + s.getLong(1) * minute, now + s.getLong(2) * minute, s.getString(3), now + s.getLong(4) * minute, s.getString(5), s.getString(6)) } }
            ?: listOf("BBC One" to "The evening news", "BBC Two" to "A quiz about boats", "ITV1" to "The Street", "Channel 4" to "A long film", "Dave" to "").mapIndexed { i, (name, on) ->
                Card("live:${i + 1}", CardKind.CHANNEL, name, LiveCards.SOURCE, hint = "[OK] Watch", big = name, target = "${i + 1}", number = 101 + i) to
                    LiveCards.Showing(on, now - 10 * i * minute, now + 30 * minute, "What's next on $name", now + 90 * minute, painted("scene$i", 640, 360, 0xFF000000.toInt() or (i + 2) * 0x1F2C3A), painted("after$i", 640, 360, 0xFF6B2E5B.toInt())) }
        val clock = java.time.format.DateTimeFormatter.ofPattern("HH:mm")
        return listOf(Row("only", "", LiveCards.on(all.map { it.first }, all.filter { it.second.title.isNotEmpty() }.associate { it.first.id to it.second }, now) { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.of("Europe/London")).format(clock) } + LiveCards.links))
    }

    /** Some channels, and an evening of what they have on, from [day] at midnight. */
    fun guide(day: Long): List<Pair<Station, List<Show>>> {
        fun at(hours: Double) = day + (hours * 3_600_000).toLong()
        val all = other?.let { File(it, "guide.json") }?.takeIf { it.exists() }?.let { f -> JSONArray(f.readText()).let { a -> List(a.length()) { a.getJSONObject(it) } }.map { o ->
            Triple(o.getString("name"), o.getInt("number"), o.getJSONArray("shows").let { a -> List(a.length()) { a.getJSONArray(it) } }.map { Show(it.getString(0), at(it.getDouble(1)), at(it.getDouble(2)), ABOUT, it.getString(3)) }) } }
            ?: listOf("BBC One", "BBC Two", "ITV1", "Channel 4", "Channel 5", "Dave", "Film4", "A channel with quite a long name", "News").mapIndexed { i, name ->
                val long = listOf(.5, 1.0, .5, 2.0, .25, .25, 1.5, .5)
                var t = 18.0 - i * .25
                Triple(name, 101 + i, (0 until 10).map { n -> val from = t; t += long[(n + i) % long.size]; Show(listOf("The evening news", "A quiz about boats", "The Street", "A long film about the sea", "Weather")[(n + i) % 5], at(from), at(t), ABOUT, if (n % 4 == 3) "" else painted("on${(n + i) % 6}", 640, 360, 0xFF000000.toInt() or ((n + i) % 6 + 2) * 0x1F2C3A)) }) }
        return all.mapIndexed { i, (name, number, shows) -> Station("s$i", number, name, star = i == 1) to shows } + (Station("bare", 412, "A channel with no guide") to emptyList())
    }
    private const val ABOUT = "What happens in this one, said in enough words that they go on to a second line and are then cut short, as they would be from a real guide with a lot to say for itself about something that isn't on for very long."

    /** Every tab, a room to control and some weather. */
    fun fill() {
        for (tab in Hub.TABS.indices) if (tab != Hub.LIBRARY) Hub.lay(tab, rows(tab), null)
        rows(Hub.LIBRARY).partition { it.id == Hub.CARRY_ON }.let { (carry, library) -> Hub.lay(carry, library) }
        Hub.prefs.edit().putString("ha.room", "Den").commit()
        Hub.house.javaClass.getDeclaredField("weather").apply { isAccessible = true }.set(Hub.house, Weather("rain", "9\u00b0 Light rain"))
        Hub.house.heard(listOf("""{"entity_id":"light.den_lamp","state":"on","attributes":{"friendly_name":"Den Lamp","brightness":102,"supported_color_modes":["color_temp"]}}""",
            """{"entity_id":"light.den_ceiling","state":"off","attributes":{"friendly_name":"Den Ceiling"}}""",
            """{"entity_id":"climate.den","state":"heat","attributes":{"friendly_name":"Den Heating","current_temperature":20.8,"temperature":21,"hvac_action":"heating"}}""",
            """{"entity_id":"cover.garage","state":"closed","attributes":{"friendly_name":"Garage"}}""",
            """{"entity_id":"cover.blind","state":"open","attributes":{"friendly_name":"Den Blind"}}""").map { House.chip(JSONObject(it), "Den") }, emptySet())
    }
}
