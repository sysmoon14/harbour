package dev.sysmoon.harbour.link

import android.os.SystemClock
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.FerryCards
import dev.sysmoon.harbour.core.Row
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ferry on this TV. */
class FerryLink {
    private val token get() = Hub.prefs.getString("ferry.token", "").orEmpty()
    private val auth get() = mapOf("Authorization" to "Bearer $token")
    private var at = 0L

    // Main thread.
    private var cards = emptyList<Card>()
    private var showing = emptyMap<String, FerryCards.Showing>()
    private var popular = FerryCards.Popular(emptyList(), emptyMap())
    private val clock = SimpleDateFormat("HH:mm", Locale.UK)

    /** [home] is when you have just come back, perhaps from changing your favourites. */
    fun refresh(home: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (token.isEmpty() || (at > 0 && now - at < if (home) 20_000 else 10 * 60_000)) return tick()
        at = now
        Hub.background("Ferry favourites") {
            val next = try { FerryCards.favourites(Net.text("$BASE/api/favourites", auth)) } catch (e: Exception) {
                // Ferry may still be waking up with the TV.
                Hub.main.post { at = now - 8 * 60_000 }
                throw e
            }
            // An older Ferry doesn't know what's on. The channels are still worth having.
            val on = runCatching { FerryCards.showing(Net.text("$BASE/api/favourites/now", auth)) }.getOrDefault(emptyMap())
            val most = runCatching { FerryCards.popular(Net.text("$BASE/api/popular/now", auth)) }.getOrDefault(FerryCards.Popular(emptyList(), emptyMap()))
            Hub.main.post { cards = next; showing = on; popular = most; tick() }
        }
    }

    /** Every minute while the home screen is showing: moves the bars along, and asks again before the listings run out. */
    fun tick() {
        if (cards.isEmpty() && popular.cards.isEmpty()) return
        val now = System.currentTimeMillis()
        val mine = FerryCards.on(cards, showing, now) { clock.format(Date(it)) } + FerryCards.links
        // Only what is still on, and never for a child: what everyone's watching at ten at night isn't for them.
        val most = if (Hub.silo.young) emptyList() else FerryCards.on(popular.cards, popular.showing, now) { clock.format(Date(it)) }.filter { it.now.isNotEmpty() }
        Hub.lay(Hub.LIVE, if (most.isEmpty()) listOf(Row("only", "", mine)) else listOf(Row("only", "Your channels", mine), Row(POPULAR, "Popular now", most)), save = null)
        // Popular last night is no use this morning, so only your own are kept for next time.
        if (mine != saved) { saved = mine; Hub.keep(Hub.LIVE, listOf(Row("only", "", mine))) }
    }

    fun pair(pin: String) {
        val token = Net.json("$BASE/api/pair", body = JSONObject().put("pin", pin).put("label", "Harbour")).getString("token")
        Hub.prefs.edit().putString("ferry.token", token).apply()
        at = 0
    }

    private var saved = emptyList<Card>()

    companion object {
        const val POPULAR = "popular"
        @JvmField var BASE = "http://127.0.0.1:8765"
    }
}
