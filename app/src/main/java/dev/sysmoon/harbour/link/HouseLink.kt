package dev.sysmoon.harbour.link

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.SystemClock
import dev.sysmoon.harbour.BuildConfig
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Account
import dev.sysmoon.harbour.core.Caller
import dev.sysmoon.harbour.core.Callers
import dev.sysmoon.harbour.core.Camera
import dev.sysmoon.harbour.core.Chip
import dev.sysmoon.harbour.core.House
import dev.sysmoon.harbour.core.Doorkeeper
import dev.sysmoon.harbour.core.HouseCall
import dev.sysmoon.harbour.core.HouseStates
import dev.sysmoon.harbour.core.Notice
import dev.sysmoon.harbour.core.Post
import dev.sysmoon.harbour.core.Weather
import dev.sysmoon.harbour.core.Wire
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** This TV's controls, live from Home Assistant while someone can see them. */
class HouseLink {
    private val url get() = Hub.prefs.getString("ha.url", "").orEmpty()
    private val token get() = Hub.prefs.getString("ha.token", "").orEmpty()
    private val auth get() = mapOf("Authorization" to "Bearer $token")
    val room get() = Hub.prefs.getString("ha.room", "").orEmpty()
    val ids get() = Hub.prefs.getString("ha.chips", "").orEmpty().split(',').filter { it.isNotEmpty() }
    val cameras get() = Hub.prefs.getString("ha.cameras", "").orEmpty().split(',').filter { it.isNotEmpty() }
    /** Lights that say they can dim, and can't. */
    @Volatile var plain = emptySet<String>()
        private set
    val callers get() = runCatching { Caller.list(Hub.prefs.getString("ha.callers", "").orEmpty()) }.getOrDefault(emptyList())
    /** True when this TV should hear about the door, messages, or cards, even with nobody looking at its controls. */
    var guarding = false
        private set
    /** Home Assistant may send this TV notifications. */
    val told get() = Hub.prefs.getBoolean("ha.told", false) && post.isNotEmpty()
    /** They were asked for, and it has said no for now. It answers the phone well before it's ready to send any. */
    @Volatile var deaf = false
        private set
    /** Where Home Assistant knows to send them: its name for this TV's registration. */
    private val post get() = Hub.prefs.getString("ha.post", "").orEmpty()
    /** Outside, for the clock. Main thread. */
    var weather: Weather? = null
        private set
    /** Every Spotify account it knows of, and what each is playing on. Main thread. */
    var accounts = emptyList<Account>()
        private set
    val ready get() = url.isNotEmpty() && (ids.isNotEmpty() || cameras.isNotEmpty() || guarding)

    /** What to say while there is nothing to show. */
    var note = ""
        private set
    /** This TV's token has been turned away, so nothing more is asked with it. */
    private var refused = false
    /** What's wrong with the line, for the phone page, or nothing. Main thread. */
    val trouble get() = if (refused) "Needs a new token" else if (running && note == SILENT) "Not answering" else ""

    private var watchers = 0
    @Volatile private var run = 0
    @Volatile private var wire: Wire? = null
    private val stop = Runnable { if (watchers == 0) end() }

    private val doorkeeper = Doorkeeper(System::currentTimeMillis)
    /** The last picture from each camera. Main thread. */
    val pictures = Seen()
    /** Every camera this TV might show, chosen for the panel or not. Main thread. */
    var known = emptyMap<String, Camera>()
        private set

    /** What Home Assistant last said. */
    private var real = emptyList<Chip>()
    /** What was just asked for here, shown until Home Assistant says how it went. [firm] ones wait for the whole change to settle. */
    private class Ours(val chip: Chip, val firm: Boolean)
    private val ours = HashMap<String, Ours>()

    /** Main thread. The home screen and the sheet each hold the line open while visible. */
    fun watch() {
        Hub.main.removeCallbacks(stop)
        if (watchers++ == 0 && !running) begin()
    }

    /** Stays connected a little longer, so popping in and out of an app is instant. */
    fun unwatch() { if (--watchers == 0) Hub.main.postDelayed(stop, 60_000) }

    init { settled() }

