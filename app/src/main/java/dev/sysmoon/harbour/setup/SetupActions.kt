package dev.sysmoon.harbour.setup

import android.os.Build
import dev.sysmoon.harbour.BuildConfig
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.RemoteService
import dev.sysmoon.harbour.bg.Idle
import dev.sysmoon.harbour.bg.Mode
import dev.sysmoon.harbour.core.Caller
import dev.sysmoon.harbour.core.House
import dev.sysmoon.harbour.core.Notice
import dev.sysmoon.harbour.core.SceneKind
import dev.sysmoon.harbour.link.FrontDoor
import dev.sysmoon.harbour.link.ImmichLink
import dev.sysmoon.harbour.link.SiloLink
import org.json.JSONArray
import org.json.JSONObject

/** Everything set-up can do, for the phone page and the command line alike. Saved tokens never come back out. */
class SetupActions(private val closed: () -> Boolean) {
    @Volatile private var code: SiloLink.Code? = null

    fun route(path: String, o: JSONObject): JSONObject {
        when (path) {
            // Asked every few seconds while the page is open, so a run that had to wait for another to stop gets its turn.
            "/api/state" -> Hub.backdrops.refill(closed)
            "/api/house" -> {
                val url = o.getString("url").trim().trimEnd('/')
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
                val c = Hub.silo.begin(o.getString("url").trim())
                code = c
                Thread({
                    val ok = runCatching { Hub.silo.finish(c) }.getOrDefault(false)
                    if (code === c) { code = null; if (!ok) Hub.prefs.edit().putString("silo.last", "Sign-in wasn't approved").apply() }
                }, "silo sign-in").start()
            }
            "/api/profile" -> o.getString("id").let { id -> Hub.main.post { Hub.silo.choose(id) } }
            "/api/ferry" -> { Hub.ferry.pair(o.getString("pin").trim()); Hub.main.post { Hub.ferry.refresh() } }
            "/api/backgrounds" -> Hub.prefs.edit().putString("bg.mode", Mode.valueOf(o.getString("mode")).name).putBoolean("bg.slow", false).apply().also { Hub.backdrops.askAgain() }
            "/api/updates" -> {
                if (o.has("early")) Hub.prefs.edit().putBoolean("update.early", o.getBoolean("early")).apply()
                Hub.main.post { Hub.updates.look(now = true) }
            }
            "/api/immich" -> return Hub.immich.connect(o.getString("url"), o.optString("key").trim())
            "/api/photos" -> {
                Hub.immich.choose(o.getJSONArray("picks").let { a -> List(a.length()) { a.getString(it) } })
                changePhotos()
            }
            "/api/immich/forget" -> { Hub.immich.forget(); changePhotos() }
            "/api/idle" -> { Hub.prefs.edit().putString("bg.idle", Idle.valueOf(o.getString("mode")).name).apply(); Hub.backdrops.askAgain() }
            else -> throw IllegalArgumentException("Unknown request")
        }
        return state()
    }

    /** Off the TV first, so nothing you just unpicked can still appear. */
    private fun changePhotos() {
        Hub.backdrops.askAgain()
        Hub.backdrops.forgetOwn()
        Hub.backdrops.refill(closed)
    }

    private fun state(): JSONObject {
        val scenes = Hub.backdrops.ready
        val c = code
        return JSONObject()
            .put("tv", Build.MODEL)
            .put("home", RemoteService.running)
            .put("version", BuildConfig.VERSION_NAME).put("newer", Hub.updates.ready?.version).put("early", Hub.updates.early).put("front", FrontDoor.ours(Hub.app))
            .put("house", JSONObject().put("url", Hub.prefs.getString("ha.url", "")).put("token", !Hub.prefs.getString("ha.token", "").isNullOrEmpty()).put("room", Hub.house.room).put("chips", JSONArray(Hub.house.ids)).put("most", House.MAX_CHIPS)
                .put("cameras", JSONArray(Hub.house.cameras)).put("mostCameras", House.MAX_CAMERAS).put("callers", JSONArray(Hub.house.callers.map { it.json() }))
                .put("weather", Hub.prefs.getString("ha.weather", "")).put("told", Hub.house.told).put("action", Hub.house.action).put("line", Hub.house.note))
            .put("silo", JSONObject().put("url", Hub.prefs.getString("silo.url", "")).put("ready", Hub.silo.ready).put("code", c?.shown).put("link", c?.link).put("last", Hub.prefs.getString("silo.last", ""))
                .put("ask", Hub.prefs.getBoolean("who.ask", true)).put("only", Hub.prefs.getBoolean("child.only", false)).put("rows", JSONArray(Hub.shelves[Hub.LIBRARY].map { "${it.title} (${it.cards.size})" })).put("carry", Hub.cards(Hub.CARRY_ON).size)
                .put("profile", Hub.silo.profile?.id).put("profiles", JSONArray().apply { Hub.silo.profiles.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("pin", it.pin).put("child", it.child)) } }))
            .put("ferry", !Hub.prefs.getString("ferry.token", "").isNullOrEmpty())
            .put("backgrounds", JSONObject().put("mode", Hub.prefs.getString("bg.mode", Mode.MIX.name)).put("slow", Hub.prefs.getBoolean("bg.slow", false))
                .put("note", listOf(SceneKind.PHOTO, SceneKind.AERIAL).mapNotNull { Hub.prefs.getString("bg.note.$it", null) }.joinToString(". "))
                .put("photos", scenes.count { it.kind == SceneKind.PHOTO }).put("aerials", scenes.count { it.kind == SceneKind.AERIAL })
                .put("modes", JSONArray().apply { Mode.entries.forEach { put(JSONObject().put("id", it.name).put("label", it.label)) } }))
            .put("immich", JSONObject().put("url", Hub.immich.url).put("key", Hub.immich.connected).put("picks", JSONArray(Hub.immich.picks)).put("most", ImmichLink.MAX_PICKS)
                .put("photos", scenes.count { it.kind == SceneKind.OWN }).put("note", Hub.prefs.getString("bg.note.OWN", ""))
                .put("mode", (Hub.prefs.getString("bg.idle", null) ?: Idle.OWN.name)).put("modes", JSONArray().apply { Idle.entries.forEach { put(JSONObject().put("id", it.name).put("label", it.label)) } }))
            .put("speed", JSONObject().put("count", Hub.presses.total).put("typical", Hub.presses.percentile(50).toDouble()).put("slow", Hub.presses.percentile(95).toDouble()))
            .put("pictures", JSONObject().put("count", Hub.art.waits.total).put("typical", Hub.art.waits.percentile(50).toDouble()).put("slow", Hub.art.waits.percentile(95).toDouble()))
    }
}
