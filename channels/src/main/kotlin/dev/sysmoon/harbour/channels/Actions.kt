package dev.sysmoon.harbour.channels

import dev.sysmoon.harbour.tv.Adopted
import dev.sysmoon.harbour.tv.Backup
import dev.sysmoon.harbour.tv.GuideJobs
import dev.sysmoon.harbour.tv.Tv
import dev.sysmoon.harbour.tv.adopt
import dev.sysmoon.harbour.tv.again
import dev.sysmoon.harbour.tv.before
import dev.sysmoon.harbour.tv.data.BbcIplayer
import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.Competition
import dev.sysmoon.harbour.tv.data.SkyLineup
import dev.sysmoon.harbour.tv.data.SourceEntity
import dev.sysmoon.harbour.tv.data.SourceType
import dev.sysmoon.harbour.tv.data.displayName
import dev.sysmoon.harbour.tv.data.shownNumber
import dev.sysmoon.harbour.tv.everyGroup
import dev.sysmoon.harbour.tv.export
import dev.sysmoon.harbour.tv.feeds
import dev.sysmoon.harbour.tv.hide
import dev.sysmoon.harbour.tv.laySky
import dev.sysmoon.harbour.tv.lookAtSky
import dev.sysmoon.harbour.tv.mergeDuplicates
import dev.sysmoon.harbour.tv.needsLogin
import dev.sysmoon.harbour.tv.pick
import dev.sysmoon.harbour.tv.placeSky
import dev.sysmoon.harbour.tv.playlists
import dev.sysmoon.harbour.tv.remove
import dev.sysmoon.harbour.tv.repository
import dev.sysmoon.harbour.tv.save
import dev.sysmoon.harbour.tv.search
import dev.sysmoon.harbour.tv.undo
import dev.sysmoon.harbour.tv.useFeeds
import dev.sysmoon.harbour.tv.useGroups
import dev.sysmoon.harbour.tv.useSportsGuides
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Something to tell whoever asked, just as it is. */
class Said(message: String) : Exception(message)

/** When Silo last came for something, by what it was. */
class Visits { val at = java.util.concurrent.ConcurrentHashMap<String, Long>() }

/**
 * Setting up the channels, for the page: everything under /api. The same rules and words as the TVs' own page. Logins go in and never
 * come out, but for a backup that was asked for with them. What takes a while is only begun here, and [state] says how it's going.
 */
class Actions(private val tv: Tv, private val silo: Silo, private val games: Football, private val memory: Kept, private val visits: Visits, private val vpn: Vpn, private val viewing: Viewing) {
    suspend fun route(path: String, o: JsonObject): JsonElement = try { tv.act(path, o) }
        catch (e: java.io.IOException) { throw Said(tell(e)) } catch (e: IllegalArgumentException) { throw Said(tell(e)) } catch (e: IllegalStateException) { throw Said(tell(e)) }

    private fun tell(e: Exception) = e.message.orEmpty().ifEmpty { "That didn\u2019t work" }.replaceFirstChar { it.uppercase() }

