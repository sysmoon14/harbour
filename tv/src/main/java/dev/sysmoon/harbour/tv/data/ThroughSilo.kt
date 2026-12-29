package dev.sysmoon.harbour.tv.data

import androidx.room.withTransaction
import dev.sysmoon.harbour.tv.Logs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Live TV by way of Silo, for a TV that isn't to ask the providers itself. Silo gives the channels, the guide and every stream, so a
 * channel that several screens are on is only taken from the provider once. The playlists stay set up here, and everything that has been
 * said about a channel is kept under the name it has there, so going back to them is only a matter of downloading them again.
 */
class ThroughSilo(private val repository: ChannelRepository, private val db: TvDatabase, private val settings: Settings, private val dir: File, private val door: SiloDoor?) {
    /** Silo's list as it was last, and which of the rows here each channel is. */
    @Serializable
    private class Kept(val channels: List<SiloChannel>, val rows: Map<String, String> = emptyMap(), val at: Long = 0, val laid: Long = 0, val guide: Long = 0, val whole: Long = 0)

    private val feed = door?.let(::SiloFeed)
    private val listFile = File(dir, "silo-channels.json")
    private val knownFile = File(dir, "silo-known.jsonl")
    @Volatile private var kept: Kept? = null
    @Volatile private var read = false

    /** There's a Silo here to go through. */
    val possible get() = door?.ready == true
    suspend fun on(): Boolean = door != null && settings.throughSilo()
    /** Why the last try came to nothing. */
    @Volatile var trouble: String? = null
        private set
    /** When Silo's list was last read, and how many channels were in it. */
    suspend fun last(): Pair<Long, Int>? = kept()?.let { it.at to it.channels.size }

    private suspend fun kept(): Kept? {
        if (!read) withContext(Dispatchers.IO) { kept = runCatching { json.decodeFromString(Kept.serializer(), listFile.readText()) }.getOrNull(); read = true }
        return kept
    }
    private suspend fun keep(k: Kept) = withContext(Dispatchers.IO) {
        put(listFile) { it.write(json.encodeToString(Kept.serializer(), k)) }
        kept = k
        read = true
    }
    private fun put(file: File, write: (java.io.Writer) -> Unit) {
        val part = File(file.path + ".part")
        part.bufferedWriter().use(write)
        check(part.renameTo(file)) { "couldn\u2019t write ${file.name}" }
    }

    // ---- Turning it on and off

    /** Checks that Silo has channels to give, and has them all come from there from now on. The guide work does the rest. */
    suspend fun begin() {
        check(possible) { "sign in to Silo on this TV first" }
        val some = withContext(Dispatchers.IO) { try { feed!!.channels() } catch (e: java.io.IOException) { throw IllegalStateException("Silo didn\u2019t answer. Is live TV set up there?", e) } }
        check(some.isNotEmpty()) { "Silo has no live channels for you yet" }
        settings.setThroughSilo(true)
        stale()
    }

    /** Back to the providers. What's here still plays, straight from them, until their own lists have come. */
    suspend fun end() {
        settings.setThroughSilo(false)
        trouble = null
        withContext(Dispatchers.IO) { listFile.delete(); knownFile.delete() }
        kept = null
        read = true
        db.sources().all().filter { it.url == SiloLineup.PREFIX }.forEach { repository.deleteSource(it.id) }
    }

    /** Everything is read again next time, whether or not it's due. */
    suspend fun stale() { kept()?.let { keep(Kept(it.channels, it.rows, it.at)) } }

    /** The channels as they come from the providers, before Silo's take their place. */
    private suspend fun remember() {
        val all = db.sources().all().flatMap { db.channels().forSource(it.id) }.filter { !it.streamUrl.startsWith(SiloLineup.PREFIX) }
        withContext(Dispatchers.IO) {
            // Copies of a channel only matter where one of them could have been picked.
            put(knownFile) { out -> for (c in all) if (c.primaryId == null || !c.hidden) { out.write(json.encodeToString(KnownChannel.serializer(), KnownChannel(c))); out.write("\n") } }
        }
    }
    private suspend fun known(): List<KnownChannel> = withContext(Dispatchers.IO) {
        if (knownFile.exists()) knownFile.useLines { lines -> lines.map { json.decodeFromString(KnownChannel.serializer(), it) }.toList() } else emptyList()
    }

    // ---- Keeping up with it

    /** Reads Silo's list, and as much of its guide as is due. Throws nothing: [trouble] says what went wrong, and what was here stays. */
    internal suspend fun refresh() {
        try {
            check(possible) { "somebody has to sign in to Silo here again, or enter their PIN" }
            val began = System.currentTimeMillis()
            val all = withContext(Dispatchers.IO) { feed!!.channels() }
            check(all.isNotEmpty()) { "it has no live channels" }
            if (!knownFile.exists()) remember()
            val old = kept()
            val changed = old == null || old.channels.map { it.same } != all.map { it.same }
            keep(Kept(all, old?.rows.orEmpty(), began, old?.laid ?: 0, old?.guide ?: 0, old?.whole ?: 0))
            // The address of a picture is only good for a day.
            if (changed || began - (old?.laid ?: 0) > LAY_MS) lay()
            val now = kept()!!
            val whole = began - now.whole > WHOLE_MS
            if (whole || changed || began - now.guide > GUIDE_MS) {
                val got = guide(began, whole)
                keep(Kept(all, now.rows, began, now.laid, began, if (whole) began else now.whole))
                repository.dropOldListings()
                Logs.i(TAG, "Silo: ${all.size} channels, ${if (whole) "the whole guide" else "today\u2019s guide"}, $got changes, in ${System.currentTimeMillis() - began} ms")
            }
            for (s in db.sources().all()) {
                db.sources().channelsDone(s.id, s.url, began, db.channels().countForSource(s.id), null, guideBy = 0)
                db.sources().guideDone(s.id)
            }
            trouble = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logs.w(TAG, "Silo's channels", e)
            trouble = e.message ?: e.javaClass.simpleName
        }
    }

