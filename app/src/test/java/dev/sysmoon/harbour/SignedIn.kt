package dev.sysmoon.harbour

import dev.sysmoon.harbour.setup.SetupPage
import dev.sysmoon.harbour.setup.SetupServer
import dev.sysmoon.harbour.tv.data.Stars
import dev.sysmoon.harbour.tv.follow
import dev.sysmoon.harbour.tv.support
import org.json.JSONObject
import org.junit.Assert.assertEquals
import java.net.HttpURLConnection
import java.net.URL

// What the tests of live TV begin with: a TV that's signed in to Silo, and somebody at the page for setting it up.

/** This TV is signed in at [url], as [who]. */
internal fun signedIn(url: String, who: String = "dad") {
    for (db in listOf("tv.db", "silo.db")) Hub.app.deleteDatabase(db)
    Hub.prefs.edit().clear().putString("silo.url", url).putString("silo.access", "t").putString("silo.refresh", "r").putString("silo.profile", who).commit()
}

/** And no longer is. */
internal fun signedOut() {
    Hub.prefs.edit().clear().commit()
    fun set(name: String, v: Any?) = Hub.silo.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(Hub.silo, v)
    set("profiles", emptyList<Any>()); set("profile", null)
}

/** The settings outlive a test, and whatever another left in them isn't for this one. */
internal fun fresh() = Hub.live.own.ask { settings.editStars { Stars() }; settings.editChildren { emptyMap() }; support(emptyList()); follow(listOf("PREMIER_LEAGUE")) }

/** Somebody with a phone, at the page. */
internal class Phone(private val until: (String, () -> Boolean) -> Unit) {
    private var key = ""
    fun open() {
        SetupPage.show(true)
        until("the page") { runCatching { ask("/api/unlock", JSONObject().put("pin", SetupPage.pin)).second.optString("key") }.getOrDefault("").isNotEmpty() }
        key = ask("/api/unlock", JSONObject().put("pin", SetupPage.pin)).second.getString("key")
    }
    fun ask(path: String, body: JSONObject? = null, with: String = key): Pair<Int, JSONObject> {
        val c = URL("http://127.0.0.1:${SetupServer.PORT}$path").openConnection() as HttpURLConnection
        if (with.isNotEmpty()) c.setRequestProperty("X-Key", with)
        if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body.toString().toByteArray()) } }
        val code = c.responseCode
        return code to JSONObject((if (code < 400) c.inputStream else c.errorStream).use { it.readBytes().toString(Charsets.UTF_8) })
    }
    fun tv(path: String = "", body: JSONObject? = null): JSONObject = ask("/api/tv$path", body).let { (code, o) -> if (code != 200) throw AssertionError("$path: $o"); o }
    fun wrong(path: String, body: JSONObject): String = ask("/api/tv$path", body).let { (code, o) -> assertEquals("$path: $o", 400, code); o.getString("error") }
}
internal fun of(vararg p: Pair<String, Any?>) = JSONObject().apply { p.forEach { (k, v) -> put(k, v) } }
internal fun JSONObject.list(key: String) = getJSONArray(key).let { a -> List(a.length()) { a.getJSONObject(it) } }
