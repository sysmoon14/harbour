package dev.sysmoon.harbour.setup

import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.bg.Live
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.link.Follow
import dev.sysmoon.harbour.link.FrontDoor
import dev.sysmoon.harbour.link.OwnTv
import dev.sysmoon.harbour.link.SiloAsks
import dev.sysmoon.harbour.link.Way
import dev.sysmoon.harbour.tv.Adopted
import dev.sysmoon.harbour.tv.Backup
import dev.sysmoon.harbour.tv.GuideJobs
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
import dev.sysmoon.harbour.tv.net.No
import dev.sysmoon.harbour.tv.net.SiloTv
import dev.sysmoon.harbour.tv.adopt
import dev.sysmoon.harbour.tv.again
import dev.sysmoon.harbour.tv.before
import dev.sysmoon.harbour.tv.cancel
import dev.sysmoon.harbour.tv.categories
import dev.sysmoon.harbour.tv.clubs
import dev.sysmoon.harbour.tv.export
import dev.sysmoon.harbour.tv.follow
import dev.sysmoon.harbour.tv.forget
import dev.sysmoon.harbour.tv.hidden
import dev.sysmoon.harbour.tv.hide
import dev.sysmoon.harbour.tv.inList
import dev.sysmoon.harbour.tv.laySky
import dev.sysmoon.harbour.tv.lookAtSky
import dev.sysmoon.harbour.tv.mergeDuplicates
import dev.sysmoon.harbour.tv.needsLogin
import dev.sysmoon.harbour.tv.order
import dev.sysmoon.harbour.tv.placeSky
import dev.sysmoon.harbour.tv.remove
import dev.sysmoon.harbour.tv.save
import dev.sysmoon.harbour.tv.search
import dev.sysmoon.harbour.tv.star
import dev.sysmoon.harbour.tv.undo
import dev.sysmoon.harbour.tv.useFeeds
import dev.sysmoon.harbour.tv.useGroups
import dev.sysmoon.harbour.tv.useSportsGuides
import dev.sysmoon.harbour.tv.home.Bridge
import dev.sysmoon.harbour.tv.home.home
import dev.sysmoon.harbour.tv.home.setHome
import dev.sysmoon.harbour.tv.data.BbcIplayer
import dev.sysmoon.harbour.tv.data.MqttConfig
import dev.sysmoon.harbour.tv.data.ChannelEntity
import dev.sysmoon.harbour.tv.data.Competition
import dev.sysmoon.harbour.tv.data.SkyLineup
import dev.sysmoon.harbour.tv.data.SourceEntity
import dev.sysmoon.harbour.tv.data.SourceType
import dev.sysmoon.harbour.tv.data.StreamQuality
import dev.sysmoon.harbour.tv.data.displayName
import dev.sysmoon.harbour.tv.data.shownNumber
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

/** Something to tell whoever asked, just as it is. */
class Said(message: String) : Exception(message)

/**
 * Setting up live TV, for the phone page and the command line: everything under /api/tv. Logins go in and never come out, but for a
 * backup that was asked for with them. What takes a while is only begun here, and [state] says how it's going.
 */
class LiveActions {
    private val own: OwnTv get() = Hub.live.own

    fun route(path: String, o: JSONObject): JSONObject = try {
        when (path) {
            // Asked by another TV, and not by a phone.
            "/meet" -> JSONObject().put("token", Follow.welcome(o.getString("name"))).put("name", Follow.name).put("playlists", own.ask { playlists().size })
            // Whether the channels are Silo's or the playlists' is settled before there's either of them to ask.
            "/silo" -> silo(o)
            else -> own.ask { act(path, o) }
        }
    } catch (e: java.io.IOException) { throw Said(e.message.orEmpty()) } catch (e: IllegalArgumentException) { throw Said(tell(e)) } catch (e: IllegalStateException) { throw Said(tell(e)) }

