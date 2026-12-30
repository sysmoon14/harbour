package dev.sysmoon.harbour.link

import android.media.AudioManager
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.CardKind
import dev.sysmoon.harbour.core.Nearby
import dev.sysmoon.harbour.core.SiloCards
import dev.sysmoon.harbour.game.Line
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

/**
 * Where Silo's phone app finds this TV on the home network, just as it finds one with Silo's own app on it. So a film can be sent
 * here from its page on the phone, with nothing playing yet, and looked after from there: see [Nearby] for what's said.
 *
 * It plays on the profile the phone is on. If that isn't whoever is watching here, the phone has Silo's server say it's all right,
 * and the TV is signed in as them for that and nothing else. What's playing comes from the player by way of [dev.sysmoon.harbour.play.Booth].
 */
class PhoneDoor(private val silo: SiloLink) {
    // Being there to be found. Main thread.

    private var door: ServerSocket? = null
    private var said: Map<String, String>? = null
    private var sign: NsdManager.RegistrationListener? = null
    /** What Silo's server calls itself, wherever it's reached, and whose account this is there. For [at], as there may be another one day. */
    private class Known(val at: String, val server: String, val user: String)
    @Volatile private var known = Known("", "", "")
    private var learning = false

    /** Main thread. Cheap when it's open already, so it's asked each time home comes up. */
    fun open() {
        if (!on) return
        if (!silo.ready || silo.base.isEmpty() || !Hub.app.getSystemService(PowerManager::class.java).isInteractive) return shut()
        learn()
        if (door == null) door = runCatching { ServerSocket(0, 8, host) }.onFailure { Log.w("Harbour", "Phones nearby: ${it.message}") }.getOrNull()?.also { s -> Thread({ welcome(s) }, "phones nearby").apply { isDaemon = true }.start() }
        show()
    }

    /** Main thread. The TV is off, or signed out. */
    fun shut() {
        val s = door ?: return
        door = null
        sign?.let { runCatching { nsd.unregisterService(it) } }
        sign = null
        said = null
        runCatching { s.close() }
        phones.forEach { it.bye(null) }
    }

    private val nsd get() = Hub.app.getSystemService(NsdManager::class.java)

