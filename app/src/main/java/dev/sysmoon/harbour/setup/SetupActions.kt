package dev.sysmoon.harbour.setup

import android.graphics.Bitmap
import android.os.Build
import android.os.Looper
import android.util.Base64
import dev.sysmoon.harbour.BuildConfig
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.RemoteService
import dev.sysmoon.harbour.bg.Habits
import dev.sysmoon.harbour.bg.Idle
import dev.sysmoon.harbour.bg.Live
import dev.sysmoon.harbour.bg.Mode
import dev.sysmoon.harbour.core.address
import dev.sysmoon.harbour.core.Caller
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Dawn
import dev.sysmoon.harbour.core.Face
import dev.sysmoon.harbour.core.Faces
import dev.sysmoon.harbour.core.Fame
import dev.sysmoon.harbour.core.GamingPc
import dev.sysmoon.harbour.core.HeadStart
import dev.sysmoon.harbour.core.House
import dev.sysmoon.harbour.core.Idling
import dev.sysmoon.harbour.core.Rewind
import dev.sysmoon.harbour.core.Notice
import dev.sysmoon.harbour.core.SceneKind
import dev.sysmoon.harbour.core.Tag
import dev.sysmoon.harbour.link.FrontDoor
import dev.sysmoon.harbour.link.HttpFailure
import dev.sysmoon.harbour.link.ImmichLink
import dev.sysmoon.harbour.link.Net
import dev.sysmoon.harbour.link.SiloLink
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** Everything set-up can do, for the phone page and the command line alike. Saved tokens never come back out. */
class SetupActions(private val closed: () -> Boolean) {
    @Volatile private var code: SiloLink.Code? = null

    private val live = LiveActions()
    /** What the last look for a gaming PC turned up. */
    @Volatile private var pcs = emptyList<GamingPc>()