    /** The TV has come on. What it was connected by may have died in its sleep, which nothing would say for a minute and a half, so it's asked. */
    fun woke() {
        val w = synchronized(this) { wire } ?: return
        val was = heard
        Hub.background("Asking after Home Assistant") { synchronized(replies) { if (line === w) send(w, JSONObject().put("type", "ping")) } }
        Hub.main.postDelayed({ if (heard == was && synchronized(this) { wire === w }) Hub.background("Closing Home Assistant") { w.close() } }, ANSWERS_MS)
    }
    /** When anything last came from it. */
    @Volatile private var heard = 0L

    /** Whether [light] is offered dimming, whatever it says it can do. Main thread. */
    fun dims(light: String, yes: Boolean) {
        Hub.prefs.edit().putString("ha.plain", (if (yes) plain - light else plain + light).joinToString(",")).apply()
        restart()
    }

    /** Reads what the settings say, once, so asking later costs nothing. */
    private fun settled() {
        guarding = callers.any { it.on } || told || Hub.tags.on
        plain = Hub.prefs.getString("ha.plain", "").orEmpty().split(',').filterTo(HashSet()) { it.isNotEmpty() }
    }

    fun restart() {
        end()
        settled()
        refused = false
        deaf = false
        real = emptyList()
        known = emptyMap()
        weather = null
        accounts = emptyList()
        warmed = null
        Hub.cameras = emptyList()
        ours.clear()
        show()
        if (watchers > 0) begin()
    }

    private var running = false

    private fun end() {
        running = false
        val w = synchronized(this) { run++; wire.also { wire = null } }
        if (w != null) Hub.background("Closing Home Assistant") { w.close() }
    }

    private fun begin() {
        note = if (ready) "Connecting to Home Assistant" else "Connect Home Assistant for room controls"
        if (!ready) return Hub.changed()
        val mine = ++run
        running = true
        Thread({
            var pause = 1_000L
            while (run == mine) {
                val since = System.nanoTime()
                val why = try { follow(mine); null } catch (e: Exception) { e }
                if (run != mine) return@Thread
                // Asking again with a refused token would only get this TV locked out.
                if (why is Refused) return@Thread tell(mine, "Reconnect Home Assistant in settings", over = true)
                tell(mine, SILENT)
                if (System.nanoTime() - since > 60_000_000_000) pause = 1_000L
                runCatching { Thread.sleep(pause) }
                pause = (pause * 2).coerceAtMost(30_000)
            }
        }, "house").apply { isDaemon = true; priority = Thread.MIN_PRIORITY + 1 }.start()
    }

    private class Refused : IOException("Home Assistant refused the token")

    private fun tell(mine: Int, what: String, over: Boolean = false) = Hub.main.post {
        if (run == mine) { note = what; refused = over; if (over) running = false; Hub.changed() }
    }.let { }

