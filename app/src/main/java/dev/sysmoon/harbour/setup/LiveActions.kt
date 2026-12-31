package dev.sysmoon.harbour.setup

import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.bg.Live
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.link.FrontDoor
import dev.sysmoon.harbour.link.OwnTv
import dev.sysmoon.harbour.link.ThisTv
import dev.sysmoon.harbour.link.Way
import dev.sysmoon.harbour.tv.Lists
import dev.sysmoon.harbour.tv.Tv
import dev.sysmoon.harbour.tv.lists
import dev.sysmoon.harbour.tv.theirs
import dev.sysmoon.harbour.tv.everyStream
import dev.sysmoon.harbour.tv.everyGroup
import dev.sysmoon.harbour.tv.sayGoals
import dev.sysmoon.harbour.tv.support
import dev.sysmoon.harbour.tv.askAfter
import dev.sysmoon.harbour.tv.playlists
import dev.sysmoon.harbour.tv.again
import dev.sysmoon.harbour.tv.cancel
import dev.sysmoon.harbour.tv.categories
import dev.sysmoon.harbour.tv.clubs
import dev.sysmoon.harbour.tv.follow
import dev.sysmoon.harbour.tv.forget
import dev.sysmoon.harbour.tv.hidden
import dev.sysmoon.harbour.tv.hide
import dev.sysmoon.harbour.tv.inList
import dev.sysmoon.harbour.tv.order
import dev.sysmoon.harbour.tv.search
import dev.sysmoon.harbour.tv.star
import dev.sysmoon.harbour.tv.home.Bridge
import dev.sysmoon.harbour.tv.home.home
import dev.sysmoon.harbour.tv.home.setHome
import dev.sysmoon.harbour.tv.data.MqttConfig
import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.Competition
import dev.sysmoon.harbour.tv.data.StreamQuality
import dev.sysmoon.harbour.tv.data.displayName
import dev.sysmoon.harbour.tv.data.shownNumber
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

/** Something to tell whoever asked, just as it is. */
class Said(message: String) : Exception(message)

/**
 * Setting up live TV, for the phone page and the command line: everything under /api/tv. What takes a while is only begun here, and [state] says how it's going.
 */
class LiveActions {
    private val own: OwnTv get() = Hub.live.own

    fun route(path: String, o: JSONObject): JSONObject = try {
        when (path) {
            "/silo" -> silo(o)
            else -> own.ask { act(path, o) }
        }
    } catch (e: java.io.IOException) { throw Said(e.message.orEmpty()) } catch (e: IllegalArgumentException) { throw Said(tell(e)) } catch (e: IllegalStateException) { throw Said(tell(e)) }

    /** Harbour channels, for what Silo can't do: a "url" and a "pin" are to use it, and "stop" is to do without. */
    private fun silo(o: JSONObject): JSONObject {
        if (o.has("url")) kotlinx.coroutines.runBlocking { Way.begin(o.getString("url"), o.getString("pin"), only = true) }
        if (o.optBoolean("stop")) kotlinx.coroutines.runBlocking { Way.stop() }
        // There's more to say about the channels now, or less.
        if (o.has("url") || o.optBoolean("stop")) own.ask { again() }
        return own.ask { state() }
    }

    private fun tell(e: Exception) = e.message.orEmpty().ifEmpty { "That didn\u2019t work" }.replaceFirstChar { it.uppercase() }