    /**
     * Has the channels come "on" from Silo, or from the playlists here again. With neither it only says what Silo has for whoever is here, before anything is changed.
     * A "url" and a "pin" are those of Harbour channels, for what Silo can't do, and "stop" is to do without that.
     */
    private fun silo(o: JSONObject): JSONObject {
        if (o.has("url")) kotlinx.coroutines.runBlocking { Way.begin(o.getString("url"), o.getString("pin"), only = true) }
        if (o.optBoolean("stop")) kotlinx.coroutines.runBlocking { Way.stop() }
        if (o.has("on") && !o.getBoolean("on")) Hub.live.from(silo = false)
        // There's more to say about the channels now, or less.
        else if (own.fromSilo) { if (o.has("url") || o.optBoolean("stop")) own.ask { again() } }
        else {
            val asks = SiloAsks(Hub.silo)
            val silo = SiloTv(asks)
            require(Hub.silo.ready) { "sign this TV in to Silo first" }
            val who = requireNotNull(silo.whose) { "choose who\u2019s watching on the TV first, and enter their PIN if they have one" }
            val (all, children) = kotlinx.coroutines.runBlocking {
                try {
                    val can = silo.can(who)
                    require(can.live) { if (can.state == "disabled") "live TV is turned off in Silo" else "this Silo has no live TV" }
                    silo.channels(who) to Hub.silo.profiles.filter { it.child }.map { it to if (it.id in asks.children) silo.channels(it.id).size else null }
                } catch (e: No) { throw IllegalArgumentException(if (e.code == 404 || e.code == 501) "this Silo has no live TV" else "Silo wouldn\u2019t say what channels you have") }
            }
            require(all.isNotEmpty()) { "Silo hasn\u2019t given you any channels" }
            val way = if (Way.url.isEmpty()) null else Way.look()
            if (!o.optBoolean("on")) return JSONObject().put("channels", all.size).put("numbered", all.count { it.number != null }).put("far", way != null && way.tells).put("old", way?.tells == false)
                .put("children", JSONArray(children.map { (c, n) -> JSONObject().put("name", c.name).put("channels", n ?: JSONObject.NULL) }))
            require(way?.tells != false) { "update the Harbour channels container first" }
            // The other TV's playlists would be of no use to this one.
            if (Follow.url.isNotEmpty()) Follow.stop()
            Hub.live.from(silo = true)
        }
        return own.ask { state() }
    }

    private fun tell(e: Exception) = e.message.orEmpty().ifEmpty { "That didn\u2019t work" }.replaceFirstChar { it.uppercase() }