    private fun follow(mine: Int) {
        val order = ids
        val looks = cameras
        val watched = callers.filter { it.on }.groupBy { it.sensor }
        val outside = outside()
        val unless = Hub.tags.unless
        val doors = watched.values.flatten().flatMap { listOf(it.camera, it.full) }.filter { it.isNotEmpty() }
        var own: Wire? = null
        try { Wire.open(url, "/api/websocket").use { w ->
            // Told to stop, or to start again, while it was still being put through: then the line to close next time is the newer one.
            synchronized(this) { if (run != mine) return; wire = w }
            while (true) {
                val m = JSONObject(w.receive() ?: throw IOException("Closed"))
                when (m.getString("type")) {
                    "auth_required" -> w.send(JSONObject().put("type", "auth").put("access_token", token).toString())
                    "auth_invalid" -> throw Refused()
                    "auth_ok" -> break
                }
            }
            w.send(JSONObject().put("id", 1).put("type", "subscribe_entities").put("entity_ids", JSONArray((order + looks + doors + watched.keys + listOf(outside, unless).filter { it.isNotEmpty() }).distinct())).toString())
            own = w
            synchronized(replies) { hangUp(); questions = 1; line = w; letters = -1; tunes = -1 }
            if (told) subscribe(w)
            songs = HouseStates()
            listenIn()
            // It said so twice running, as it could while it's still finding its feet.
            var gone = false
            // Every card there is, and any there will be.
            val cards = send(w, JSONObject().put("type", "subscribe_entities").put("include", JSONObject().put("domains", JSONArray(listOf("tag")))))
            var reads: HouseStates? = null
            val states = HouseStates()
            while (run == mine) {
                val m = JSONObject(w.receive() ?: throw IOException("Closed"))
                heard = System.nanoTime()
                if (m.optInt("id") == letters) { gone = letter(mine, w, m, gone); continue }
                if (m.optInt("id") == tunes) {
                    songs.take(m.optJSONObject("event") ?: continue)
                    val all = players.mapNotNull { songs[it]?.let(Account::of) }
                    Hub.main.post { if (run == mine) accounts = all }
                    continue
                }
                if (m.optInt("id") == cards) {
                    // A Home Assistant too old to be asked this way says no, and there are no cards.
                    val e = m.optJSONObject("event") ?: continue
                    reads?.let { Hub.tags.read(it, it.take(e).filter { (id, before) -> before != it[id]?.optString("state") }.keys) }
                        ?: HouseStates().let { reads = it; Hub.tags.opened(it, it.take(e).keys) { path -> Net.text(url + path, auth) } }
                    continue
                }
                if (m.optString("type") == "result") { replies.remove(m.optInt("id"))?.complete(m); continue }
                if (m.optInt("id") != 1 || m.optString("type") != "event") continue
                val changed = states.take(m.getJSONObject("event"))
                val chips = order.mapNotNull { id -> states[id]?.let { House.chip(it, room, plain = id in plain) } }
                val seen = (looks + doors).distinct().mapNotNull { id -> states[id]?.let { House.camera(it, room) } }
                val sky = states[outside]?.let(Weather::of)
                if (unless in changed) states[unless].let { Hub.tags.busy(it?.optString("state"), it?.optJSONObject("attributes")?.optString("friendly_name").orEmpty()) }
                val news = changed.flatMap { (id, before) -> watched[id].orEmpty().filter { doorkeeper.news(it, checkNotNull(states[id]), before) } }
                Hub.main.post { if (run == mine) { heard(chips, changed.keys, seen.associateBy { it.entity }); Hub.cameras = seen.filter { it.entity in looks }; if (sky != weather) { weather = sky; Hub.changed() }; news.forEach { Hub.say(Notice.of(it)) } } }
            }
        } } finally {
            // A new line may be open already, with questions of its own.
            synchronized(replies) { if (line === own) { line = null; hangUp() } }
        }
    }

    /** The house's weather, found once and remembered. Empty when it has none. */
    private fun outside(): String = Hub.prefs.getString("ha.weather", null) ?: runCatching {
        Weather.choices(Net.text("$url/api/template", auth, JSONObject().put("template", Weather.TEMPLATE))).firstOrNull()?.first.orEmpty()
    }.getOrNull()?.also { Hub.prefs.edit().putString("ha.weather", it).apply() }.orEmpty()

    // Whose Spotify is on what. Music Assistant only knows of what it's playing itself, so without this one person's music would be taken off their phone unasked.

    @Volatile private var tunes = -1
    @Volatile private var players = emptyList<String>()
    @Volatile private var songs = HouseStates()

    /** They're looked for each time, as somebody's may have been added since. Any thread. */
    fun listenIn() {
        if (!Hub.music.set) return
        val w = synchronized(replies) { line.takeIf { tunes < 0 } } ?: return
        Hub.background("Finding Spotify in Home Assistant") {
            val all = Account.found(Net.text("$url/api/template", auth, JSONObject().put("template", Account.TEMPLATE)))
            synchronized(replies) {
                if (all.isEmpty() || line !== w || tunes >= 0) return@background
                players = all
                tunes = questions + 1
                send(w, JSONObject().put("type", "subscribe_entities").put("entity_ids", JSONArray(all)))
            }
        }
    }

    // Notifications. Home Assistant treats this TV as it would a phone with its app on, and sends over the line already open.

    /** The number its answers will have, known before the first of them can come. */
    @Volatile private var letters = -1

    private fun subscribe(w: Wire) = synchronized(replies) {
        letters = questions + 1
        send(w, JSONObject().put("type", "mobile_app/push_notification_channel").put("webhook_id", post).put("support_confirm", false))
    }.let { }

    /** Asks for something that goes on answering, and gives the number its answers will have. */
    private fun send(w: Wire, o: JSONObject): Int = synchronized(replies) { (++questions).also { w.send(o.put("id", it).toString()) } }

