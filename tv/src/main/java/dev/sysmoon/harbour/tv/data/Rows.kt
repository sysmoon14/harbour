package dev.sysmoon.harbour.tv.data

import java.security.MessageDigest

/** What it takes to keep the channels and their listings, wherever they come from. */
internal object Rows {
    /** Rows per statement: SQLite takes 999 variables. */
    const val CHUNK = 500
    const val HOUR = 3_600_000L
    const val DAY = 24 * HOUR
    const val USER_AGENT = "Harbour/0.1 (Android TV)"

    /** Writes only the rows that differ, so lists on screen aren't rebuilt for nothing. True if any did. */
    suspend fun replace(db: TvDatabase, sourceId: Long, rows: List<ChannelEntity>): Boolean {
        val dao = db.channels()
        val old = dao.idsForSource(sourceId).toHashSet()
        val gone = old - rows.mapTo(HashSet()) { it.id }
        gone.chunked(CHUNK).forEach { dao.deleteIds(it) }
        var changed = gone.isNotEmpty()
        for (some in rows.chunked(CHUNK)) {
            val stored = if (old.isEmpty()) emptyMap() else dao.byIds(some.map { it.id }).associateBy { it.id }
            val different = some.filter { stored[it.id] != it }
            if (different.isNotEmpty()) { dao.upsert(different); changed = true }
        }
        return changed
    }

    /** Listings past their channel's catch-up window, and those of channels that aren't here any more. */
    suspend fun dropOldListings(db: TvDatabase) {
        val now = System.currentTimeMillis()
        val dao = db.programmes()
        val channels = db.channels().allEpgKeys().toHashSet()
        dao.keys().filter { it !in channels }.chunked(CHUNK).forEach { dao.deleteAll(it) }
        dao.deletePast(now - HOUR)
        db.channels().catchupKeys().map { it.days }.distinct().forEach { dao.deleteArchived(it, now - archiveMs(it)) }
    }

    fun archiveMs(days: Int) = days.coerceAtMost(7) * DAY

    /** How long to wait after a guide has failed [failures] times before: half an hour, doubling to 8 hours. */
    fun guideRetryDelay(failures: Int): Long = (HOUR / 2) shl failures.coerceIn(0, 4)

    fun reason(e: Throwable) = e.message ?: e.javaClass.simpleName

    /**
     * The first 8 bytes of a digest, in hex. Favourites and choices are kept under it, so it can never come out differently.
     * Written out by hand because a playlist can have tens of thousands of entries, and format() was most of the work.
     */
    fun channelId(sourceId: Long, tvgId: String?, name: String): String {
        val raw = "$sourceId|${tvgId.orEmpty()}|$name"
        val digest = MessageDigest.getInstance("SHA-1").digest(raw.toByteArray())
        return String(CharArray(16) { HEX[(digest[it / 2].toInt() shr if (it % 2 == 0) 4 else 0) and 15] })
    }

    private const val HEX = "0123456789abcdef"

    /** Pseudo source ids for backup guide data, so each fill can replace its own rows. */
    const val SKY_GUIDE_SOURCE = -1L
    const val BACKUP_GUIDE_SOURCE = -2L
    /** Other countries' sports guides (epgshare01). */
    const val SPORTS_GUIDE_SOURCE = -3L
}
