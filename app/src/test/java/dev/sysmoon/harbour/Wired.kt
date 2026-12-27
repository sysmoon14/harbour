package dev.sysmoon.harbour

import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.core.LiveCards.Bell
import dev.sysmoon.harbour.core.LiveCards.Found
import dev.sysmoon.harbour.core.LiveCards.Later
import dev.sysmoon.harbour.core.LiveCards.Popular
import dev.sysmoon.harbour.core.LiveCards.Showing
import dev.sysmoon.harbour.core.Snag
import dev.sysmoon.harbour.core.Stream
import dev.sysmoon.harbour.link.Net
import dev.sysmoon.harbour.link.Telly
import org.json.JSONArray
import org.json.JSONObject

/**
 * Channels from a [StandIn], so a test can say what there is, how slowly it's said, and what was asked for. The real thing is
 * in a database: [OwnTvTest] is about that.
 */
class Wired(private val base: () -> String) : Telly {
    override fun favourites() = cards(ask("favourites"))
    override fun showing() = showing(ask("favourites/now"))
    override fun popular() = popular(ask("popular/now"))
    override fun bells() = bells(ask("reminders"))
    override fun stream(id: String, tried: List<String>, chosen: Boolean, most: Int?): Pair<Stream?, Snag?> {
        val o = JSONObject(ask("channels/${enc(id)}/stream" + tried.joinToString("&").let { if (it.isEmpty()) "" else "?skip=$it" }))
        if (o.optString("url").isNotEmpty()) return Stream(o.getString("id"), o.getString("url"), o.getString("agent")) to null
        return null to Snag.valueOf(o.getString("why").uppercase())
    }
    override fun failed(id: String, stream: String) { ask("channels/${enc(id)}/stream/failed", JSONObject().put("stream", stream)) }
    override fun find(text: String): List<Found> {
        val all = objects(ask("programmes?q=${enc(text)}"))
        return all.map { o -> Found(cards("[${o.getJSONObject("channel")}]")[0], o.getString("title"), o.getLong("start"), o.getLong("stop"), o.optBoolean("reminder")) }
    }
    override fun shown(text: String): List<Found> = objects(runCatching { ask("programmes/past?q=${enc(text)}") }.getOrDefault("[]")).map { o -> Found(cards("[${o.getJSONObject("channel")}]")[0], o.getString("title"), o.getLong("start"), o.getLong("stop")) }
    override fun named(text: String) = cards(runCatching { ask("channels?q=${enc(text)}") }.getOrDefault("[]"))
    override fun later(id: String) = objects(ask("channels/${enc(id)}/later")).map { Later(it.getString("title"), it.getLong("start"), it.getLong("stop"), it.optBoolean("reminder")) }
    override fun remind(id: String, start: Long, on: Boolean) { ask("reminders", JSONObject().put("channelId", id).put("start", start).put("on", on)) }
    override fun channel(id: String): Card? = favourites().firstOrNull { LiveCards.channel(it) == id }
    override fun take() = bells(ask("reminders/take", JSONObject()))

    private fun ask(what: String, body: JSONObject? = null) = Net.text("${base()}/api/$what", body = body)
    private fun enc(s: String) = android.net.Uri.encode(s)

    companion object {
        private fun objects(json: String) = JSONArray(json).let { a -> List(a.length()) { a.getJSONObject(it) } }
        private fun JSONObject.said(key: String) = if (isNull(key)) "" else optString(key)

        fun cards(json: String): List<Card> = objects(json).mapIndexed { i, o -> LiveCards.channel(i, o.getString("id"), o.getString("name"), o.said("logo")) }
        fun showing(json: String): Map<String, Showing> = objects(json).associate { "live:" + it.getString("id") to Showing(it.said("title"), it.getLong("start"), it.getLong("stop"), it.said("next"), it.optLong("nextStop")) }
        fun popular(json: String): Popular {
            val all = objects(json)
            val cards = cards(JSONArray(all.map { it.getJSONObject("channel") }).toString()).mapIndexed { i, card -> all[i].said("match").let { m -> if (m.isEmpty()) card else card.copy(title = m, source = all[i].said("competition")) } }
            return Popular(cards, showing(JSONArray(all.map { it.getJSONObject("now") }).toString()))
        }
        fun bells(json: String): List<Bell> = objects(json).map { Bell(it.said("channelId"), it.getString("channel"), it.getString("title"), it.getLong("start"), it.getLong("stop"), it.said("fixtureId")) }
    }
}