    /** A message, or its answer to being asked for them. Says whether it has [gone] and forgotten this TV: it can seem to have, for a moment, as it starts. */
    private fun letter(mine: Int, w: Wire, m: JSONObject, gone: Boolean): Boolean {
        if (m.optString("type") == "event") {
            val p = m.optJSONObject("event")?.let(Post::of) ?: return false
            Hub.main.post { if (run == mine && Hub.prefs.getBoolean("ha.told", false)) Hub.post(p) }
            return false
        }
        deaf = !m.optBoolean("success")
        if (!deaf) return false
        val unknown = m.optJSONObject("error")?.optString("code") in setOf("not_found", "unauthorized")
        if (unknown && gone) {
            // Someone took this TV out of Home Assistant. That means no, so don't put it back.
            deaf = false
            Hub.prefs.edit().remove("ha.post").putBoolean("ha.told", false).apply()
            Hub.main.post { settled(); Hub.changed() }
        } else Hub.main.postDelayed({ if (run == mine) Hub.background("Asking for messages") { synchronized(replies) { if (line === w) subscribe(w) } } }, AGAIN_MS)
        return unknown
    }

    /** Lets Home Assistant send this TV messages, or stops it. Not on the main thread. Turning it on the first time adds the TV to Home Assistant's devices. */
    fun tell(on: Boolean) {
        if (on && post.isEmpty()) {
            val name = "${room.ifEmpty { Build.MODEL }} TV"
            val id = Hub.prefs.getString("ha.device", null) ?: UUID.randomUUID().toString().also { Hub.prefs.edit().putString("ha.device", it).apply() }
            val o = Net.json("$url/api/mobile_app/registrations", auth, JSONObject().put("device_id", id).put("app_id", "dev.sysmoon.harbour").put("app_name", "Harbour").put("app_version", BuildConfig.VERSION_NAME)
                .put("device_name", name).put("manufacturer", Build.MANUFACTURER).put("model", Build.MODEL).put("os_name", "Android").put("os_version", Build.VERSION.RELEASE).put("supports_encryption", false)
                .put("app_data", JSONObject().put("push_websocket_channel", true)))
            Hub.prefs.edit().putString("ha.post", o.getString("webhook_id")).putString("ha.postName", name).apply()
        }
        Hub.prefs.edit().putBoolean("ha.told", on).apply()
        Hub.main.post { restart() }
    }

