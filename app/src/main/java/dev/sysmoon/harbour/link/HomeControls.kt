package dev.sysmoon.harbour.link

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Build
import android.util.Log
import dev.sysmoon.harbour.BuildConfig
import dev.sysmoon.harbour.Hub
import dev.sysmoon.harbour.core.LiveCards
import dev.sysmoon.harbour.core.Releases
import dev.sysmoon.harbour.live.Viewer
import dev.sysmoon.harbour.setup.SetupPage
import dev.sysmoon.harbour.tv.Tv
import dev.sysmoon.harbour.tv.home.Bridge
import dev.sysmoon.harbour.tv.home.Crash
import dev.sysmoon.harbour.tv.home.Hands
import dev.sysmoon.harbour.tv.home.Known
import dev.sysmoon.harbour.tv.home.Quality
import dev.sysmoon.harbour.tv.home.Self
import dev.sysmoon.harbour.tv.home.Side
import dev.sysmoon.harbour.tv.home.Version
import dev.sysmoon.harbour.tv.home.bridge
import dev.sysmoon.harbour.tv.home.home
import dev.sysmoon.harbour.tv.home.keep
import dev.sysmoon.harbour.tv.home.known
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Live TV in Home Assistant: what's on, as things to see there, and buttons that change it. Off until it's told where Home Assistant's
 * broker is, and then the same TV there that Ferry made, if it did. What Harbour hears from Home Assistant is another matter: see [HouseLink].
 */
class HomeControls(private val context: Context, private val tv: Tv, private val scope: CoroutineScope) : Self, Hands {
    private val net = context.getSystemService(ConnectivityManager::class.java)
    private val nets = MutableStateFlow(0)
    private val back = object : ConnectivityManager.NetworkCallback() { override fun onAvailable(network: Network) { nets.update { it + 1 } } }
    private val version = MutableStateFlow(Version(BuildConfig.VERSION_NAME))
    private val changed: () -> Unit = { version.value = Hub.updates.ready.let { r -> Version(BuildConfig.VERSION_NAME, r?.version, r?.let { "https://github.com/${Releases.REPO}/releases/tag/v${it.version}" }, r?.title) } }

    val bridge: Bridge = tv.bridge(this, Side(BuildConfig.VERSION_NAME, { if (SetupPage.kept) runCatching { SetupPage.address() }.getOrNull() else null }, ::quality, Hub.live.bedtime, version, ::crash, Hub.live.happened, this), nets, scope)

    fun start() {
        Hub.main.post { changed(); Hub.listen(changed) }
        runCatching { net.registerDefaultNetworkCallback(back) }.onFailure { Log.w("Harbour", "Networks can't be watched", it) }
        scope.launch { bridge.run(tv.home) }
    }

    fun stop() { Hub.main.post { Hub.forget(changed) }; runCatching { net.unregisterNetworkCallback(back) } }

    // Who this TV is.

    override suspend fun kept() = tv.known()
    override suspend fun keep(me: Known) = tv.keep(me)
    override val name get() = Follow.name
    override val was get() = Hub.prefs.getString(WAS, null)
    override suspend fun alone() = withContext(Dispatchers.IO) { !Ferry.installed || Ferry.hush() }

    // What there is to say.

    private fun quality(): Quality? = Hub.live.signal()?.takeIf { it.height > 0 }?.let { s ->
        Quality("${s.width}\u00d7${s.height}", Math.round(s.frames).takeIf { it > 0 }, s.rate.takeIf { it > 0 }, s.picture.ifEmpty { null }, s.sound.ifEmpty { null }, s.dropped, (s.ahead / 1000).toInt())
    }

    /** Android keeps note of the last few times, and why. */
    private fun crash(): Crash? {
        if (Build.VERSION.SDK_INT < 30) return null
        val last = runCatching { context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(context.packageName, 0, 20) }.getOrNull().orEmpty().firstOrNull { it.reason in FELL } ?: return null
        val why = when (last.reason) { ApplicationExitInfo.REASON_ANR -> "It stopped answering"; ApplicationExitInfo.REASON_LOW_MEMORY -> "The TV ran out of memory"; else -> "It crashed" }
        val where = if (last.reason == ApplicationExitInfo.REASON_ANR) "" else runCatching { last.traceInputStream?.bufferedReader()?.use { r -> r.lineSequence().map(String::trim).filter { it.startsWith("at dev.sysmoon") }.take(3).joinToString(" | ") } }.getOrNull().orEmpty()
        return Crash(last.timestamp, listOf(why, last.description.orEmpty()).filter { it.isNotEmpty() }.joinToString(": ").take(300), if (last.timestamp > installed()) BuildConfig.VERSION_NAME else "an earlier version", where)
    }
    private fun installed() = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }.getOrDefault(0L)

    // What's asked for. Whoever is watching has it done at once, and otherwise the home screen opens on it.

    override fun watch(id: String) { Hub.main.post { FrontDoor.follow(context, LiveCards.CHANNEL + Uri.encode(id)) } }
    override fun retune(id: String) = ask("stream", id)
    override fun sleep(minutes: Int) = ask("sleep", "$minutes")
    override fun press(key: String) { Hub.main.post { if (Hub.live.asked?.invoke(key, "") != true && key in OPENS) Viewer.last()?.let { FrontDoor.follow(context, LiveCards.CHANNEL + Uri.encode(LiveCards.channel(it))) } } }
    private fun ask(what: String, how: String) { Hub.main.post { Hub.live.asked?.invoke(what, how) } }
    override fun update(look: Boolean) { Hub.main.post { Hub.updates.look(now = true) { if (!look && Hub.updates.ready != null) install() } } }
    private fun install() {
        // Android asks before putting it on, and only whoever is looking at Harbour can be asked.
        if (Hub.updates.front == null) FrontDoor.open(context)
        Hub.main.postDelayed({ if (Hub.updates.front != null) Hub.updates.install { Log.i("Harbour", "Update: $it") } }, if (Hub.updates.front == null) 3_000 else 0)
    }

    companion object {
        /** What Ferry called this TV. */
        const val WAS = "live.was"
        /** With nothing on, these put on what was on last. */
        private val OPENS = setOf("up", "down", "previous_channel")
        private val FELL = setOf(ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_LOW_MEMORY)
    }
}
