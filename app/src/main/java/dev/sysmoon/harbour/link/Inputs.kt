package dev.sysmoon.harbour.link

import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.Card
import dev.sysmoon.harbour.core.Socket
import dev.sysmoon.harbour.core.Sockets

/** What is plugged into the back of the TV. The TV's own app shows the picture; this only says which. */
class Inputs(private val context: Context, private val found: (List<Card>) -> Unit) {
    /** Missing on anything that isn't a TV. */
    private val manager: TvInputManager? = context.getSystemService(TvInputManager::class.java)
    private var last: List<Card>? = null

    init {
        // Something being switched on, plugged in or given a name.
        manager?.registerCallback(object : TvInputManager.TvInputCallback() {
            override fun onInputStateChanged(id: String, state: Int) = refresh()
            override fun onInputAdded(id: String) = refresh()
            override fun onInputRemoved(id: String) = refresh()
            override fun onInputUpdated(id: String) = refresh()
            override fun onTvInputInfoUpdated(info: TvInputInfo) = refresh()
        }, Hub.main)
    }

    fun refresh() {
        val tv = manager ?: return
        Hub.background("Inputs") {
            val all = tv.tvInputList
            val cards = Sockets.cards(all.filter { it.type == TvInputInfo.TYPE_HDMI && it.isPassthroughInput && it.parentId == null && !it.isHidden(context) }.map { port ->
                // Your own name for it, or what the thing on the end of the cable calls itself.
                val name = port.loadCustomLabel(context) ?: all.firstOrNull { it.parentId == port.id }?.loadLabel(context)
                Socket(port.id, port.loadLabel(context)?.toString().orEmpty().ifBlank { "HDMI" }, name?.toString().orEmpty(), runCatching { tv.getInputState(port.id) }.getOrNull() == TvInputManager.INPUT_STATE_CONNECTED)
            })
            Hub.main.post { if (cards != last) { last = cards; found(cards) } }
        }
    }

    companion object {
        fun open(card: Card) = Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(card.target))
    }
}