    fun route(path: String, o: JSONObject): JSONObject {
        if (path == "/api/tv" || path.startsWith("/api/tv/")) return live.route(path.removePrefix("/api/tv"), o)
        when (path) {
            // Asked every few seconds while the page is open, so a run that had to wait for another to stop gets its turn.
            "/api/state" -> Hub.backdrops.refill(closed)
            "/api/house" -> {
                val url = address(o.getString("url"))
                // A saved token is only ever used with the address it was saved for.
                val token = o.optString("token").trim().ifEmpty { if (url == Hub.prefs.getString("ha.url", "")) Hub.prefs.getString("ha.token", "").orEmpty() else "" }
                val found = Hub.house.choices(url, token)
                val before = Hub.prefs.getString("ha.url", "")
                Hub.prefs.edit().putString("ha.url", url).putString("ha.token", token).apply()
                // Another house has its own weather, and doesn't know this TV.
                if (url != before) Hub.prefs.edit().remove("ha.weather").remove("ha.post").remove("ha.postName").putBoolean("ha.told", false).apply()
                // It may have been turned away with the old token, and stopped asking.
                Hub.main.post { Hub.house.restart() }
                return found
            }
            // With the token this TV already has, so the rest of the page can fill itself in.
            "/api/house/look" -> return Hub.house.choices()
            "/api/room" -> {
                val chips = o.getJSONArray("chips").let { a -> List(a.length()) { a.getString(it) } }.filter { House.ENTITY.matches(it) }.take(House.MAX_CHIPS)
                Hub.prefs.edit().putString("ha.room", o.getString("room")).putString("ha.chips", chips.joinToString(",")).apply()
                Hub.main.post { Hub.house.restart() }
            }
            "/api/cameras" -> {
                val e = Hub.prefs.edit()
                o.optJSONArray("cameras")?.let { a -> e.putString("ha.cameras", List(a.length()) { a.getString(it) }.filter { it.startsWith("camera.") && House.ENTITY.matches(it) }.take(House.MAX_CAMERAS).joinToString(",")) }
                o.optJSONArray("callers")?.let { a -> e.putString("ha.callers", Caller.json(List(a.length()) { a.getJSONObject(it) }.mapNotNull(Caller::of))) }
                e.apply()
                Hub.main.post { Hub.house.restart() }
            }
            "/api/dims" -> o.getString("light").takeIf { it.startsWith("light.") && House.ENTITY.matches(it) }?.let { light -> onMain { Hub.house.dims(light, o.getBoolean("on")) } }
            // Cards for a reader by the TV. Only what is sent is changed.
            "/api/cards" -> onMain {
                val t = Hub.tags
                fun said(key: String) = if (o.has(key)) o.getString(key) else null
                val cards = o.optJSONArray("cards")?.let { Tag.list(it.toString()) } ?: said("remove")?.let { id -> t.all.filter { it.id != id } }
                t.change(cards, if (o.has("on")) o.getBoolean("on") else null, said("who"), said("unless"), said("reader"), if (o.has("wait")) o.getInt("wait") else null)
            }
            // Just as it would look, but nobody has to go outside.
            "/api/callers/test" -> Caller.of(o)?.let { c -> onMain { Hub.say(Notice.of(c)) } }
            // Empty means none at all.
            "/api/weather" -> o.getString("entity").takeIf { it.isEmpty() || it.startsWith("weather.") && House.ENTITY.matches(it) }?.let {
                Hub.prefs.edit().putString("ha.weather", it).apply()
                Hub.main.post { Hub.house.restart() }
            }
            "/api/notices" -> Hub.house.tell(o.getBoolean("on"))
            "/api/notices/test" -> Hub.main.post { Hub.say(Notice("Hello from Harbour", "Notifications look like this.", "harbour.test")) }
            "/api/people" -> {
                val e = Hub.prefs.edit()
                if (o.has("ask")) e.putBoolean("who.ask", o.getBoolean("ask"))
                if (o.has("only")) e.putBoolean("child.only", o.getBoolean("only"))
                e.apply()
                Hub.main.post(Hub::changed)
            }
            "/api/silo" -> {
                val c = Hub.silo.begin(address(o.getString("url")))
                code = c
                Hub.silo.note("")
                Thread({
                    val why = try { Hub.silo.finish(c) { code === c } } catch (e: Exception) { "Silo's answer didn't make sense (${e.message})" }
                    if (code === c) { code = null; if (why != null) Hub.silo.note("That sign-in didn't go through: $why") }
                }, "silo sign-in").start()
            }
            // How films play on this TV.
            "/api/direct" -> {
                o.optInt("rewind", -1).takeIf { it in Rewind.ALL }?.let { Hub.silo.player.rewind = it }
                o.optInt("lead", -1).takeIf { it in HeadStart.ALL }?.let { Hub.silo.player.lead = it }
                if (o.has("said")) Hub.silo.player.said = o.getBoolean("said")
            }
            "/api/profile" -> o.getString("id").let { id -> Hub.main.post { Hub.silo.choose(id) } }
            "/api/backgrounds" -> Hub.prefs.edit().putString("bg.mode", Mode.valueOf(o.getString("mode")).name).putBoolean("bg.slow", false).apply().also { Hub.backdrops.askAgain(); Hub.main.post(Hub::changed) }
            // What the home screen does by itself.
            "/api/habits" -> onMain {
                Habits.change(
                    art = Idling.Art.entries.firstOrNull { it.name == o.optString("art") } ?: Habits.art,
                    aside = o.optInt("aside", -1).takeIf { it in Idling.ASIDE } ?: Habits.aside,
                    away = o.optInt("away", -1).takeIf { it in Idling.AWAY } ?: Habits.away)
            }
            "/api/rest" -> { check(Hub.onRest != null) { "the TV isn't on Harbour's home screen" }; Hub.main.post { Hub.onRest?.invoke() } }
            "/api/keep" -> onMain { SetupPage.keep(o.getBoolean("on")) }
            "/api/apps" -> return onMain { Hub.apps.everything().sortedBy { it.title.lowercase() } }.let { all -> JSONObject().put("apps", JSONArray(all.map { JSONObject().put("id", it.id).put("name", it.title).put("chosen", Hub.apps.chosen(it.id) != null) })) }
            "/api/apps/pack" -> {
                val id = o.getString("id")
                require(id.isEmpty() || Hub.packs.all.any { it.id == id }) { "that pack isn't on this TV" }
                onMain { Hub.apps.wear(id) }
            }
            // Pictures for one app, small, each with the name that chooses it.
            "/api/apps/pictures" -> {
                val app = app(o)
                return JSONObject().put("pictures", JSONArray(Hub.packs.faces(app, o.optString("find").take(60)).mapNotNull { f ->
                    runCatching { JSONObject().put("face", f).put("name", Face.packed(f)?.picture.orEmpty().replace('_', ' ')).put("picture", small(Hub.art.worn(f))) }.getOrNull()
                }))
            }
            // Empty for the app's own picture, and nothing at all to go with the rest.
            "/api/apps/face" -> {
                val app = app(o)
                val face = if (o.has("face")) o.getString("face") else null
                require(face.isNullOrEmpty() || Face.packed(face)?.let { p -> Hub.packs.all.any { it.id == p.pack } } == true) { "that picture isn't on this TV" }
                onMain { Hub.apps.wear(app.id, face) }
            }
            "/api/apps/upload" -> {
                val app = app(o)
                val face = Hub.apps.take(app.id, Base64.decode(o.getString("picture").substringAfter(','), Base64.DEFAULT))
                onMain { Hub.apps.wear(app.id, face) }
            }
            "/api/updates" -> {
                if (o.has("early")) Hub.prefs.edit().putBoolean("update.early", o.getBoolean("early")).apply()
                Hub.main.post { Hub.updates.look(now = true) }
            }
            // A gaming PC. The PIN is shown here as well as being asked for there, as this phone may well be where they type it.
            "/api/games/find" -> {
                val at = o.optString("address").trim().removePrefix("https://").removePrefix("http://").trimEnd('/')
                pcs = Hub.games.find(at)
                check(pcs.isNotEmpty() || at.isEmpty()) { "nothing with Rubylight or Sunshine on it answered at $at" }
            }
            "/api/games/pair" -> checkNotNull(pcs.firstOrNull { it.id == o.getString("id") }) { "that PC isn't there any more" }.let { pc -> onMain { Hub.games.pair(pc) {} } }
            "/api/games/stop" -> onMain { Hub.games.stop() }
            "/api/games/forget" -> onMain { Hub.games.forget() }
            "/api/games/child" -> onMain { Hub.games.forChild = o.getBoolean("on") }
            // Everybody signs in as themselves, so their music is theirs. "" is everyone, on a TV without Silo.
            "/api/music" -> {
                val who = o.getString("who")
                val name = o.optString("name").trim()
                val token = o.optString("token").trim()
                if (singers().none { it.first == who }) throw Said("That profile isn't on this TV")
                if (token.isEmpty() && name.isEmpty()) throw Said("Enter a name and password, or a token")
                try { Hub.music.join(o.getString("url"), who, name, o.optString("password"), token) } catch (e: IOException) { throw Said(e.message.orEmpty()) }
                // It's told on the main thread, and has a moment to get through, so the page needn't say it isn't answering.
                for (n in 1..30) if (onMain { Hub.music.up }) break else Thread.sleep(100)
            }
            "/api/music/look" -> return JSONObject().put("url", Hub.music.nearby())
            "/api/music/leave" -> o.getString("who").let { who -> onMain { Hub.music.leave(who, o.optString("user").ifEmpty { null }) } }
            "/api/immich" -> return Hub.immich.connect(o.getString("url"), o.optString("key").trim())
            // So the page can say what there is without being given the key again.
            "/api/immich/look" -> return Hub.immich.choices()
            "/api/photos" -> {
                Hub.immich.choose(o.getJSONArray("picks").let { a -> List(a.length()) { a.getString(it) } })
                changePhotos()
            }
            // Nothing for none. Asked something first, so a wrong address is found out here and not during a film.
            "/api/faces" -> {
                val url = Faces.address(o.getString("url"))
                if (url.isNotEmpty()) check(runCatching { Net.text("$url/ping", follow = false).trim() }.getOrElse { throw IllegalStateException("nothing answered at $url") } == "pong") { "that isn't Immich's face matcher" }
                Hub.silo.player.faces = url
            }
            // Tried first, as above. Nothing for none.
            "/api/tmdb" -> {
                val typed = o.getString("key").trim()
                val key = if (typed.isEmpty()) "" else checkNotNull(Fame.key(typed)) { "that doesn't look like TMDB's API Key or its API Read Access Token" }
                if (key.isNotEmpty()) try { Net.json(Fame.address("/configuration", key), Fame.headers(key)) } catch (e: HttpFailure) {
                    throw IllegalStateException(if (e.code == 401) "TMDB doesn't know that one. Copy it again from Settings, API" else "TMDB answered ${e.code}")
                } catch (e: IOException) { throw IllegalStateException("TMDB isn't answering") }
                Hub.silo.player.tmdb = key
            }
            // Tried first, as above.
            "/api/scryer" -> Hub.leaving.connect(o.getString("url"), o.optString("key").trim())
            "/api/scryer/forget" -> onMain { Hub.leaving.forget() }
            "/api/immich/forget" -> { Hub.immich.forget(); changePhotos() }
            "/api/idle" -> { Hub.prefs.edit().putString("bg.idle", Idle.valueOf(o.getString("mode")).name).apply(); Hub.backdrops.askAgain() }
            else -> throw IllegalArgumentException("Unknown request")
        }
        return state()
    }