    /** Says it's here, and what the app wants to know before it lists it. Android can't change what has been said, so it's said again. */
    private fun show() {
        val port = door?.localPort ?: return
        val now = buildMap {
            put("v", "${Nearby.VERSION}"); put("name", name); put("id", silo.deviceId()); put("server", Nearby.id(silo.base)); put("serverName", "Silo")
            mine().server.let { if (it.isNotEmpty()) put("serverIdentity", it) }
            put("playing", if (playing != null) "1" else "0")
        }
        if (now == said) return
        sign?.let { runCatching { nsd.unregisterService(it) } }
        said = now
        // Some TVs won't have two things by one name, whatever kind they are, and Google's remote has the TV's.
        val info = NsdServiceInfo().apply { serviceName = "SiloCast-${silo.deviceId().take(8)}"; serviceType = Nearby.SERVICE; setPort(port); now.forEach { (k, v) -> runCatching { setAttribute(k, v) } } }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) { Log.i("Harbour", "Phones nearby can find this TV") }
            override fun onRegistrationFailed(i: NsdServiceInfo, code: Int) { Log.w("Harbour", "Phones nearby can't find this TV: $code"); Hub.main.post { if (sign === this) { sign = null; said = null } } }
            override fun onServiceUnregistered(i: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(i: NsdServiceInfo, code: Int) = Unit
        }
        sign = l
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l) }.onFailure { Log.w("Harbour", "Phones nearby: ${it.message}"); sign = null; said = null }
    }

    private val name get() = Follow.name.trim().let { n -> var s = n; while (s.toByteArray().size > 63) s = s.dropLast(1); s }

    private fun mine() = known.takeIf { it.at == silo.base } ?: Known(silo.base, "", "")

    private fun learn() {
        val at = silo.base
        if (learning || known.at == at) return
        learning = true
        Hub.background("Which Silo this is") {
            try {
                val server = silo.call("/system/identity", null, null).getString("server_id")
                // Without this it's still found, and only an account from long ago needs it.
                val user = runCatching { silo.call("/account/me", null, null).getString("id") }.getOrDefault("")
                known = Known(at, server, user)
            } finally { Hub.main.post { learning = false; if (door != null) show() } }
        }
    }

    // Each phone.

    private val phones = CopyOnWriteArrayList<Phone>()
    private val calling = java.util.concurrent.atomic.AtomicInteger()

    private fun welcome(s: ServerSocket) {
        while (true) {
            val c = try { s.accept() } catch (e: Exception) { return }
            // Anything on the network can knock. Only so many at once.
            if (calling.incrementAndGet() > MOST) { calling.decrementAndGet(); runCatching { c.close() }; continue }
            // Whatever it says, and whatever comes of that, the worst it can do is lose its own line.
            Thread({ try { Phone(c).run() } catch (e: Throwable) { Log.i("Harbour", "A phone nearby: ${e.message ?: e}") } finally { runCatching { c.close() }; calling.decrementAndGet() } }, "phone nearby").apply { isDaemon = true }.start()
        }
    }

    /** Whoever a film from a phone is for. [proof] is null when that's who's watching here already. */
    private class Approved(val who: Profile, val proof: String?)
    /** A phone asking for its profile to be used. A newer one, from any phone, takes its place. */
    private class Offer(val from: Phone, val id: String, val o: JSONObject) { val go = CountDownLatch(1); @Volatile var over = false }
    @Volatile private var offer: Offer? = null

    private inner class Phone(socket: Socket) {
        private val line = Whisper(socket)
        private val out = LinkedBlockingQueue<JSONObject>()
        private val stale = AtomicBoolean()
        @Volatile private var over = false
        @Volatile private var missed = 0
        @Volatile var device = ""; private set
        @Volatile private var called = ""
        @Volatile private var can = emptySet<String>()
        @Volatile var idle = false; private set
        /** It's on the same Silo, so it may see what's on, and have a say. */
        @Volatile var ours = false; private set
        @Volatile private var approved: Approved? = null
        @Volatile var guest: SiloLink.Guest? = null; private set
        private var revision = 0L
        /** How each thing it asked for went. It asks again if it didn't hear. */
        private val done = object : LinkedHashMap<String, JSONObject>() { override fun removeEldestEntry(e: Map.Entry<String, JSONObject>) = size > 64 }

        fun can(what: String) = what in can
        fun say(o: JSONObject) { if (!over) out.offer(o) }
        /** What's on has changed. */
        fun news() { if (ours && stale.compareAndSet(false, true)) out.offer(NEWS) }
        /** Hangs up, once everything else has been said, and says [why] if it would understand. */
        fun bye(why: String?) { out.offer(Nearby.say("close", why?.takeIf { can("close_reason") }?.let { JSONObject().put("reason", it) })); out.offer(END) }
        fun wrong(code: String, why: String) = say(Nearby.say("error", JSONObject().put("code", code).put("message", why)))

        fun run() {
            phones += this
            val writer = Thread({ runCatching { write() }; line.close() }, "to a phone").apply { isDaemon = true; start() }
            try {
                say(Nearby.say("hello", JSONObject().put("role", "tv").put("deviceName", name).put("deviceId", silo.deviceId()).put("serverId", Nearby.id(silo.base)).put("serverName", "Silo")
                    .put("supportedVersions", JSONArray().put(Nearby.VERSION)).put("features", JSONArray(Nearby.CAN)).also { h -> mine().server.let { if (it.isNotEmpty()) h.put("serverIdentity", it) } }))
                while (!over) if (!heard(Nearby.read(line.input) ?: break)) break
            } finally {
                over = true
                phones -= this
                offer?.takeIf { it.from === this }?.let(::drop)
                line.close()
                writer.interrupt()
                tidy()
            }
        }

        private fun write() {
            var next = SystemClock.elapsedRealtime() + PING
            while (!over) {
                val o = out.poll((next - SystemClock.elapsedRealtime()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
                when {
                    o === END -> return
                    o === NEWS -> { stale.set(false); if (ours) line.write(Nearby.pack(Nearby.say("state", state()))) }
                    o != null -> line.write(Nearby.pack(o))
                    else -> {
                        next = SystemClock.elapsedRealtime() + PING
                        // It hasn't said who it is, or it stopped answering.
                        if (++missed > 3 || device.isEmpty() && missed > 2) return
                        line.write(Nearby.pack(Nearby.say("ping")))
                        still()
                    }
                }
            }
        }

        private fun state(): JSONObject {
            val o = playing?.let { JSONObject(it.toString()) } ?: Nearby.idle()
            OWN.forEach(o::remove)
            if (!can("context_actions_v1")) o.remove("contextActions")
            if (can("command_receipt_v1")) o.put("revision", ++revision)
            return o.put("volume", volume()).put("isMuted", sound.isStreamMute(AudioManager.STREAM_MUSIC))
        }

        /** False to hang up. */
        private fun heard(m: JSONObject): Boolean {
            val o = Nearby.of(m)
            when (m.optString("type")) {
                "hello" -> return hello(o)
                "ping" -> say(Nearby.say("pong"))
                "pong" -> missed = 0
                "close" -> return false
                "presence" -> idle = o.optBoolean("passive")
                "handoff_offer" -> if (device.isNotEmpty()) offered(Offer(this, o.optString("requestId"), o))
                "handoff_approved" -> offer?.takeIf { it.from === this && it.id == o.optString("requestId") }?.go?.countDown()
                "handoff_cancel" -> { offer?.takeIf { it.from === this && it.id == o.optString("requestId") }?.let(::drop); approved = null }
                "launch" -> launch(o)
                "control" -> if (ours) control(o) else wrong("unauthorized", "Connect with a matching Silo account first.")
            }
            return true
        }

        private fun hello(o: JSONObject): Boolean {
            if (device.isNotEmpty()) return true
            can = o.optJSONArray("features").let { a -> List(a?.length() ?: 0) { a!!.optString(it) }.toSet() }
            val speaks = o.optJSONArray("supportedVersions").let { a -> (0 until (a?.length() ?: 0)).any { a!!.optInt(it) == Nearby.VERSION } }
            if (o.optString("role") != "phone" || !speaks) { wrong("version_unsupported", "Update Silo on both devices to continue."); bye("unauthorized"); return true }
            device = o.optString("deviceId").ifEmpty { "?" }
            called = o.optString("deviceName")
            idle = o.optBoolean("passive")
            missed = 0
            // An older line from the same phone, from before it changed networks or went to sleep.
            if (device != "?") phones.filter { it !== this && it.device == device }.forEach { it.bye("replaced") }
            ours = same(o)
            Log.i("Harbour", "A phone nearby is on ${if (ours) "this Silo" else "another Silo"}")
            if (ours) { news(); orders.offer(JSONObject()) }
            return true
        }

        private fun same(o: JSONObject) = Nearby.same(o.optString("serverId"), o.optString("serverIdentity"), silo.base, mine().server)

        // Whose profile it plays on.

        fun cancelled(id: String, why: String, words: String, over: JSONObject? = null) = say(Nearby.say("handoff_cancel", JSONObject().put("requestId", id).put("reason", why).put("message", words).also { if (over != null) it.put("nowPlaying", over) }))

        private fun offered(f: Offer) {
            approved = null
            val profile = f.o.optString("profileId")
            if (!ours || !same(f.o)) return cancelled(f.id, "handoff_failed", "$name is signed in to a different Silo server.")
            if (Line.playing) return cancelled(f.id, "handoff_failed", "Somebody is in a game on $name.")
            if (replaces(f)) return
            offer?.let { old -> drop(old); if (old.from !== this) old.from.cancelled(old.id, "superseded", "${called.ifEmpty { "Another device" }} started playing on this TV.") }
            offer = f
            val user = f.o.optString("userId")
            val here = silo.profile
            val mineToo = Nearby.ours(profile, user, mine().user)
            if (here?.id == profile && mineToo && !silo.locked) return ready(f, Approved(here, null), reused = true)
            guest?.takeIf { it.who.id == profile && it.user == user && it.alive }?.let { return ready(f, Approved(it.who, it.proof), reused = true) }
            // The app has said it's all right by the time the server is asked, so nobody is kept waiting. It's still the server that says so.
            Thread({
                val g = try { borrow(f, silo.profiles.firstOrNull { it.id == profile && mineToo } ?: Profile(profile, f.o.optString("profileName"), false), user) } catch (e: Exception) {
                    Log.w("Harbour", "A phone's profile: ${e.message}")
                    if (!f.over) cancelled(f.id, "handoff_failed", if (e is IllegalStateException) e.message.orEmpty() else "Silo isn't answering.")
                    if (offer === f) offer = null
                    return@Thread
                }
                if (f.over || over) return@Thread silo.leave(g)
                if (replaces(f)) { offer = null; return@Thread silo.leave(g) }
                guest = g
                ready(f, Approved(g.who, g.proof), reused = false)
                tidy()
            }, "phone's profile").apply { isDaemon = true }.start()
        }

        private fun ready(f: Offer, a: Approved, reused: Boolean) {
            approved = a
            if (offer === f) offer = null
            say(Nearby.say("handoff_ready", JSONObject().put("requestId", f.id).put("serverId", f.o.optString("serverId")).put("profileId", a.who.id)
                .put("sessionExpiresAt", java.time.Instant.ofEpochMilli(System.currentTimeMillis() + DAY).toString()).put("reused", reused)))
            news()
        }

        /** Somebody else is watching something. If the phone can ask whether to go ahead, it's asked to. */
        private fun replaces(f: Offer): Boolean {
            val p = playing ?: return false
            if (!can("replace_confirmation") || p.optString("person") == f.o.optString("profileId")) return false
            val content = p.optString("contentId")
            if (f.o.optBoolean("replaceConfirmed") && f.o.optString("replacingContentId") == content) return false
            val who = p.optString("personName")
            val title = p.optString("title")
            cancelled(f.id, "replace_confirmation_required", "${who.ifEmpty { "Someone" }} is watching $title on this TV.", JSONObject().put("contentId", content).put("title", title)
                .also { if (who.isNotEmpty()) it.put("profileName", who); p.optString("subtitle").let { s -> if (s.isNotEmpty()) it.put("subtitle", s) } })
            return true
        }

        /** Has the phone vouch for its profile to Silo's server, which then signs this TV in as them for a day at most. */
        private fun borrow(f: Offer, who: Profile, user: String): SiloLink.Guest {
            val s = silo.call("/auth/device/start", null, JSONObject().put("client_purpose", "remote_playback").put("temporary", true).put("device_name", name).put("device_platform", "android-tv"))
            say(Nearby.say("handoff_challenge", JSONObject().put("requestId", f.id).put("userCode", s.getString("user_code")).put("matchCode", s.getString("match_code")).put("expiresAt", s.getString("expires_at"))))
            val until = SystemClock.elapsedRealtime() + minOf(s.optLong("expires_in", 60), 60) * 1_000
            f.go.await(2, TimeUnit.SECONDS)
            while (!f.over && SystemClock.elapsedRealtime() < until) {
                val o = silo.call("/auth/device/poll", null, JSONObject().put("device_code", s.getString("device_code")))
                when (o.getString("status")) {
                    "pending" -> { val hinted = f.go.count == 0L; val rest = o.optLong("poll_after", 2).coerceIn(1, 10) * 1_000; if (hinted) Thread.sleep(rest) else f.go.await(rest, TimeUnit.MILLISECONDS) }
                    "approved" -> {
                        val t = o.getJSONObject("tokens")
                        val g = SiloLink.Guest(who, user, o.optString("profile_token"), t.getString("access_token"), t.getString("refresh_token"))
                        // Only ever who it said it was, and only for this.
                        if (!o.optBoolean("temporary") || o.optString("profile_id") != who.id || g.proof.isEmpty()) { silo.leave(g); error("Silo signed in somebody else.") }
                        silo.welcome(g)
                        return g
                    }
                    else -> error("Silo turned it down.")
                }
            }
            error("The phone didn't answer in time.")
        }

        // Playing it.

        private fun launch(o: JSONObject) {
            val a = approved ?: return wrong(if (ours) "handoff_required" else "unauthorized", "Prepare the phone profile before playing.")
            val p = o.optJSONObject("playback") ?: JSONObject()
            val film = p.optString("contentId")
            if (film.isEmpty() || !Nearby.same(o.optString("serverId"), "", silo.base, "") && !ours) return wrong("server_mismatch", "This TV is connected to a different Silo server.")
            approved = null
            guest?.takeIf { it.proof == a.proof }?.used = SystemClock.elapsedRealtime()
            Thread({
                val card = runCatching { silo.call("/catalog/items/batch?backdrop_width=${Art.W}&poster_width=${Art.W}&logo_width=${Art.LOGO_W}", a.who.id, JSONObject().put("ids", JSONArray(listOf(film))), proof = a.proof)
                    .let { SiloCards.titles(it.optJSONArray("items") ?: JSONArray(), silo.base).firstOrNull() }?.let(silo::named) }.getOrNull() ?: Card("silo:$film", CardKind.TITLE, "", "Silo", target = film)
                Hub.main.post { if (!start(card, film, a, p)) wrong("launch_failed", "The TV couldn't open that.") }
            }, "from a phone").start()
        }

        private fun control(o: JSONObject) {
            val id = o.optString("commandId").takeIf { it.length in 1..64 && can("command_receipt_v1") }
            id?.let { done[it] }?.let { return say(it) }
            fun went(why: String?) {
                val r = Nearby.say("command_receipt", JSONObject().put("commandId", id).put("accepted", why == null).also { if (why != null) it.put("code", why) })
                if (id != null) { done[id] = r; say(r) } else if (why == "player_not_ready") wrong(why, "The TV player is not ready yet.")
                news()
            }
            when (o.optString("name")) {
                "set_volume" -> went(if (louder(o.optDouble("volume", -1.0))) null else "command_failed")
                "set_muted" -> went(if (mute(o.optBoolean("enabled"))) null else "command_failed")
                else -> {
                    val p = playing ?: return went("player_not_ready")
                    if (o.has("sessionId") && o.optString("sessionId") != p.optString("sessionId")) return went("command_failed")
                    went(if (order(o)) null else "command_failed")
                }
            }
        }
    }

    private fun drop(f: Offer) { f.over = true; f.go.countDown(); if (offer === f) offer = null }

    /** Main thread. The same as a card on the reader: over whatever is on, and then back to it. */
    private fun start(card: Card, film: String, a: Approved, p: JSONObject): Boolean {
        if (!silo.ready || Line.playing) return false
        val here = a.proof == null
        if (Hub.onHome != null && !Hub.askWho && !silo.locked) Hub.errand = true else Hub.askWho = true
        @Suppress("DEPRECATION") runCatching { Hub.app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "harbour:phone").acquire(1_000) }
        fun track(key: String) = if (p.isNull(key)) null else p.optInt(key)
        return runCatching {
            Hub.app.startActivity(silo.player.open(card, film, a.who, a.proof ?: silo.proof(a.who.id).takeIf { here },
                if (p.optBoolean("startFromBeginning")) 0.0 else p.optDouble("resumePosition", -1.0).takeIf { it >= 0 },
                if (p.optBoolean("pinsVersion") || track("audioTrackIndex") != null || track("subtitleTrackIndex") != null) p.opt("fileId")?.toString()?.takeIf { it != "null" }.orEmpty() else "",
                p.optBoolean("pinsVersion"), track("audioTrackIndex")?.takeIf { it >= 0 }, track("subtitleTrackIndex")))
        }.onFailure { Log.w("Harbour", "A film from a phone wouldn't open", it) }.isSuccess
    }

    // The sound is the TV's own, just as its remote has it.

    private val sound get() = Hub.app.getSystemService(AudioManager::class.java)
    private fun volume() = sound.run { getStreamVolume(AudioManager.STREAM_MUSIC).toDouble() / getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    private fun louder(to: Double): Boolean = to in 0.0..1.0 && !sound.isVolumeFixed && runCatching { sound.setStreamVolume(AudioManager.STREAM_MUSIC, (to * sound.getStreamMaxVolume(AudioManager.STREAM_MUSIC)).roundToInt(), 0) }.isSuccess
    private fun mute(on: Boolean): Boolean = !sound.isVolumeFixed && runCatching { sound.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (on) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE, 0) }.isSuccess

    // The player, which is on its own. All of this is on whatever thread it calls from.

    @Volatile private var playing: JSONObject? = null
    @Volatile private var heardAt = 0L
    private val orders = LinkedBlockingQueue<JSONObject>()
    private val waiting = ConcurrentHashMap<Long, LinkedBlockingQueue<Boolean>>()
    private val count = AtomicLong()

    /** What's on now, or null for nothing. */
    fun now(o: JSONObject?) {
        heardAt = SystemClock.elapsedRealtime()
        val was = playing
        playing = o
        if ((was == null) != (o == null)) { Hub.main.post { if (door != null) show() }; if (o == null) { orders.clear(); orders.offer(JSONObject()); tidy() } }
        phones.forEach { it.news() }
    }

    /** Waits a while for something to do. Says as well whether anyone is looking. */
    fun next(ms: Long): JSONObject {
        heardAt = SystemClock.elapsedRealtime()
        val o = orders.poll(ms, TimeUnit.MILLISECONDS) ?: JSONObject()
        return o.put("watched", phones.any { it.ours })
    }

    fun did(id: Long, ok: Boolean) { waiting[id]?.offer(ok) }

    /** They've left with the TV's own remote. The phones that were in charge of it let go. */
    fun back() = phones.filter { it.device.isNotEmpty() && !it.idle }.forEach { it.bye("tv_disconnected") }

    /** On a phone's own thread. Whether the player did it. */
    private fun order(o: JSONObject): Boolean {
        val id = count.incrementAndGet()
        val said = LinkedBlockingQueue<Boolean>(1)
        waiting[id] = said
        try { orders.offer(JSONObject().put("id", id).put("command", o)); return said.poll(4, TimeUnit.SECONDS) == true } finally { waiting.remove(id) }
    }

    /** The player fell over, if it hasn't been heard from for a while. */
    private fun still() { if (playing != null && SystemClock.elapsedRealtime() - heardAt > 30_000) now(null) }

    /** Signs out of any profile no phone is here for, once nothing is playing on it. In a while, as the end of a film is still to be said, and a phone may be back. */
    private fun tidy() {
        if (silo.guests.isEmpty()) return
        Hub.main.postDelayed({
            for (g in silo.guests) if (phones.none { it.guest === g } && playing?.optString("proof") != g.proof) {
                if (SystemClock.elapsedRealtime() - g.used < 60_000) tidy() else Hub.background("A phone's profile") { silo.leave(g) }
            }
        }, 30_000)
    }

    companion object {
        private const val MOST = 8
        private const val PING = 3_000L
        private const val DAY = 24 * 60 * 60_000L
        private val NEWS = JSONObject()
        private val END = JSONObject()
        /** For here, and not for phones. */
        private val OWN = listOf("person", "personName", "proof")
        /** Tests have it off, but for its own, and only on this machine. */
        internal var on = true
        internal var host: InetAddress? = null
    }
}
