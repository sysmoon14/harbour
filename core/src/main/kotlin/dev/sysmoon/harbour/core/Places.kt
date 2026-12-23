package dev.sysmoon.harbour.core

/** One of the places a film's file says it can be begun from: when that is, whose it is, and how far into the file. */
class Place(val time: Long, val track: Long, val at: Long)

object Places {
    /** The ones there is a whole picture at. Files list where subtitles are as well, and there is nothing to show there until the next whole picture. */
    fun whole(all: List<Place>, pictures: Set<Long>): List<Place> {
        val own = all.filter { it.track in pictures }
        // With hardly any of its own, anywhere is better than reading the film from the top.
        return (if (own.size < 2) all else own).distinctBy { it.time }
    }
}