    private suspend fun Tv.act(path: String, o: JsonObject): JsonElement {
        when (path) {
            "" -> lookAtSky()
            "/source" -> {
                val old = playlists().firstOrNull { it.id == o.number("id") }
                // A link with a login in it isn't shown, so left empty it stays as it was.
                fun link(typed: String?, was: String?) = if (typed.isNullOrBlank() && was != null && Backup.carriesLogin(was)) was else typed
                save(SourceEntity(id = o.number("id") ?: 0, name = o.must("name"), type = SourceType.valueOf(o.must("type")), url = link(o.text("url"), old?.url).orEmpty(), username = o.text("username"),
                    password = o.text("password"), epgUrl = link(o.text("epgUrl"), old?.epgUrl), refreshHours = o.number("hours")?.toInt() ?: 12))
            }
            "/source/remove" -> remove(o.number("id") ?: throw Said("Which playlist?"))
            "/source/refresh" -> again(o.number("id"))
            // Every group there is, or which of them to use and which have a list of their own.
            "/groups" -> {
                if ("use" in o) useGroups(o.texts("use").toSet(), o.texts("own").toSet())
                val hidden = settings.hiddenGroups()
                val extra = settings.skyExtraGroups()
                return json("sky" to settings.skyLayout(), "groups" to everyGroup().map { json("name" to it.name, "count" to it.count, "use" to (it.name !in hidden), "own" to (it.name in extra)) })
            }
            "/channels" -> return search(o.text("q").orEmpty(), o.text("group").orEmpty(), PAGE, o.number("from")?.toInt() ?: 0).let { (total, some) -> json("total" to total, "channels" to some.map(::said)) }
            // One channel, or a change to it, and the streams it has.
            "/channel" -> {
                val id = o.must("id")
                if ("hide" in o) hide(id, o.yes("hide"))
                if ("stream" in o) pick(id, o.text("stream"))
                val c = requireNotNull(channel(id)) { "that channel isn\u2019t here any more" }
                return json("channel" to said(c), "streams" to feeds(id).map { json("id" to it.id, "name" to it.name, "quality" to it.quality, "best" to it.best, "picked" to it.picked) })
            }
            "/sky" -> laySky(o.yes("on"), o.number("region")?.toInt() ?: SkyLineup.DEFAULT_REGION)
            "/sky/pick" -> placeSky((o.number("number") ?: throw Said("Which number?")).toInt(), o.text("id"))
            "/options" -> {
                if ("merge" in o) mergeDuplicates(o.yes("merge"))
                if ("sports" in o) useSportsGuides(o.yes("sports"))
                if ("feeds" in o) useFeeds(o.texts("feeds"))
                if ("ask" in o) memory.change { it.copy(ask = o.yes("ask")) }
                if ("football" in o) memory.change { it.copy(football = o.yes("football")) }
                if ("competitions" in o) { settings.setCompetitions(o.texts("competitions").toSet()); games.again() }
            }
            "/vpn" -> vpn.choose(o.yes("on"), o.text("username").orEmpty().trim(), o.text("password").orEmpty(), o.text("region").orEmpty())
            "/viewing" -> viewing.use(o.text("url").orEmpty(), o.text("key").orEmpty())
            "/vpn/places" -> return json("places" to withContext(Dispatchers.IO) { vpn.regions() }.map { json("id" to it.id, "label" to it.name, "country" to it.country) })
            // Another TV is to go through here, or to be told about its channels. What it's given is never said again.
            "/welcome" -> { require(vpn.on || o.yes("channels")) { "turn on the VPN on the page of Harbour channels first" }; return json("pass" to memory.welcome(o.must("name"))) }
            "/pin" -> memory.choose(o.must("pin"))
            "/tv/remove" -> { val id = o.must("id"); memory.change { m -> m.copy(tvs = m.tvs.filter { it.id != id }) } }
            "/gaps" -> guide.start(GuideJobs(gaps = true))
            "/backup" -> return Json.parseToJsonElement(Backup.write(export("the server", logins = o.yes("logins"))))
            "/restore" -> {
                val setup = o["setup"] as? JsonObject
                // Any file at all would otherwise pass for a set-up with nothing in it.
                val e = setup?.takeIf { "sources" in it }?.let { runCatching { Backup.read(it.toString()) }.getOrNull() }
                return done(adopt(requireNotNull(e) { "that isn\u2019t a backup of live TV" }))
            }
            "/undo" -> return done(undo())
            else -> throw Said("Unknown request")
        }
        return state()
    }

    /** A link, unless it has a login in it: then only that there is one. */
    private fun shown(key: String, kept: String, url: String?) = (url != null && Backup.carriesLogin(url)).let { arrayOf(key to if (it) "" else url.orEmpty(), kept to it) }

    private suspend fun done(a: Adopted) = JsonObject(tv.state() + ("did" to JsonPrimitive(listOfNotNull(
        if (a.playlists == 1) "One playlist is set up here" else "${a.playlists} playlists are set up here",
        if (a.loading > 1) "their channels are on their way" else if (a.loading > 0) "its channels are on their way" else null,
        if (a.removed > 0) "${a.removed} that ${if (a.removed == 1) "was" else "were"} here before ${if (a.removed == 1) "has" else "have"} gone" else null,
    ).joinToString(", ") + "." + if (a.needLogin.isEmpty()) "" else " Enter the link or login for ${a.needLogin.joinToString(" and ")} to go on.")))

    private fun said(c: ChannelEntity) = json("id" to c.id, "name" to c.displayName, "number" to c.shownNumber, "group" to c.groupTitle, "hide" to c.hidden, "streams" to c.streamCount)