    private suspend fun Tv.act(path: String, o: JSONObject): JSONObject {
        when (path) {
            "" -> Unit
            "/refresh" -> again()
            "/groups" -> return JSONObject().put("groups", JSONArray(everyGroup().map { JSONObject().put("name", it.name).put("count", it.count) }))
            "/channels" -> search(o.optString("q"), o.optString("group"), PAGE, o.optInt("from")).let { (total, some) -> return JSONObject().put("total", total).put("channels", JSONArray(some.map(::channel))) }
            "/channel" -> {
                val id = o.getString("id")
                if (o.has("star")) star(id, o.getBoolean("star"))
                if (o.has("hide")) hide(id, o.getBoolean("hide"))
                Hub.main.post { Hub.live.changed() }
                return JSONObject().put("channel", channel(id)?.let(::channel))
            }
            "/play" -> { val id = o.getString("id"); requireNotNull(channel(id)) { "that channel isn\u2019t here any more" }; Hub.main.post { FrontDoor.follow(Hub.app, LiveCards.CHANNEL + android.net.Uri.encode(id)) }; return JSONObject() }
            "/child" -> return kid(o)
            "/order" -> { order(o.names("ids")); Hub.main.post { Hub.live.changed() } }
            // A provider's lists just as it sends them, or what's in one, or any stream by part of its name.
            "/lists" -> return if (o.has("list")) JSONObject().put("streams", JSONArray(inList(o.getString("list")).take(MOST).map(::stream)))
                else if (o.has("q")) JSONObject().put("streams", JSONArray(if (o.getString("q").trim().length < 2) emptyList<Any>() else everyStream(o.getString("q").trim(), 100).map(::stream)))
                else JSONObject().put("lists", JSONArray(categories().map { JSONObject().put("id", it.id).put("name", it.name).put("count", it.count) }))
            "/options" -> {
                if (o.has("idle")) askAfter(o.getInt("idle"))
                if (o.has("competitions")) follow(o.names("competitions"))
                if (o.has("teams")) support(o.names("teams"))
                if (o.has("goals")) sayGoals(o.getBoolean("goals"))
                if (o.has("behind")) Live.on = o.getBoolean("behind")
                if (o.has("matches")) Hub.live.matchRow = o.getBoolean("matches")
            }
            "/home" -> setHome(broker(o, home()))
            "/home/test" -> { Bridge.test(broker(o, home())); return JSONObject().put("said", "It answered, and let this TV in") }
            "/teams" -> return JSONObject().put("teams", JSONArray(clubs().map { JSONObject().put("id", it.id).put("name", it.name) }))
            "/reminders" -> { if (o.has("cancel")) cancel(o.getString("cancel")); if (o.has("forget")) forget(o.getString("forget")); Hub.main.post { Hub.live.changed() } }
            // How Harbour channels is, and its VPN if it has one.
            "/way" -> return state().apply { if (Way.url.isNotEmpty()) put("way", kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Way.look() }.let { JSONObject().put("up", it.up).put("place", it.place).put("trouble", it.trouble).put("old", !it.tells) }) }
            else -> throw IllegalArgumentException("Unknown request")
        }
        return state()
    }

    /** What live TV is for one of the children, and changing that. With a "q" it's also the channels called something like it, and whether each is theirs. */
    private suspend fun Tv.kid(o: JSONObject): JSONObject {
        val who = requireNotNull(Hub.silo.profiles.firstOrNull { it.child && it.id == o.getString("id") }) { "that isn\u2019t a child\u2019s profile in Silo any more" }
        val theirs = theirs(who.id)
        val offered = lists().filter(Lists::sorted)
        val changes = listOf("lists", "allow", "star", "order").any(o::has)
        if (o.has("lists")) theirs.allow(if (o.isNull("lists")) null else o.names("lists").toSet(), offered.map { it.id })
        if (o.has("allow")) theirs.allow(o.getString("channel"), if (o.isNull("allow")) null else o.getBoolean("allow"))
        if (o.has("star")) theirs.star(o.getString("channel"), o.getBoolean("star"))
        if (o.has("order")) theirs.order(o.names("order"))
        if (changes) Hub.main.post { Hub.live.changed() }
        val stars = theirs.stars()
        suspend fun said(c: ChannelEntity) = theirs.has(c).let { (has, own) -> channel(c).put("star", c.id in stars).put("has", has).put("own", own) }
        val lets = theirs.lets()
        return JSONObject().put("id", who.id).put("name", who.name).put("some", lets != null)
            .put("lists", JSONArray(offered.map { JSONObject().put("id", it.id).put("name", it.name).put("count", it.count).put("on", lets == null || it.id in lets).put("young", LiveCards.forChildren(it.name)) }))
            .put("own", JSONArray(theirs.byHand().map { said(it) })).put("stars", JSONArray(theirs.favourites().map { said(it) }))
            .apply { if (o.optString("q").isNotBlank()) put("found", JSONArray(search(o.getString("q"), "", FEW, 0).second.filter { !it.hidden }.map { said(it) })) }
    }

    /** What has been typed, over what was there. A password left empty stays, but not for somewhere else. */
    private fun broker(o: JSONObject, was: MqttConfig): MqttConfig {
        val host = o.optString("host", was.host).trim()
        val on = o.optBoolean("on", was.enabled)
        require(!on || host.isNotEmpty()) { "enter the broker\u2019s address" }
        val port = o.optInt("port", was.port)
        require(port in 1..65_535) { "that isn\u2019t a port" }
        fun topic(key: String, old: String) = o.optString(key, old).trim().trim('/').ifEmpty { old }.also { t -> require(t.none { it in "+#" }) { "a topic can\u2019t have + or # in it" } }
        val user = o.optString("username", was.username).trim()
        return MqttConfig(on, host, port, user, o.optString("password").ifEmpty { if (user.isNotEmpty() && host == was.host) was.password else "" }, topic("prefix", was.discoveryPrefix), topic("base", was.baseTopic), o.optBoolean("tls", was.tls))
    }

    private suspend fun Tv.homeState() = home().let { c ->
        val link = own.controls?.bridge?.link?.value
        JSONObject().put("on", c.enabled).put("host", c.host).put("port", c.port).put("username", c.username).put("password", c.password.isNotEmpty()).put("tls", c.tls).put("prefix", c.discoveryPrefix).put("base", c.baseTopic)
            .put("up", link?.up == true).put("since", link?.since ?: 0).put("trouble", link?.trouble.orEmpty())
    }

    private fun JSONObject.names(key: String) = optJSONArray(key).let { a -> if (a == null) emptyList() else List(a.length()) { a.getString(it) } }

    private fun channel(c: ChannelEntity) = JSONObject().put("id", c.id).put("name", c.displayName).put("number", c.shownNumber).put("group", c.groupTitle).put("star", c.favourite).put("hide", c.hidden).put("streams", c.streamCount)
    /** Exactly that one, which is what a provider's own list is for. */
    private fun stream(c: ChannelEntity) = JSONObject().put("id", Tv.EXACTLY + c.id).put("name", c.name).put("group", c.groupTitle).put("quality", StreamQuality.parse(c.name).label).put("spare", c.primaryId != null).put("hide", c.hidden)

    private suspend fun Tv.state(): JSONObject {
        val now = guide.underway()
        val from = playlists().firstOrNull()
        val chosen = settings.competitions()
        return JSONObject()
            .put("tv", ThisTv.name).put("stage", own.stage.name)
            .put("busy", !now.none)
            .put("count", from?.channelCount ?: 0).put("at", from?.lastRefreshed)
            .put("options", JSONObject().put("idle", settings.idleStopHours()).put("behind", Live.on))
            .put("football", JSONObject().put("goals", settings.goalAlerts.first()).put("row", Hub.live.matchRow).put("teams", JSONArray(settings.myTeams.first())).put("competitions", JSONArray(Competition.entries.map { JSONObject().put("id", it.name).put("label", it.label).put("area", it.area.label).put("on", it.name in chosen) })))
            .put("mine", JSONArray(favourites().map(::channel))).put("hidden", JSONArray(hidden().map(::channel)))
            .put("children", JSONArray(Hub.silo.profiles.filter { it.child }.map { JSONObject().put("id", it.id).put("name", it.name).put("some", own.limited(it.id)) }))
            .put("reminders", JSONArray(reminders.all().map { JSONObject().put("key", it.key).put("title", it.title).put("channel", it.channelName).put("start", it.start).put("every", it.rule != null) }))
            .put("rules", JSONArray(rules.all().map { JSONObject().put("key", it.key).put("title", it.title).put("channel", it.channelName) }))
            .put("home", homeState())
            // How getting them from Silo is going, and where the rest of what there is to know about them comes from.
            .put("silo", JSONObject().put("ready", Hub.silo.ready).put("vpn", Way.on).put("far", Way.url).put("trouble", own.trouble)
                .put("none", JSONArray(settings.given().let { given -> Hub.silo.profiles.filter { it.child && given[it.id].isNullOrEmpty() }.map { it.name } })))
    }

    private companion object {
        const val PAGE = 100
        /** Enough to find one by its name. */
        const val FEW = 30
        const val MOST = 1_000
    }
}