    private fun app(o: JSONObject) = o.getString("app").let { id -> checkNotNull(onMain { Hub.apps.everything().firstOrNull { it.id == id } }) { "that app isn't on this TV" } }
    private fun small(b: Bitmap) = ByteArrayOutputStream().also { Bitmap.createScaledBitmap(b, 192, 108, true).compress(Bitmap.CompressFormat.JPEG, 82, it) }.let { "data:image/jpeg;base64," + Base64.encodeToString(it.toByteArray(), Base64.NO_WRAP) }

    /** On the main thread, which is where the rows live, and done by the time this returns: the answer says what is so now. */
    private fun <T> onMain(ask: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return ask()
        return FutureTask(ask).also { Hub.main.post(it) }.get(10, TimeUnit.SECONDS)
    }

    /** Off the TV first, so nothing you just unpicked can still appear. */
    private fun changePhotos() {
        Hub.backdrops.changeOwn()
        Hub.backdrops.refill(closed)
    }

    private fun choices(all: List<Pair<Any, String>>) = JSONArray(all.map { (id, label) -> JSONObject().put("id", id).put("label", label) })

    /** Who could have music here. A child's profile never does. */
    private fun singers() = if (Hub.silo.profiles.isEmpty()) listOf("" to "Everyone") else Hub.silo.profiles.filter { !it.child }.map { it.id to it.name }

