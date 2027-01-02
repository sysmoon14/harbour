package dev.sysmoon.harbour.tv.net

import dev.sysmoon.harbour.tv.Feed
import dev.sysmoon.harbour.tv.Listed
import dev.sysmoon.harbour.tv.data.Rows
import dev.sysmoon.harbour.tv.data.Fixture
import dev.sysmoon.harbour.tv.data.ProgrammeEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.KSerializer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** Harbour channels, for a TV that has its channels from Silo: what Silo can't say about them, or do. [link] is where it is and what lets this TV in, or null without one. */
class FarTv(http: OkHttpClient, private val link: () -> Link?) {
    /** Where it is, and what this TV says to be let in. [round]: this TV never goes to a provider but by its VPN, whatever it says. */
    data class Link(val url: String, val pass: String, val round: Boolean = false)
    /** It isn't answering, or it won't have this TV. */
    class Away(message: String, cause: Throwable? = null) : IOException(message, cause)

    // It's on the same network, so if it's there it says so straight away.
    private val quick = http.newBuilder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
    private val patient = quick.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()

    /** There's one to ask. Whether it answers is another matter. */
    val here get() = link() != null
    /** Which one didn't answer, and when. */
    @Volatile private var missed: Pair<Link, Long>? = null
    /** It didn't answer only just now, and would most likely be the same wait again. */
    val away get() = missed?.let { (l, at) -> l == link() && (System.nanoTime() - at) / 1_000_000 < AWAY_MS } == true
    /** See [Link.round]. */
    val round get() = link()?.round == true

    private fun open(what: String, body: String? = null, client: OkHttpClient = quick): Response {
        val l = link() ?: throw Away("There\u2019s no Harbour channels to ask")
        val r = Request.Builder().url(l.url.trimEnd('/') + "/tv/" + what).header("X-Tv", l.pass).header("User-Agent", Rows.USER_AGENT)
        body?.let { r.post(it.toRequestBody(JSON)) }
        val a = try { client.newCall(r.build()).execute() } catch (e: IOException) {
            // Nobody wanted it any more, which says nothing of whether it's there.
            if (!Thread.currentThread().isInterrupted) missed = l to System.nanoTime()
            throw Away("Harbour channels isn\u2019t answering", e)
        }
        missed = null
        if (a.isSuccessful) return a
        a.close()
        throw Away(when (a.code) { 401 -> "Harbour channels doesn\u2019t know this TV any more"; 503 -> "Harbour channels isn\u2019t ready yet"; else -> "Harbour channels answered ${a.code}" })
    }

    private suspend fun <T> ask(kind: KSerializer<T>, what: String, body: String? = null): T = runInterruptible(Dispatchers.IO) {
        open(what, body).use { a -> try { Far.json.decodeFromString(kind, a.body!!.string()) } catch (e: IllegalArgumentException) { throw Away("Harbour channels said something else entirely", e) } }
    }
    private suspend fun <T, B> tell(kind: KSerializer<T>, what: String, body: B, of: KSerializer<B>): T = ask(kind, what, Far.json.encodeToString(of, body))
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** The channels Silo has been given. */
    suspend fun channels(): Far.Channels = ask(Far.Channels.serializer(), "channels")
    /** Any one at all: with "=" before it, that stream rather than the channel it belongs to. */
    suspend fun channel(id: String): Far.Channel? = ask(Far.Channels.serializer(), "channel?id=${enc(id)}").channels.firstOrNull()

    suspend fun play(id: String, tried: Collection<String>, most: Int?, polite: Boolean): Far.Play =
        ask(Far.Play.serializer(), "play?id=${enc(id)}&tried=${enc(tried.joinToString(","))}&most=${most ?: ""}&polite=$polite")
    suspend fun replay(id: String, start: Long, stop: Long, at: Long): Far.Play = ask(Far.Play.serializer(), "replay?id=${enc(id)}&start=$start&stop=$stop&at=$at")

    suspend fun streams(id: String): List<Feed> = ask(Far.Streams.serializer(), "streams?id=${enc(id)}").streams.map { it.feed() }
    suspend fun pick(id: String, stream: String?) { tell(Far.Streams.serializer(), "pick", Far.Pick(id, stream), Far.Pick.serializer()) }
    suspend fun failed(id: String, stream: String) { tell(Far.Play.serializer(), "failed", Far.Pick(id, stream), Far.Pick.serializer()) }

    /** Silo has [id] playing here, or it was left before that could be said: either way there's nothing the matter with the stream it was sent to. */
    suspend fun well(id: String) { ask(Far.Play.serializer(), "well?id=${enc(id)}") }

    /** Everything the providers have, by their own categories. */
    suspend fun groups(): List<Listed> = ask(Far.Groups.serializer(), "groups").groups.map { Listed(it.id, it.name, it.count) }
    /** Any stream at all with [text] in its name. */
    suspend fun search(text: String): List<Far.Channel> = ask(Far.Channels.serializer(), "search?q=" + enc(text)).channels
    suspend fun group(id: String): List<Far.Channel> = ask(Far.Channels.serializer(), "group?id=${enc(id)}").channels
    /** What's on channels that aren't among this TV's own, or what was on those that are. */
    suspend fun listings(keys: Collection<String>, from: Long, until: Long): Map<String, List<ProgrammeEntity>> =
        tell(Far.Listings.serializer(), "listings", Far.Wanted(keys.toList(), from, until), Far.Wanted.serializer()).on.mapValues { (key, all) -> all.map { it.on(key) } }

    /** Channels that may have [f], best first, a little more of the list each time. */
    fun match(f: Fixture, together: Int): Flow<List<Far.Lead>> = flow {
        open("match", Far.json.encodeToString(Far.Match.serializer(), Far.Match.of(f, together)), patient).use { a ->
            val lines = a.body!!.charStream().buffered()
            coroutineScope {
                // Nobody wants the rest any more, and it could be a while before there's another line to notice that at.
                val off = launch { try { awaitCancellation() } finally { a.close() } }
                while (true) {
                    val line = try { lines.readLine() } catch (e: IOException) { currentCoroutineContext().ensureActive(); throw Away("Harbour channels stopped answering", e) } ?: break
                    if (line.isNotBlank()) emit(Far.json.decodeFromString(Far.Leads.serializer(), line).leads)
                }
                off.cancel()
            }
        }
    }.flowOn(Dispatchers.IO)
    /** [competition] was watched on these for long enough to say that they show it. */
    suspend fun showed(competition: String, rows: List<String>) { tell(Far.Play.serializer(), "showed", Far.Showed(competition, rows), Far.Showed.serializer()) }

    /** [competition]'s matches from the day that's [from] on, for [days] after that, no older than [age]. Harbour channels may have to ask for them first. */
    suspend fun games(competition: String, from: Long, days: Int, age: Long): Far.Games = ask(Far.Games.serializer(), "scores?of=${enc(competition)}&from=$from&days=$days&age=$age")
    suspend fun teams(competition: String): List<Far.Side> = ask(Far.Teams.serializer(), "teams?of=${enc(competition)}").teams
    suspend fun ideas(asked: Far.Asked): Far.Ideas = tell(Far.Ideas.serializer(), "ideas", asked, Far.Asked.serializer())

    private companion object { val JSON = "application/json".toMediaType(); const val AWAY_MS = 30_000L }
}
