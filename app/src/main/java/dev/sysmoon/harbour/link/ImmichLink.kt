package dev.sysmoon.harbour.link

import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Immich
import dev.sysmoon.harbour.core.Scene
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * Reads the household's chosen photos from Immich. Worker threads only.
 *
 * The key goes to the address you typed and nowhere else: redirects are not
 * followed. Nothing here can change anything in Immich.
 */
class ImmichLink {
    val url: String get() = Hub.prefs.getString("immich.url", "").orEmpty()
    val picks: List<String> get() = Hub.prefs.getString("immich.picks", "").orEmpty().split(',').filter(Immich::allowed)
    val connected: Boolean get() = key.isNotEmpty()
    val ready: Boolean get() = connected && picks.isNotEmpty()
    private val key: String get() = Hub.prefs.getString("immich.key", "").orEmpty()

    /** Checks the address and key, saves them, and says what there is to choose from. */
    fun connect(typed: String, given: String): JSONObject {
        val base = Immich.base(typed)
        // A saved key is only ever used with the address it was saved for.
        val use = given.ifEmpty { if (base == url) key else "" }
        require(use.isNotEmpty()) { "add an API key" }
        val found = choices(base, use)
        if (base != url) forget()
        Hub.prefs.edit().putString("immich.url", base).putString("immich.key", use).apply()
        return found
    }

    /** What there is to choose from, with what this TV already has. */
    fun choices(): JSONObject { require(connected) { "add an API key" }; return choices(url, key) }

    private fun choices(base: String, use: String): JSONObject {
        val version = JSONObject(get(base, use, "server/version"))
        val missing = ArrayList<String>()
        fun <T> need(permission: String, ask: () -> T): T? = try { ask() } catch (e: HttpFailure) { if (e.code != 403) throw e; missing += permission; null }

        val albums = LinkedHashMap<String, JSONObject>()
        need("album.read") {
            // Immich 2 lists albums shared with you separately.
            for (path in if (version.optInt("major") < 3) listOf("albums", "albums?shared=true") else listOf("albums"))
                JSONArray(get(base, use, path)).each { if (it.optInt("assetCount") > 0) albums[it.getString("id")] = item(it.getString("id"), it.optString("albumName"), it.optInt("assetCount")) }
        }
        val people = ArrayList<JSONObject>()
        need("person.read") {
            JSONObject(get(base, use, "people?size=1000&withHidden=false")).getJSONArray("people").each { if (!it.isNull("name") && it.optString("name").isNotBlank()) people += item(it.getString("id"), it.getString("name"), 0) }
        }
        need("memory.read") { get(base, use, "memories?for=${LocalDate.now()}") }
        val any = need("asset.read") { JSONArray(Net.text("$base/api/search/random", mapOf("x-api-key" to use), JSONObject().put("size", 1), follow = false)) }
        any?.optJSONObject(0)?.let { a -> need("asset.view") { Net.check("$base/api/assets/${a.getString("id")}/thumbnail?size=preview", mapOf("x-api-key" to use)) } }
        return JSONObject().put("albums", JSONArray(albums.values.sortedBy { it.getString("name").lowercase() }))
            .put("people", JSONArray(people.sortedBy { it.getString("name").lowercase() })).put("missing", JSONArray(missing))
    }

    fun choose(next: List<String>) {
        Hub.prefs.edit().putString("immich.picks", next.filter(Immich::allowed).distinct().take(MAX_PICKS).joinToString(",")).remove("bg.drawn.OWN").remove("bg.note.OWN").apply()
    }

    fun forget() {
        Hub.prefs.edit().remove("immich.url").remove("immich.key").remove("immich.picks").remove("bg.drawn.OWN").remove("bg.note.OWN").apply()
    }

    /** Today's photos, from everything picked. What is [here] and what has been [seen] settle which. */
    fun find(count: Int, here: Set<String>, seen: Map<String, Int>): List<Scene> {
        val base = url
        val key = key
        val newForm = Immich.newSearch(JSONObject(get(base, key, "server/version")))
        val chosen = picks
        var trouble: HttpFailure? = null
        val found = chosen.mapNotNull { pick ->
            try {
                if (pick == Immich.TODAY) Immich.memories(JSONArray(get(base, key, "memories?for=${LocalDate.now()}"))).shuffled()
                else Immich.photos(JSONArray(Net.text("$base/api/search/random", mapOf("x-api-key" to key), Immich.search(pick, ASK, newForm), follow = false)))
            } catch (e: HttpFailure) {
                // One deleted album, or one missing permission, must not empty the screen.
                if (e.code != 400 && e.code != 403) throw explain(e)
                trouble = e
                null
            }
        }
        if (found.isEmpty()) trouble?.let { throw explain(it) }
        return Immich.draw(found, count, here, seen)
    }

    fun picture(scene: Scene) = Immich.picture(url, scene)
    fun headers() = mapOf("x-api-key" to key)

    fun explain(e: HttpFailure): Exception = when (e.code) {
        401 -> HttpFailure(401, "Immich refused the API key")
        403 -> HttpFailure(403, "The Immich API key is missing a permission")
        else -> e
    }

    private fun get(base: String, key: String, path: String) = Net.text("$base/api/$path", mapOf("x-api-key" to key), follow = false)
    private fun item(id: String, name: String, count: Int) = JSONObject().put("id", id).put("name", name).put("count", count)
    private inline fun JSONArray.each(work: (JSONObject) -> Unit) { for (i in 0 until length()) work(getJSONObject(i)) }

    companion object {
        const val MAX_PICKS = 12
        /** The most Immich will tell in one go. Only what they are: far fewer are fetched. */
        const val ASK = 1000
    }
}