    private suspend fun Tv.state(): JsonObject {
        val now = guide.underway()
        val report = repository.skyReport
        val gaps = repository.gapReport
        val told = runCatching { silo.channels() }
        val sky = settings.skyLayout()
        val list = told.getOrNull().orEmpty()
        val extras = if (memory.now.football) list.mapNotNull { it.extra } else games.found(list.map { it.channel }).map { it.part }
        val chosen = Competition.enabled(settings.competitions())
        return json(
            "busy" to !now.none,
            "silo" to json("token" to memory.now.token, "count" to list.size, "waiting" to (told.exceptionOrNull() as? NotReady)?.message, "ask" to memory.now.ask, "list" to visits.at["list"], "guide" to visits.at["guide"], "play" to visits.at["play"]),
            "sources" to playlists().map { s ->
                json("id" to s.id, "name" to s.name, "type" to s.type.name, *shown("url", "kept", s.url), "username" to s.username, "password" to !s.password.isNullOrEmpty(), *shown("epgUrl", "epgKept", s.epgUrl),
                    "hours" to s.refreshHours, "at" to s.lastRefreshed, "error" to s.lastError, "count" to s.channelCount, "needs" to s.needsLogin, "busy" to (s.id in now.sources || s.id in now.guides))
            },
            "regions" to BbcIplayer.REGIONS.values.map { json("id" to it.id, "label" to it.label) },
            "sky" to json("on" to sky, "region" to settings.skyRegion(), "regions" to SkyLineup.REGIONS.map { (id, name) -> json("id" to id, "label" to name) },
                "matched" to (report?.matched ?: 0), "total" to (report?.total ?: 0), "error" to report?.error, "busy" to (now.sky || now.sources.isNotEmpty()),
                "missing" to report?.unmatched.orEmpty().map { json("number" to it.number, "title" to it.title, "section" to it.section) },
                "notes" to report?.notes.orEmpty().map { json("number" to it.number, "title" to it.title, "channel" to it.channel, "how" to it.how) },
                "picked" to settings.skyOverrides().keys.sorted()),
            "options" to json("merge" to settings.mergeDuplicates(), "sports" to settings.sportsGuides(), "feeds" to settings.backupEpgUrls()),
            "gaps" to json("busy" to (now.gaps || now.sources.isNotEmpty()), "missing" to gaps?.missing, "sky" to gaps?.fromSky, "feeds" to gaps?.fromBackup, "sports" to gaps?.fromSportsGuides, "errors" to gaps?.errors.orEmpty(), "at" to gaps?.at),
            "football" to json("on" to memory.now.football, "looking" to games.looking, "at" to games.last?.at, "matches" to games.last?.matches, "days" to Football.DAYS,
                "parts" to Football.Part.entries.map { p -> json("group" to p.group, "count" to extras.count { it == p }) },
                "competitions" to Competition.entries.map { json("id" to it.name, "label" to it.label, "area" to it.area.label, "on" to (it in chosen)) }),
            "vpn" to vpn.standing.let { v -> json("on" to vpn.on, "username" to memory.now.vpn.user, "password" to memory.now.vpn.password.isNotEmpty(), "region" to memory.now.vpn.region, "stage" to v.stage.name, "place" to v.place, "trouble" to v.trouble, "stuck" to v.stuck, "since" to v.since, "instead" to v.instead, "lately" to vpn.lately.map { json("at" to it.at, "what" to it.what) },
                "tvs" to memory.now.tvs.map { json("id" to it.id, "name" to it.name, "at" to visits.at["tv:" + it.id]) }) },
            "viewing" to json("on" to (memory.now.viewing != null), "url" to memory.now.viewing?.url, "at" to viewing.at, "trouble" to viewing.trouble),
            "pin" to json("chosen" to memory.now.chosen, "fixed" to memory.fixed),
            "undo" to before()?.let { json("at" to it.at, "from" to it.from) },
        )
    }

    private companion object { const val PAGE = 100 }
}

internal fun json(vararg of: Pair<String, Any?>) = JsonObject(of.associate { (k, v) -> k to jsonOf(v) })
private fun jsonOf(v: Any?): JsonElement = when (v) {
    null -> JsonNull
    is JsonElement -> v
    is Boolean -> JsonPrimitive(v)
    is Number -> JsonPrimitive(v)
    is Collection<*> -> JsonArray(v.map(::jsonOf))
    else -> JsonPrimitive(v.toString())
}

internal fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.must(key: String): String = text(key) ?: throw Said("Something was missing from that: $key")
internal fun JsonObject.number(key: String): Long? = text(key)?.toLongOrNull()
internal fun JsonObject.yes(key: String): Boolean = text(key) == "true"
internal fun JsonElement.string(): String? = (this as? JsonPrimitive)?.contentOrNull
private fun JsonObject.texts(key: String): List<String> = (this[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
