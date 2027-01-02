package dev.sysmoon.harbour.core

import org.json.JSONArray
import org.json.JSONObject

/** Someone in a film: [part] is who they are in it, and [id] is what Silo knows them by. If it's a [cartoon] they're never on the screen. */
data class Actor(val id: String, val name: String, val part: String, val picture: String, val cartoon: Boolean = false) {
    /** For where there's no picture of them. */
    val initials: String get() = name.split(' ').filter { it.isNotEmpty() }.let { if (it.isEmpty()) "" else listOf(it.first(), it.last()).take(it.size).joinToString("") { n -> n.take(1) }.uppercase() }
}

/** Who's in a film, and what else there is with them in it. */
object Cast {
    /** In the order they're billed. Past this many nobody has a line. */
    const val MOST = 30
    /** A larger picture than this is never drawn. */
    const val WIDE = 320

    /** For an episode it's the show that's asked about: the cast is the same, and only the show says what kind of thing it is. */
    fun ask(film: String) = "/catalog/items/$film?photo_width=$WIDE"

    fun of(o: JSONObject, base: String): List<Actor> = cartoon(o).let { drawn -> o.optJSONArray("cast").let { a -> List(a?.length() ?: 0) { a!!.getJSONObject(it) } }
        .filter { it.said("person_id").isNotEmpty() && it.said("name").isNotBlank() }
        // Someone who plays two parts is still only one face.
        .groupBy { it.said("person_id") }.values.take(MOST)
        .map { all -> all.first().let { o -> Actor(o.said("person_id"), o.said("name").trim(), all.map { it.said("character").trim() }.filter { it.isNotEmpty() }.distinct().joinToString(", "), SiloCards.address(base, o.said("photo_url")), drawn) } } }

    /** The parts in a cartoon film are marked as voices, all but a few. In a film with people in it as well, only the drawn ones are. Nobody marks them for a series. */
    private fun cartoon(o: JSONObject): Boolean {
        val kinds = o.optJSONArray("genres") ?: return false
        if ((0 until kinds.length()).none { kinds.optString(it).equals("Animation", true) }) return false
        if (o.said("type") == "series") return true
        val parts = o.optJSONArray("cast").let { a -> List(a?.length() ?: 0) { a!!.getJSONObject(it).said("character") } }
        return parts.count(::voice) * 2 >= parts.size
    }
    fun voice(part: String) = "(voice" in part.lowercase()

    fun others(person: String, most: Int = MOST) = "/catalog?source=person&person_id=$person&type=video&sort=-release_date&limit=$most&skip_total=true"
    /** As many as Silo gives for a search at once. They're in one row, so there's room. */
    const val FEW = 50
    /** What the card of one of them starts with. */
    const val CARD = "silo:person:"
    /** The people a search found by name. Each opens onto everything of theirs, the way a collection does: see [Source.inside]. */
    fun found(o: JSONObject, base: String): List<Card> = o.optJSONArray("items").let { a -> List(a?.length() ?: 0) { a!!.getJSONObject(it) } }
        .filter { it.said("id").isNotEmpty() && it.said("name").isNotBlank() }.distinctBy { it.said("id") }
        .map { p -> p.said("name").trim().let { name -> Card(CARD + p.said("id"), CardKind.COLLECTION, name, "Silo", "Their films and shows", "[OK] Open", SiloCards.address(base, p.said("photo_url")), name, 0xFF1B2F4A.toInt(),
            target = "source=$PERSON&person_id=" + java.net.URLEncoder.encode(p.said("id"), "UTF-8")) } }
    /** Silo's name for everything somebody is in, or made. */
    const val PERSON = "person"

    /** As good as everything of theirs there is. */
    const val ALL = 100

    /** Not what's on now, whose [film] and [show] these are. What they've seen comes first, as that's where they'll know them from. */
    fun others(all: List<Card>, film: String, show: String): List<Card> =
        all.filter { it.silo?.id != film && (show.isEmpty() || it.silo?.id != show) }.distinctBy { it.id }.sortedByDescending(::known)

    /** Whether they've seen it, or some of it. */
    fun known(card: Card) = card.silo?.seen == true || card.position > 0

    fun json(faces: List<Actor>): String = JSONArray().apply { faces.forEach { put(JSONObject().put("i", it.id).put("n", it.name).put("c", it.part).put("p", it.picture).put("d", it.cartoon)) } }.toString()
    fun list(json: String): List<Actor> = JSONArray(json).let { a -> List(a.length()) { a.getJSONObject(it) } }.map { Actor(it.getString("i"), it.getString("n"), it.getString("c"), it.getString("p"), it.optBoolean("d")) }

    private fun JSONObject.said(key: String) = optString(key).takeIf { it != "null" }.orEmpty()
}