    private suspend fun Tv.act(path: String, o: JSONObject): JSONObject {
        when (path) {
            "" -> lookAtSky()
            "/source" -> {
                fun said(key: String) = if (o.isNull(key)) null else o.optString(key)
                // A link with a login in it isn't shown, so left empty it stays as it was.
                val old = playlists().firstOrNull { it.id == o.optLong("id") }
                fun kept(typed: String?, was: String?) = if (typed.isNullOrBlank() && was != null && Backup.carriesLogin(was)) was else typed
                save(SourceEntity(id = o.optLong("id"), name = o.getString("name"), type = SourceType.valueOf(o.getString("type")), url = kept(o.optString("url"), old?.url).orEmpty(), username = said("username"),
                    password = said("password"), epgUrl = kept(said("epgUrl"), old?.epgUrl), refreshHours = o.optInt("hours", 12)))
            }
            "/source/remove" -> remove(o.getLong("id"))
            "/source/refresh" -> again(if (o.has("id")) o.getLong("id") else null)
            // Every group there is, or which of them to use and which have a list of their own.
            "/groups" -> {
                if (o.has("use")) useGroups(o.names("use").toSet(), o.names("own").toSet())
                val hidden = settings.hiddenGroups()
                val extra = settings.skyExtraGroups()
                return JSONObject().put("sky", settings.skyLayout()).put("groups", JSONArray(everyGroup().map { JSONObject().put("name", it.name).put("count", it.count).put("use", it.name !in hidden).put("own", it.name in extra) }))
            }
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
            "/sky" -> laySky(o.getBoolean("on"), o.optInt("region"))
            "/sky/pick" -> placeSky(o.getInt("number"), if (o.isNull("id")) null else o.getString("id"))
            "/options" -> {
                if (o.has("merge")) mergeDuplicates(o.getBoolean("merge"))
                if (o.has("sports")) useSportsGuides(o.getBoolean("sports"))
                if (o.has("feeds")) useFeeds(o.names("feeds"))
                if (o.has("idle")) askAfter(o.getInt("idle"))
                if (o.has("competitions")) follow(o.names("competitions"))
                if (o.has("teams")) support(o.names("teams"))
                if (o.has("goals")) sayGoals(o.getBoolean("goals"))
                if (o.has("behind")) Live.on = o.getBoolean("behind")
                if (o.has("matches")) Hub.live.matchRow = o.getBoolean("matches")
            }
            "/home" -> setHome(broker(o, home()))
            "/home/test" -> { Bridge.test(broker(o, home())); return JSONObject().put("said", "It answered, and let this TV in") }
            "/gaps" -> guide.start(GuideJobs(gaps = true))
            "/teams" -> return JSONObject().put("teams", JSONArray(clubs().map { JSONObject().put("id", it.id).put("name", it.name) }))
            "/reminders" -> { if (o.has("cancel")) cancel(o.getString("cancel")); if (o.has("forget")) forget(o.getString("forget")); Hub.main.post { Hub.live.changed() } }
            "/backup" -> return JSONObject(Backup.write(export(Follow.name, logins = o.optBoolean("logins"))))
            "/restore" -> {
                val setup = o.getJSONObject("setup")
                // Any file at all would otherwise pass for a set-up with nothing in it.
                val e = runCatching { Backup.read(setup.toString()) }.getOrNull()?.takeIf { setup.has("sources") }
                return done(adopt(requireNotNull(e) { "that isn\u2019t a backup of live TV" }))
            }
            "/undo" -> return done(undo())
            "/follow" -> when {
                o.has("url") -> Follow.begin(this, o.getString("url"), o.getString("pin"))
                o.optBoolean("stop") -> Follow.stop()
                o.optBoolean("now") -> Follow.look(this)
            }
            // The VPN in Harbour channels: to go through it, or not, or how that's going.
            "/vpn" -> {
                if (o.has("url")) Way.begin(o.getString("url"), o.getString("pin")) else if (o.optBoolean("stop")) Way.stop()
                return state().apply { if (Way.url.isNotEmpty()) put("way", kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Way.look() }.let { JSONObject().put("up", it.up).put("place", it.place).put("trouble", it.trouble).put("old", !it.tells) }) }
            }
            "/followers" -> Follow.dismiss(o.getString("remove"))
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

    /** A link, unless it has a login in it: then only that there is one. */
    private fun JSONObject.shown(key: String, kept: String, url: String?) = (url != null && Backup.carriesLogin(url)).let { put(key, if (it) "" else url.orEmpty()).put(kept, it) }

    private fun done(a: Adopted) = own.ask { state() }.put("did", listOfNotNull(
        if (a.playlists == 1) "One playlist is set up here" else "${a.playlists} playlists are set up here",
        if (a.loading > 0) "its channels are on their way".let { if (a.loading > 1) "their channels are on their way" else it } else null,
        if (a.removed > 0) "${a.removed} that ${if (a.removed == 1) "was" else "were"} here before ${if (a.removed == 1) "has" else "have"} gone" else null,
    ).joinToString(", ") + "." + if (a.needLogin.isEmpty()) "" else " Enter the link or login for ${a.needLogin.joinToString(" and ")} to go on.")

    private fun channel(c: ChannelEntity) = JSONObject().put("id", c.id).put("name", c.displayName).put("number", c.shownNumber).put("group", c.groupTitle).put("star", c.favourite).put("hide", c.hidden).put("streams", c.streamCount)
    /** Exactly that one, which is what a provider's own list is for. */
    private fun stream(c: ChannelEntity) = JSONObject().put("id", Tv.EXACTLY + c.id).put("name", c.name).put("group", c.groupTitle).put("quality", StreamQuality.parse(c.name).label).put("spare", c.primaryId != null).put("hide", c.hidden)

    private suspend fun Tv.state(): JSONObject {
        val now = guide.underway()
        val next = guide.waiting()
        val report = repository.skyReport
        val gaps = repository.gapReport
        val before = before()
        val chosen = settings.competitions()
        return JSONObject()
            .put("tv", Follow.name).put("stage", own.stage.name)
            .put("busy", !now.none)
            .put("sources", JSONArray(playlists().map { s ->
                JSONObject().put("id", s.id).put("name", s.name).put("type", s.type.name).shown("url", "kept", s.url).put("username", s.username).put("password", !s.password.isNullOrEmpty()).shown("epgUrl", "epgKept", s.epgUrl).put("hours", s.refreshHours)
                    .put("at", s.lastRefreshed).put("error", s.lastError).put("count", s.channelCount).put("needs", s.needsLogin).put("busy", s.id in now.sources || s.id in now.guides).put("waiting", s.id in next.sources || s.id in next.guides)
            }))
            .put("regions", JSONArray(BbcIplayer.REGIONS.values.map { JSONObject().put("id", it.id).put("label", it.label) }))
            .put("sky", JSONObject().put("on", settings.skyLayout()).put("region", settings.skyRegion()).put("regions", JSONArray(SkyLineup.REGIONS.map { (id, name) -> JSONObject().put("id", id).put("label", name) }))
                .put("matched", report?.matched ?: 0).put("total", report?.total ?: 0).put("error", report?.error).put("busy", now.sky || now.sources.isNotEmpty())
                .put("missing", JSONArray(report?.unmatched.orEmpty().map { JSONObject().put("number", it.number).put("title", it.title).put("section", it.section) }))
                .put("notes", JSONArray(report?.notes.orEmpty().map { JSONObject().put("number", it.number).put("title", it.title).put("channel", it.channel).put("how", it.how) }))
                .put("picked", JSONArray(settings.skyOverrides().keys.sorted())))
            .put("options", JSONObject().put("merge", settings.mergeDuplicates()).put("sports", settings.sportsGuides()).put("feeds", JSONArray(settings.backupEpgUrls())).put("idle", settings.idleStopHours()).put("behind", Live.on))
            .put("gaps", JSONObject().put("busy", now.gaps || now.sources.isNotEmpty()).apply { if (gaps != null) put("missing", gaps.missing).put("sky", gaps.fromSky).put("feeds", gaps.fromBackup).put("sports", gaps.fromSportsGuides).put("errors", JSONArray(gaps.errors)).put("at", gaps.at) })
            .put("football", JSONObject().put("goals", settings.goalAlerts.first()).put("row", Hub.live.matchRow).put("teams", JSONArray(settings.myTeams.first())).put("competitions", JSONArray(Competition.entries.map { JSONObject().put("id", it.name).put("label", it.label).put("area", it.area.label).put("on", it.name in chosen) })))
            .put("mine", JSONArray(favourites().map(::channel))).put("hidden", JSONArray(hidden().map(::channel)))
            .put("children", JSONArray(Hub.silo.profiles.filter { it.child }.map { JSONObject().put("id", it.id).put("name", it.name).put("some", own.limited(it.id)) }))
            .put("reminders", JSONArray(reminders.all().map { JSONObject().put("key", it.key).put("title", it.title).put("channel", it.channelName).put("start", it.start).put("every", it.rule != null) }))
            .put("rules", JSONArray(rules.all().map { JSONObject().put("key", it.key).put("title", it.title).put("channel", it.channelName) }))
            .put("home", homeState())
            .put("vpn", if (Way.on) Way.url else "")
            // Whose channels these are, and where the rest of what there is to know about them comes from.
            .put("silo", JSONObject().put("on", own.fromSilo).put("ready", Hub.silo.ready).put("far", Way.url).put("trouble", if (own.fromSilo) own.trouble else "")
                .put("none", JSONArray(if (own.fromSilo) settings.given().let { given -> Hub.silo.profiles.filter { it.child && given[it.id].isNullOrEmpty() }.map { it.name } } else emptyList<String>())))
            .put("undo", before?.let { JSONObject().put("at", it.at).put("from", it.from) })
            .put("follow", JSONObject().put("name", Follow.leader).put("url", Follow.url).put("at", Follow.at).put("trouble", Follow.trouble).put("followers", JSONArray(Follow.followers.map { JSONObject().put("id", it.id).put("name", it.name) })))
    }

    private companion object {
        const val PAGE = 100
        /** Enough to find one by its name. */
        const val FEW = 30
        const val MOST = 1_000
    }
}