    private fun state(): JSONObject {
        val scenes = Hub.backdrops.ready
        val c = code
        return JSONObject()
            .put("tv", Build.MODEL)
            .put("home", RemoteService.running).put("kept", SetupPage.kept)
            .put("habits", JSONObject().put("art", Habits.art.name).put("arts", choices(Idling.Art.entries.map { it.name to it.label })).put("aside", Habits.aside).put("asides", choices(Idling.ASIDE.map { it to Idling.seconds(it) }))
                .put("away", Habits.away).put("aways", choices(Idling.AWAY.map { it to Idling.minutes(it) })))
            .put("icons", JSONObject().put("pack", Hub.apps.pack).put("packs", choices(Hub.packs.all.map { it.id to it.label })))
            .put("version", BuildConfig.VERSION_NAME).put("newer", Hub.updates.ready?.version).put("early", Hub.updates.early).put("front", FrontDoor.ours(Hub.app))
            .put("house", JSONObject().put("url", Hub.prefs.getString("ha.url", "")).put("token", !Hub.prefs.getString("ha.token", "").isNullOrEmpty()).put("room", Hub.house.room).put("chips", JSONArray(Hub.house.ids)).put("most", House.MAX_CHIPS)
                .put("cameras", JSONArray(Hub.house.cameras)).put("mostCameras", House.MAX_CAMERAS).put("callers", JSONArray(Hub.house.callers.map { it.json() }))
                .put("plain", JSONArray(Hub.house.plain)).put("weather", Hub.prefs.getString("ha.weather", "")).put("told", Hub.house.told).put("deaf", Hub.house.deaf).put("action", Hub.house.action).put("trouble", Hub.house.trouble))
            .put("silo", JSONObject().put("url", c?.at ?: Hub.silo.base).put("ready", Hub.silo.ready).put("code", c?.shown).put("link", c?.link).put("last", Hub.prefs.getString("silo.last", "")).put("tmdb", Hub.silo.player.tmdb.isNotEmpty())
                .put("rewind", Hub.silo.player.rewind).put("rewinds", choices(Rewind.ALL.map { it to Rewind.said(it) })).put("lead", Hub.silo.player.lead).put("leads", choices(HeadStart.ALL.map { it to HeadStart.said(it) })).put("said", if (Hub.silo.player.says) Hub.silo.player.said else null)
                .put("ask", Hub.prefs.getBoolean("who.ask", true)).put("only", Hub.prefs.getBoolean("child.only", false)).put("rows", JSONArray(Hub.shelves[Hub.LIBRARY].filter { it.id != Hub.CARRY_ON }.map { "${it.title} (${it.cards.size})" })).put("carry", Hub.carry.sumOf { it.cards.size })
                .put("profile", Hub.silo.profile?.id).put("profiles", JSONArray().apply { Hub.silo.profiles.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("pin", it.pin).put("child", it.child)) } }))
            .put("cards", JSONObject().put("on", Hub.tags.on).put("who", Hub.tags.who?.id).put("unless", Hub.tags.unless).put("reader", Hub.tags.reader).put("wait", Hub.tags.wait).put("waits", choices(Dawn.ALL.map { it to Dawn.said(it) }))
                .put("all", JSONArray(Hub.tags.all.map { JSONObject().put("id", it.id).put("title", it.card?.title ?: it.plays).put("how", if (!it.show) "" else if (it.next) "The next episode" else "Any episode") })))
            .put("backgrounds", JSONObject().put("mode", Hub.prefs.getString("bg.mode", Mode.MIX.name)).put("slow", Hub.prefs.getBoolean("bg.slow", false))
                .put("note", listOf(SceneKind.PHOTO, SceneKind.AERIAL).mapNotNull { Hub.prefs.getString("bg.note.$it", null) }.joinToString(". "))
                .put("photos", scenes.count { it.kind == SceneKind.PHOTO }).put("aerials", scenes.count { it.kind == SceneKind.AERIAL })
                .put("modes", JSONArray().apply { Mode.entries.forEach { put(JSONObject().put("id", it.name).put("label", it.label)) } }))
            .put("immich", JSONObject().put("url", Hub.immich.url).put("key", Hub.immich.connected).put("picks", JSONArray(Hub.immich.picks)).put("most", ImmichLink.MAX_PICKS)
                .put("photos", scenes.count { it.kind == SceneKind.OWN }).put("note", Hub.prefs.getString("bg.note.OWN", ""))
                .put("faces", Hub.silo.player.faces).put("mode", (Hub.prefs.getString("bg.idle", null) ?: Idle.OWN.name)).put("modes", JSONArray().apply { Idle.entries.forEach { put(JSONObject().put("id", it.name).put("label", it.label)) } }))
            .put("games", Hub.games.run { JSONObject().put("name", pc?.name).put("known", known).put("awake", awake).put("count", games.count { it.ready }).put("all", games.size).put("pin", pin).put("to", pairing?.name).put("page", pairing?.let { "https://${it.address}:${it.port + 1}/pin" }).put("trouble", trouble).put("child", forChild)
                .put("found", JSONArray(pcs.map { JSONObject().put("id", it.id).put("name", it.name).put("address", it.address) })) })
            .put("music", Hub.music.run { JSONObject().put("url", url).put("up", up).put("note", trouble).put("called", called()).put("people", JSONArray(singers().map { (id, name) -> JSONObject().put("id", id).put("name", name).put("as", JSONArray(known(id).map { (user, by) -> JSONObject().put("user", user).put("name", by) })) })) })
            .put("scryer", Hub.leaving.run { JSONObject().put("url", url).put("key", connected).put("heard", heard).put("count", count).put("found", inSilo).put("note", note) })
            .put("speed", JSONObject().put("count", Hub.presses.total).put("typical", Hub.presses.percentile(50).toDouble()).put("slow", Hub.presses.percentile(95).toDouble()))
            .put("live", JSONObject().put("on", Live.on).put("count", Live.starts.total).put("typical", Live.starts.percentile(50).toDouble()).put("slow", Live.starts.percentile(95).toDouble()).put("presses", JSONObject().put("count", Live.presses.total).put("typical", Live.presses.percentile(50).toDouble()).put("slow", Live.presses.percentile(95).toDouble())).put("note", Live.note)
                .put("stage", Hub.live.own.stage.name).put("said", if (Hub.live.here) "" else Hub.live.why).put("channels", Hub.live.mine.size).put("watching", Hub.watching))
            .put("pictures", JSONObject().put("count", Hub.art.waits.total).put("typical", Hub.art.waits.percentile(50).toDouble()).put("slow", Hub.art.waits.percentile(95).toDouble()))
    }
}