    /** What the action is called in Home Assistant. */
    val action get() = Hub.prefs.getString("ha.postName", "").orEmpty().let { if (it.isEmpty()) "" else "notify.mobile_app_" + it.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_') }

    /** A picture sent with a message: from Home Assistant if it starts there, or from anywhere. The token goes nowhere else. */
    fun picture(address: String, w: Int, h: Int): Bitmap? = runCatching {
        val home = address.startsWith("/") && !address.startsWith("//")
        val full = if (home) url + address else address
        fetch(full, if (home || full.startsWith("$url/")) auth else emptyMap(), w, h)
    }.getOrNull()

    /** What Home Assistant says now, and which of them it just spoke about. */
    fun heard(chips: List<Chip>, changed: Set<String>, cameras: Map<String, Camera> = known) {
        real = chips
        known = cameras
        changed.forEach { if (ours[it]?.firm == false) ours.remove(it) }
        note = if (chips.isEmpty() && ids.isNotEmpty()) "Choose your controls again in settings" else ""
        show()
    }

    /** Questions waiting for their answers. Numbers only ever go up on one line: Home Assistant insists. */
    private val replies = ConcurrentHashMap<Int, CompletableFuture<JSONObject>>()
    private var questions = 1
    private var line: Wire? = null

    private fun hangUp() {
        replies.values.toList().forEach { it.completeExceptionally(IOException("Closed")) }
        replies.clear()
    }

    /** Asks over the open line and waits for the answer. Never on the main thread. */
    private fun question(o: JSONObject): JSONObject {
        val answer = CompletableFuture<JSONObject>()
        val until = System.nanoTime() + 6_000_000_000
        while (true) {
            synchronized(replies) {
                line?.let { w ->
                    val id = ++questions
                    replies[id] = answer
                    w.send(o.put("id", id).toString())
                    return@let true
                }
            } ?: if (System.nanoTime() > until) throw IOException("Home Assistant isn't answering") else { Thread.sleep(100); continue }
            break
        }
        val m = answer.get(20, TimeUnit.SECONDS)
        if (!m.optBoolean("success")) throw IOException(m.optJSONObject("error")?.optString("message") ?: "Home Assistant said no")
        return m.optJSONObject("result") ?: JSONObject()
    }

    /** The last camera someone stopped on, its video already asked for. */
    private class Warm(val camera: String, val at: Long, val url: CompletableFuture<String>)
    @Volatile private var warmed: Warm? = null

    /** Gets [camera]'s video going before anyone opens it. Returns at once. */
    fun warm(camera: String) {
        warmed?.let { if (it.camera == camera && !it.url.isCompletedExceptionally && SystemClock.elapsedRealtime() - it.at < 60_000) return }
        val w = Warm(camera, SystemClock.elapsedRealtime(), CompletableFuture())
        warmed = w
        Thread({ runCatching { video(camera) }.fold(w.url::complete, w.url::completeExceptionally) }, "camera warm").apply { isDaemon = true }.start()
    }

    /** Where to find [camera]'s video. It starts it, which can take a few seconds. */
    fun stream(camera: String): String {
        val w = warmed?.takeIf { it.camera == camera && SystemClock.elapsedRealtime() - it.at < 120_000 } ?: return video(camera)
        warmed = null
        return runCatching { w.url.get(20, TimeUnit.SECONDS) }.getOrElse { video(camera) }
    }

    private fun video(camera: String): String = url + question(JSONObject().put("type", "camera/stream").put("entity_id", camera).put("format", "hls")).getString("url")

    /** One picture from [camera], no bigger than it needs to be. A battery camera may take a few seconds to wake. */
    fun still(camera: String, w: Int, h: Int): Bitmap? = fetch("$url/api/camera_proxy/$camera?width=$w&height=$h", auth, w, h)

    private fun fetch(address: String, headers: Map<String, String>, w: Int, h: Int): Bitmap? {
        // A redirect must never carry the token somewhere else.
        val c = Net.open(address, headers, readTimeout = 15_000, follow = headers.isEmpty())
        try {
            if (c.responseCode != 200) throw HttpFailure(c.responseCode, "Home Assistant answered ${c.responseCode}")
            val out = ByteArrayOutputStream(64 * 1024)
            c.inputStream.use { input -> val chunk = ByteArray(16 * 1024); while (out.size() < 12_000_000) { val n = input.read(chunk); if (n < 0) break; out.write(chunk, 0, n) } }
            val bytes = out.toByteArray()
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            o.inJustDecodeBounds = false
            o.inSampleSize = 1
            while (o.outWidth / (o.inSampleSize * 2) >= w && o.outHeight / (o.inSampleSize * 2) >= h) o.inSampleSize *= 2
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        } finally {
            c.disconnect()
        }
    }

    private fun show() = Hub.put(real.map { ours[it.entity]?.chip ?: it })

    /** Shows [chip] as it will be, and lets go of it after [forMs] whatever happens. */
    private fun expect(chip: Chip, firm: Boolean, forMs: Long) {
        val mine = Ours(chip, firm)
        ours[chip.entity] = mine
        show()
        Hub.main.postDelayed({ if (ours[chip.entity] === mine) { ours.remove(chip.entity); show() } }, forMs)
    }

    /** Flips the control on screen at once, then tells Home Assistant. Goes back if that fails. */
    fun press(chip: Chip, failed: () -> Unit) {
        val call = chip.call ?: return
        expect(House.pressed(chip), firm = false, forMs = 6_000)
        // A level still waiting to be told would turn it straight back on.
        turned.remove(chip.entity)
        ask(chip.entity, call, JSONObject().put("entity_id", chip.entity), failed) {}
    }

    /** Picks [option] from [chip]'s menu. */
    fun pick(chip: Chip, option: Chip, failed: () -> Unit) {
        val call = option.call ?: return
        expect(House.chosen(chip, option), firm = false, forMs = 6_000)
        turned.remove(chip.entity)
        ask(chip.entity, call, JSONObject(call.with).apply { if (!call.house) put("entity_id", chip.entity) }, failed) {}
    }

    /** Levels not told yet, and the things being told one now. */
    private val turned = LinkedHashMap<String, Chip>()
    private val telling = HashSet<String>()
    private var failure: () -> Unit = {}
    private var onlyOnOff: () -> Unit = {}
    private val flush = Runnable { sendTurned() }

    /** Dims or warms by [steps]. The screen keeps up with every press; Home Assistant hears the latest when it's ready for it. [plain] runs if it turns out not to dim after all. */
    fun turn(chip: Chip, steps: Int, plain: () -> Unit, failed: () -> Unit) {
        val next = House.turned(chip, steps)
        if (next == chip) return
        expect(next, firm = true, forMs = 6_000)
        turned[chip.entity] = next
        failure = failed
        onlyOnOff = plain
        if (chip.entity in telling) return
        Hub.main.removeCallbacks(flush)
        // A light follows your thumb. Heating is told once, when you've stopped: some of it is a cloud service that counts.
        Hub.main.postDelayed(flush, if (chip.entity.startsWith("light.")) 120 else 900)
    }

    private fun sendTurned() = turned.values.filter { it.entity !in telling }.forEach(::sendTurned)

    private fun sendTurned(chip: Chip) {
        turned.remove(chip.entity)
        telling += chip.entity
        val (call, data) = House.setting(chip)
        ask(chip.entity, call, data, failure) { telling -= chip.entity; turned[chip.entity]?.let(::sendTurned) ?: learn(chip) }
    }

    /** Asked to dim, a smart plug dressed up as a light stays at full. Once it has had time to answer, that is that: it isn't offered again. */
    private fun learn(asked: Chip) {
        if (!asked.entity.startsWith("light.")) return
        val mine = run
        Hub.main.postDelayed({
            // Changed again since, or not heard from: nothing to go on.
            if (mine != run || asked.entity in telling || asked.entity in turned || ours[asked.entity]?.chip?.dial != asked.dial) return@postDelayed
            val now = real.firstOrNull { it.entity == asked.entity } ?: return@postDelayed
            if (!House.deaf(asked.dial?.now?.toInt() ?: 0, now)) return@postDelayed
            plain = plain + asked.entity
            Hub.prefs.edit().putString("ha.plain", plain.joinToString(",")).apply()
            real = real.map { if (it.entity == asked.entity) it.plain() else it }
            ours.remove(asked.entity)
            show()
            onlyOnOff()
        }, 4_000)
    }

    /** What each thing has still to be told, in the order it was asked. Different things don't wait for each other: a script can take its time. */
    private val lines = HashMap<String, ArrayDeque<() -> Unit>>()

    private fun ask(entity: String, call: HouseCall, data: JSONObject, failed: () -> Unit, done: () -> Unit) {
        val line = lines.getOrPut(entity) { ArrayDeque() }
        line += {
            Hub.hands.execute {
                val ok = runCatching { Net.text("$url/api/services/${call.domain}/${call.service}", auth, data) }.isSuccess
                Hub.main.post {
                    line.removeFirst()
                    line.firstOrNull()?.invoke() ?: lines.remove(entity)
                    done()
                    if (!ok) { ours.remove(entity); show(); failed() }
                }
            }
        }
        if (line.size == 1) line.first().invoke()
    }

    /** For set-up: the same again, with the address and token already here. */
    fun choices(): JSONObject = choices(url, token)

    /** For set-up: checks the address and token, and lists the rooms and everything that could be a control. */
    fun choices(url: String, token: String): JSONObject {
        fun ask(template: String) = House.lines(Net.text("$url/api/template", mapOf("Authorization" to "Bearer $token"), JSONObject().put("template", template)))
        val rooms = ask(House.AREAS_TEMPLATE)
        val items = House.placed(House.choicesTemplates().flatMap(::ask), rooms.map { it.getString(0) to it.getString(1) })
        val skies = Weather.choices(Net.text("$url/api/template", mapOf("Authorization" to "Bearer $token"), JSONObject().put("template", Weather.TEMPLATE)))
        val byRoom = items.groupBy({ it.optString(2) }, { it.getString(0) })
        val (views, sensors) = Callers.templates.map(::ask)
        val found = Callers.suggest(sensors, views)
        return JSONObject().put("items", JSONArray(items)).put("weather", JSONArray(skies.map { JSONArray(listOf(it.first, it.second)) }))
            .put("cameras", JSONArray(Callers.looks(views, found, cameras).map { JSONObject().put("id", it.entity).put("name", it.name).put("live", it.live).put("bell", it.bell).put("spare", it.spare) }))
            .put("callers", JSONArray(found.map { it.json() })).put("areas", JSONArray(rooms.map { a ->
            JSONObject().put("id", a.getString(0)).put("name", a.getString(1)).put("suggested", JSONArray(House.defaults(byRoom[a.getString(0)].orEmpty())))
        }))
    }

    private companion object {
        const val SILENT = "Home Assistant isn't answering"
        /** How long before asking again for messages. */
        const val AGAIN_MS = 30_000L
        /** How long it has to answer, once the TV is back on. */
        const val ANSWERS_MS = 5_000L
    }
}