    /** Puts the channels Silo has into the lists here, with whatever has been chosen for each. */
    internal suspend fun lay() {
        val k = kept() ?: return
        // A TV that never had a playlist of its own still needs something for its channels to belong to.
        val sources = db.sources().all().ifEmpty { db.sources().insert(SourceEntity(name = "Silo", type = SourceType.M3U, url = SiloLineup.PREFIX)); db.sources().all() }
        val before = known()
        val found = SiloLineup.match(k.channels, before)
        val most = found.values.groupingBy { it.source }.eachCount()
        val main = sources.maxByOrNull { most[it.id] ?: 0 }!!.id
        val listed = k.channels.map { s -> s.logo?.let { s.copy(logo = door!!.address(it)) } ?: s }
        val rows = SiloLineup.rows(listed, found, sources.mapTo(HashSet()) { it.id }, main) { it }
        val copies = before.groupBy { it.source }
        for (s in sources) repository.writeSilo(s.id, rows.filter { it.sourceId == s.id }, copies[s.id].orEmpty())
        keep(Kept(k.channels, rows.associate { it.id to k.channels[it.position].id }, k.at, System.currentTimeMillis(), k.guide, k.whole))
        Logs.i(TAG, "Silo: ${rows.size} channels, ${found.size} of them known here already")
    }

    /** Reads what's on: until this time tomorrow, or all there is. Returns how much of it was news. */
    private suspend fun guide(now: Long, whole: Boolean): Int {
        val rows = kept()!!.rows
        val ids = db.channels().allPrimaries()
        val keys = HashMap<String, String>()
        val used = HashSet<String>()
        // Two channels can go by one name in the guide. It has room for what one of them has on.
        for (c in ids.sortedBy { it.position }) rows[c.id]?.let { silo -> if (used.add(c.epgKey)) keys[silo] = c.epgKey }
        fun entity(l: SiloFeed.Listing) = keys[l.channel]?.let { ProgrammeEntity(it, l.start, l.stop, l.title ?: SHORT, l.more?.ifBlank { null }, SOURCE) }

        val first = ArrayList<ProgrammeEntity>()
        val from = now - NOW_MS
        var reached = feed!!.guide(from, from + DAY) { l -> entity(l)?.let(first::add) }
        check(first.isNotEmpty() || !db.programmes().hasUpcoming(SOURCE, now)) { "it sent an empty guide" }
        // The providers' own listings would stay in front of these, so they go once there's something to put in their place.
        if (first.isNotEmpty()) while (db.programmes().deleteOthers(SOURCE, SOME) > 0) Unit
        val writer = ListingWriter(db.programmes(), SOURCE)
        first.forEach { writer.add(it) }
        if (whole) reached = feed.guide(reached, from + 14 * DAY) { l -> entity(l)?.let { writer.add(it) } }
        db.withTransaction {
            writer.finish(until = if (whole) Long.MAX_VALUE else reached)
            if (whole) writer.dropUnlisted(used, now)
        }
        return writer.changes
    }

    // ---- What the rest of live TV asks

    /** What Silo calls [c], if that's who it's to be asked for. */
    suspend fun id(c: ChannelEntity): String? {
        if (c.streamUrl.startsWith(SiloLineup.PREFIX)) return c.streamUrl.removePrefix(SiloLineup.PREFIX)
        return if (on()) kept()?.rows?.get(c.id) else null
    }

    private val told = object : LinkedHashMap<String, String>(64, .75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, String>) = size > 300 }

    /** What the guide says about what [c] has on at [at]. The guide is read without that, as there's so much of it. */
    suspend fun about(c: ChannelEntity, at: Long): String {
        val silo = id(c) ?: return ""
        val key = "$silo $at"
        synchronized(told) { told[key] }?.let { return it }
        return withContext(Dispatchers.IO) { feed?.about(silo, at) }.orEmpty().also { synchronized(told) { told[key] = it } }
    }

    companion object {
        private const val TAG = "ThroughSilo"
        private const val HOUR = 3_600_000L
        private const val DAY = 24 * HOUR
        /** How old today's guide, the whole of it, and the pictures can get. */
        private const val GUIDE_MS = 3 * HOUR
        private const val WHOLE_MS = 12 * HOUR
        private const val LAY_MS = 12 * HOUR
        private const val NOW_MS = HOUR / 2
        /** Listings to clear out at a time, so nobody has to wait long for the database. */
        private const val SOME = 20_000
        const val SOURCE = ChannelRepository.SILO_GUIDE_SOURCE
        private const val SHORT = "Short programmes"
        private val json = Json { ignoreUnknownKeys = true }
    }
}
