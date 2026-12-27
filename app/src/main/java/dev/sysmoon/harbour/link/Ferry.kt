package dev.sysmoon.harbour.link

import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.tv.Backup
import dev.sysmoon.harbour.tv.LiveSetup
import dev.sysmoon.harbour.tv.Told
import org.json.JSONArray
import org.json.JSONObject

/**
 * The app live TV used to be in, if this TV still has it. What was set up there can be brought here, and once it has been
 * nothing here needs it. None of this is for the main thread.
 */
object Ferry {
    const val PACKAGE = "dev.sysmoon.ferry"
    @JvmField var BASE = "http://127.0.0.1:8765"
    private val token get() = Hub.prefs.getString("ferry.token", "").orEmpty()
    private val auth get() = mapOf("Authorization" to "Bearer $token")

    /** On this TV and able to run. One that's been switched off in Android's settings is as good as gone. */
    val installed get() = runCatching { Hub.app.packageManager.getApplicationInfo(PACKAGE, 0).enabled }.getOrDefault(false)
    /** It has let this TV's Harbour in. */
    val paired get() = token.isNotEmpty()

    fun pair(pin: String) {
        val token = Net.json("$BASE/api/pair", body = JSONObject().put("pin", pin).put("label", "Harbour")).getString("token")
        Hub.prefs.edit().putString("ferry.token", token).apply()
    }

    /** Everything set up in it, logins included. */
    fun setup(): LiveSetup = Backup.read(Net.text("$BASE/api/export?secrets=1", auth, readTimeout = 60_000))

    fun reminders(): List<Told> = JSONArray(Net.text("$BASE/api/reminders", auth)).let { a -> List(a.length()) { told(a.getJSONObject(it)) } }

    /** The TV it was being kept in step with, if any. */
    fun following(): String = runCatching { Net.json("$BASE/api/sync", auth).run { if (optBoolean("following")) optString("name") else "" } }.getOrDefault("")

    /** What has come due in it. For as long as it's here somebody may still set one, and it won't say so itself while Harbour is on. */
    fun due(): List<LiveCards.Bell> = if (!paired) emptyList() else runCatching {
        JSONArray(Net.text("$BASE/api/reminders/take", auth, JSONObject())).let { a -> List(a.length()) { a.getJSONObject(it) } }
            .map { o -> told(o).let { LiveCards.Bell(o.optString("channelId"), it.channel, it.title, it.start, it.stop, it.match.orEmpty()) } }
    }.getOrDefault(emptyList())

    /** Has it leave Home Assistant to Harbour, as there can only be one of this TV there. True once that's certain. */
    fun hush(): Boolean = paired && runCatching {
        val o = Net.json("$BASE/api/mqtt", auth)
        if (o.optBoolean("enabled")) Net.text("$BASE/api/mqtt", auth, JSONObject(o.toString()).put("enabled", false), method = "PUT")
        true
    }.getOrDefault(false)

    private fun told(o: JSONObject) = Told(o.optString("channel"), o.optString("title"), o.getLong("start"), o.getLong("stop"), o.optString("fixtureId").takeIf { it.isNotEmpty() && it != "null" })
}
