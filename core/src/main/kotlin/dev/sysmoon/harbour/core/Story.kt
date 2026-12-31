package dev.sysmoon.harbour.core

import org.json.JSONObject
import java.net.URLEncoder

/**
 * What Silo can tell of a story: the last things anybody said, what has happened so far, and the answer to a question. Silo calls it
 * Understory, and whoever looks after the Silo has to turn it on. Each recap and each answer costs them something, so none is asked
 * for until somebody in the room has.
 */
object Story {
    const val SAID = "just-said"
    const val RECAPS = "recaps"
    const val ASK = "ask"
    val ALL = setOf(SAID, RECAPS, ASK)
    /** Where Silo says which of them it does. */
    const val CAN = "/capabilities/watch-companion"

    /** Goes under every recap and every answer. */
    const val CARE = "Written by AI from the subtitles, so it may get things wrong."
    const val WRITING = "Silo is writing this now, which can take a minute the first time. Then it\u2019s kept."
    const val SOME = "Silo couldn\u2019t write all of this. Try again later."
    const val NONE = "Silo couldn\u2019t write this one. Try again later."
    const val SILENT = "Silo isn\u2019t answering"

    /** Nothing can be said of a film they've only just begun. */
    const val BEGUN = 120.0
    /** In what it's to be written, for somebody who hasn't told Silo what they read. */
    private const val TONGUE = "en-GB"

    fun can(o: JSONObject): Set<String> = if (o.said("state") != "available" || !o.optBoolean("allowed")) emptySet()
        else listOf("just_said" to SAID, "recaps" to RECAPS, "ask" to ASK).filter { o.optBoolean(it.first) }.mapTo(HashSet()) { it.second }

    /**
     * How the recaps of [id] stand, which has none of them written. By itself it's for whatever Play would begin, as far as they
     * got with it. With a [file] it's for what's on, [at] that many seconds in.
     */
    fun recaps(id: String, file: String = "", at: Double = 0.0): String = "/watch/${enc(id)}/companion?open=last_season&app_language=$TONGUE" +
        (if (file.isEmpty()) "" else "&file_id=${enc(file)}" + if (at >= BEGUN) "&at=${at.toLong()}" else "")

    fun write(id: String) = "/watch/${enc(id)}/companion/recaps"
    /** What to say to have one written. [attempt] is the one that's on, and Silo knows for itself where they are in anything that isn't. */
    fun write(kind: Recap.Kind, file: String = "", attempt: String = "", at: Double = 0.0): JSONObject = JSONObject().put("kind", kind.said).put("app_language", TONGUE).apply {
        if (attempt.isNotEmpty()) { put("file_id", file).put("playback_attempt_id", attempt); if (kind == Recap.Kind.SO_FAR) put("at_seconds", at.toLong()) }
    }

    /** Every episode that "previously" goes by, whether or not it has anything to say of it. */
    fun covered(id: String, file: String) = "/watch/${enc(id)}/companion/earlier?file_id=${enc(file)}&recapped=true&app_language=$TONGUE"

    /** "1 hour 12 minutes in". */
    fun into(seconds: Double): String {
        val m = (seconds / 60).toInt().coerceAtLeast(1)
        fun many(n: Int, what: String) = if (n == 0) "" else "$n $what" + if (n == 1) "" else "s"
        return listOf(many(m / 60, "hour"), many(m % 60, "minute"), "in").filter { it.isNotEmpty() }.joinToString(" ")
    }

    internal fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}

/** One thing that happened, and which episode it was in, if it was an earlier one. */
data class Bit(val text: String, val id: String = "", val series: Int = -1, val number: Int = -1, val title: String = "")

/** One of the recaps there can be, as far as Silo has got with it. */
data class Recap(
    val kind: Kind, val state: State, val bits: List<Bit> = emptyList(),
    /** What it's written in, and how putting that into their own language is going, if it isn't. */
    val tongue: String = "", val turning: State? = null,
    /** How far into what's on it goes, in seconds. While Silo writes the one that was asked for it may have an earlier one, which isn't [exact]. */
    val upTo: Int = 0, val exact: Boolean = true,
    /** The end of the series before, that it's about: which series, and which of its episodes. */
    val series: Int = -1, val episodes: IntRange = IntRange.EMPTY,
    /** Why there's nothing in it. */
    val why: String = "",
) {
    enum class Kind(val said: String) { LAST("last_season"), BEFORE("previously"), SO_FAR("so_far") }
    enum class State(val said: String) {
        /** Nobody has asked for it yet. */
        NONE("not_started"), WRITING("preparing"), READY("ready"), EMPTY("empty"), FAILED("failed"), OFF("off");
        /** Anything newer than this isn't something to wait for. */
        companion object { fun of(said: String) = entries.firstOrNull { it.said == said } ?: OFF }
    }

    /** Whether there's something to read, or could be. */
    val worth get() = state != State.EMPTY && state != State.OFF
    /** It has to be asked for, or asked for in their own language. */
    val due get() = state == State.NONE || state == State.READY && turning == State.NONE
    val busy get() = state == State.WRITING || state == State.READY && turning == State.WRITING

    companion object {
        internal fun of(kind: Kind, o: JSONObject): Recap {
            val range = o.optJSONObject("range")
            return Recap(kind, State.of(o.said("state")), (o.all("bullets") + o.all("events")).mapNotNull(::bit), o.said("language"), o.optJSONObject("translation")?.let { State.of(it.said("state")) },
                o.optInt("up_to_seconds"), o.optBoolean("exact", true), range?.optInt("season", -1) ?: -1, range?.let { it.optInt("first_episode")..it.optInt("last_episode") } ?: IntRange.EMPTY, o.said("reason"))
        }

        private fun bit(o: JSONObject): Bit? {
            val text = o.said("text").trim().ifEmpty { return null }
            val e = o.optJSONObject("episode") ?: return Bit(text)
            return Bit(text, e.said("id"), e.optInt("season", -1), e.optInt("number", -1), titled(e.said("title"), e.optInt("number", -1)))
        }

        /** Plenty are only called by their number, and that's said already. */
        internal fun titled(title: String, number: Int) = title.trim().takeIf { !it.equals("Episode $number", true) }.orEmpty()
    }
}

/** How each recap of one title stands. [id] and [file] are what Play would begin, and [at] how far through it they are. [away] if it's long enough since for them to have forgotten. */
class Recaps(val all: List<Recap>, val id: String = "", val file: String = "", val at: Double = 0.0, val away: Boolean = false) {
    operator fun get(kind: Recap.Kind): Recap? = all.firstOrNull { it.kind == kind }
    /** Whether there's anything to catch up on. */
    val worth get() = all.any { it.worth }

    companion object {
        fun of(o: JSONObject): Recaps {
            val t = o.optJSONObject("target")
            return Recaps(Recap.Kind.entries.mapNotNull { k -> o.optJSONObject(k.said)?.let { Recap.of(k, it) } }, t?.said("content_id").orEmpty(), t?.said("file_id").orEmpty(), t?.optDouble("resume_seconds", 0.0) ?: 0.0, t?.optBoolean("catch_up_suggested") == true)
        }
    }
}

/** What somebody is being caught up on: a film, or one episode of a show, and how far into it they are. [called] is what its series are called, those that have names. */
data class Here(val title: String, val series: Int = -1, val number: Int = -1, val at: Double = 0.0, val called: Map<Int, String> = emptyMap()) {
    val film get() = number < 0

    companion object {
        fun of(e: Episode, at: Double, called: Map<Int, String> = emptyMap()) = Here(Recap.titled(e.title, e.number), e.series, e.number, at, called)
    }
}

/**
 * One stop on the way to where they are: an episode, and what happened in it. [now] is the one they're in the middle of, and [upTo] how
 * far into it this goes, if that needs saying. Each thing in [said] is by itself, though two short ones about an earlier episode are put together.
 */
data class Stop(val id: String, val name: String, val title: String = "", val said: List<String> = emptyList(), val now: Boolean = false, val writing: Boolean = false, val series: Int = -1, val number: Int = -1, val upTo: String = "") {
    /** They're set out one under another, and not as something to read through. */
    val dots get() = now || said.size > 1
}

/**
 * Somebody being caught up, from when they ask until there's nothing left to wait for. It's told what Silo says, and says in turn
 * what to ask of it. A recap that nobody has wanted before is asked for once, as somebody pays for it: one that Silo turns down, or
 * begins and then loses, isn't asked for again while they wait.
 */
class Catching {
    var recaps: Recaps? = null
        private set
    private val asked = HashSet<String>()
    private val begun = HashSet<String>()
    private val lost = HashSet<String>()

    /** It's another one if Silo goes by subtitles in another language after all, and so is having it put into theirs. */
    private fun key(r: Recap) = "${r.kind} ${r.tongue} ${r.state == Recap.State.READY}"

    /** How things stand now. What was asked for has been answered by then. */
    fun saw(r: Recaps) {
        recaps = r
        r.all.filter { it.due && key(it) in begun }.forEach { lost += key(it) }
    }

    /** What to ask for now. Each is only given out once. */
    fun due(): List<Recap> = recaps?.all.orEmpty().filter { it.due && asked.add(key(it)) }
    fun begun(r: Recap) { begun += key(r) }
    fun refused(r: Recap) { lost += key(r) }
    /** Silo won't say any more, so there's nothing to wait for. */
    fun over() { over = true }
    private var over = false

    private fun waits(r: Recap) = !over && (r.busy || r.due && key(r) !in lost)
    /** Whether there's more to come, so it's worth looking again. */
    val waiting get() = recaps?.all.orEmpty().any(::waits)
    private fun failed(r: Recap) = r.worth && !waits(r) && r.bits.isEmpty()

    /** What to say about it all, besides what it says: that there's more to come, that some of it won't, or how it was written. */
    val note: String get() = when {
        waiting -> Story.WRITING
        recaps?.all.orEmpty().any(::failed) -> if (recaps?.all.orEmpty().any { it.bits.isNotEmpty() }) Story.SOME else Story.NONE
        else -> Story.CARE
    }

    /** Why there's nothing at all to go over, or nothing if there is something or there may be yet. */
    val why: String get() {
        val all = recaps?.all ?: return if (over) OFF else ""
        return when {
            all.any { it.bits.isNotEmpty() || waits(it) } -> ""
            all.any(::failed) -> Story.NONE
            all.any { it.why == "no_subtitles" } -> "Silo has no subtitles it can read for this, so there\u2019s nothing to go by."
            all.any { it.state == Recap.State.OFF } -> OFF
            else -> "There\u2019s nothing to catch up on yet."
        }
    }

    /**
     * What there is to go over, the oldest first and what they're in the middle of last. [known] gives as much as is known of the
     * episodes of a series, which is how there's something to show before Silo has written a word. [covered] is what Silo has to say
     * of those that a recap goes by and doesn't mention.
     */
    fun stops(here: Here, covered: List<Stop> = emptyList(), known: (Int) -> List<Episode> = { emptyList() }): List<Stop> {
        val r = recaps ?: return emptyList()
        val before = listOf(Recap.Kind.LAST, Recap.Kind.BEFORE).mapNotNull { r[it] }.filter { it.worth }.flatMap { earlier(it, here, if (it.kind == Recap.Kind.BEFORE) covered else emptyList(), known) }
        return before + listOfNotNull(r[Recap.Kind.SO_FAR]?.takeIf { it.worth && !failed(it) }?.let { now(it, here) })
    }

    /** The same, beside the film itself: first what's on, as that's what they've missed some of, and then back from there. */
    fun beside(here: Here, covered: List<Stop> = emptyList()): List<Stop> = stops(here, covered).asReversed().map { s ->
        val r = recaps?.get(Recap.Kind.SO_FAR)
        if (!s.now || r == null) s else s.copy(title = "", upTo = "up to " + Skip.clock(if (r.upTo > 0 && r.bits.isNotEmpty()) r.upTo.toDouble() else here.at))
    }

    private fun earlier(r: Recap, here: Here, covered: List<Stop>, known: (Int) -> List<Episode>): List<Stop> {
        if (waits(r)) {
            val some = if (r.kind == Recap.Kind.LAST) known(r.series).filter { it.number in r.episodes } else known(here.series).filter { it.last < here.number }.takeLast(BEFORE)
            return some.map { Stop(it.id, "Episode ${it.number}", Recap.titled(it.title, it.number), writing = true, series = it.series, number = it.number) }
                .ifEmpty { listOf(Stop("", if (r.kind == Recap.Kind.LAST) ended(r, here) else "Earlier episodes", writing = true)) }
        }
        val all = LinkedHashMap<String, Stop>()
        for (c in covered) all[c.id] = c
        for ((id, bits) in r.bits.filter { it.number >= 0 }.groupBy { it.id }) bits[0].let { b ->
            val said = bits.map { it.text }
            all[id] = Stop(id, "Episode ${b.number}", b.title, if (said.size > FEW) said else listOf(said.joinToString(" ")), series = b.series, number = b.number)
        }
        return all.values.filter { it.said.isNotEmpty() }.sortedWith(compareBy({ it.series }, { it.number }))
    }

    private fun now(r: Recap, here: Here): Stop {
        val upTo = if (r.upTo > 0) "up to " + Skip.clock(r.upTo.toDouble()) else ""
        return Stop("", if (here.film) "So far" else "So far in this episode", if (here.film) "" else here.title, r.bits.map { it.text }, now = true, writing = r.bits.isEmpty(), series = here.series, number = here.number,
            upTo = if (here.film || r.bits.isNotEmpty() && !r.exact) upTo else "")
    }

    private fun ended(r: Recap, here: Here) = "How ${Seasons.inside(r.series, here.called[r.series].orEmpty())} ended"

    /** What it's all about, and under that where they are in it. [film] is what to say of a film, which is only ever itself. */
    fun about(here: Here, film: String = ""): Pair<String, String> {
        val into = if (here.at > 0) Story.into(here.at) else ""
        if (here.film) return film to into
        val place = Seasons.episode(here.series, here.number, here.called[here.series].orEmpty())
        val last = recaps?.get(Recap.Kind.LAST)?.takeIf { it.worth && here.at <= 0 }
        return if (last != null) ended(last, here) to "Before ${Seasons.inside(here.series, here.called[here.series].orEmpty())}, episode ${here.number}"
            else place to listOf(here.title, into).filter { it.isNotEmpty() }.joinToString(" \u00b7 ")
    }

    companion object {
        private const val OFF = "Recaps aren\u2019t turned on for this in Silo."
        /** How long before looking again, while it's being written. */
        const val AGAIN = 3_000L
        /** As many as "previously" goes back. */
        private const val BEFORE = 6
        /** As many things as can be put together and still be read through, and as many as there are of an episode that a recap doesn't mention. */
        private const val FEW = 2
        private const val LONG = 220

        /** What Silo has to say of each episode a recap goes by: what happened in it, or else what it was about. */
        fun covered(o: JSONObject): List<Stop> = o.all("items").mapNotNull { i ->
            val e = i.optJSONObject("episode") ?: return@mapNotNull null
            val number = e.optInt("number", -1)
            val said = i.all("events").map { it.said("text").trim() }.filter { it.isNotEmpty() }.take(FEW).joinToString(" ").ifEmpty { brief(i.said("synopsis").trim()) }
            if (e.said("id").isEmpty() || number < 0 || said.isEmpty()) null else Stop(e.said("id"), "Episode $number", Recap.titled(e.said("title"), number), listOf(said), series = e.optInt("season", -1), number = number)
        }

        /** As many whole sentences as there's room for. */
        private fun brief(s: String): String {
            if (s.length <= LONG) return s
            val end = Regex("[.!?\u2026][\"\u201d\u2019')]*(?=\\s)").findAll(s).map { it.range.last + 1 }.takeWhile { it <= LONG }.lastOrNull()
            return if (end != null) s.take(end) else s.take(LONG).substringBeforeLast(' ').trimEnd(',', ';', ':', '.') + "\u2026"
        }
    }
}

/** The last things anybody said, the newest last. While Silo [waits] it's reading the subtitles, which it only has to do once for each film. */
class JustSaid(val waits: Boolean, val lines: List<String>) {
    companion object {
        /**
         * What was said by [at]. Silo only counts what has been said to the end, and somebody who missed something has as often as not
         * stopped half way through it. So this asks for a moment later, and [of] leaves out whatever hadn't been begun.
         */
        fun path(id: String, file: String, at: Double) = "/watch/${Story.enc(id)}/dialogue/lines?file_id=${Story.enc(file)}&at=${(at.coerceAtLeast(0.0) + LEEWAY).toLong()}"

        fun of(o: JSONObject, at: Double) = JustSaid(o.said("state") == "preparing", o.all("lines").filter { it.optDouble("start_seconds", 0.0) <= at }.flatMap { spoken(it.said("text")) }.takeLast(MOST))

        private const val MOST = 4
        private const val LEEWAY = 2.0
        private val DASH = Regex("^[-\u2010\u2013\u2014]\\s*")
        /** Noises, and songs with no words to them. Nobody said those. */
        private val NOISE = Regex("[\\[(][^\\])]*[\\])]|[\u266a\u266b#*]+")

        /** One subtitle can have two people in it, and each has a dash. Otherwise a new line in it is only where it was full. */
        private fun spoken(text: String): List<String> {
            val rows = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val out = ArrayList<String>()
            for (r in rows) if (out.isEmpty() || DASH.containsMatchIn(r)) out += r.replace(DASH, "") else out[out.lastIndex] = out.last() + " " + r
            return out.map { it.replace(Regex("\\s+"), " ").trim() }.filter { it.replace(NOISE, "").any(Char::isLetterOrDigit) }
        }
    }
}

/** A line that an answer goes by, and [where] it was said. */
data class Quote(val where: String, val line: String)

/**
 * What Silo says to a question, and whether that's an answer or there wasn't one to be [found]. While it's still reading the subtitles
 * it [waits] that many seconds, and is asked again after. [note] is what it had to go by, if that wasn't all there is.
 */
class Reply(val waits: Int, val found: Boolean, val text: String, val from: List<Quote>, val note: String = "") {
    companion object {
        /** When the story so far has no answer to it. */
        const val NOWHERE = "The story so far doesn\u2019t say."

        /** [file] is the one that's on, and [here] is what it is. */
        fun of(o: JSONObject, file: String, here: Here): Reply {
            if (o.said("state") == "preparing") return Reply(o.optInt("retry_after_seconds", 3).coerceIn(1, 30), false, "", emptyList())
            val from = o.all("sources").sortedBy { it.optInt("n") }.map { s ->
                val at = Skip.clock(s.optDouble("start_seconds", 0.0))
                val series = s.optInt("season", -1)
                Quote(when {
                    s.optInt("part") > 0 -> "Part ${s.optInt("part")}, $at"
                    s.said("file_id") == file -> (if (here.film) "This film, " else "This episode, ") + at
                    series == here.series -> "Episode ${s.optInt("episode")}, $at"
                    else -> Seasons.episode(series, s.optInt("episode"), here.called[series].orEmpty()) + ", $at"
                }, s.said("text").lines().joinToString(" ") { it.trim().replace(Regex("^[-\u2010\u2013\u2014]\\s*"), "") }.trim())
            }.filter { it.line.isNotEmpty() }
            val c = o.optJSONObject("coverage") ?: JSONObject()
            val read = c.optInt("episodes_read")
            val total = c.optInt("episodes_total")
            val blind = if (c.said("playing_subtitles") in setOf("none", "failed")) "Silo can\u2019t read any subtitles for ${if (here.film) "this film" else "this episode"}." else ""
            val text = o.said("answer").replace(PINS, "").trim()
            // With nothing before it either, that's all there is to say.
            if (text.isEmpty() && blind.isNotEmpty() && total == 0) return Reply(0, false, blind, emptyList())
            return Reply(0, text.isNotEmpty(), text.ifEmpty { NOWHERE }, from, listOf(blind, if (c.optBoolean("partial") && total > 0) "This goes by $read of the $total ${if (total == 1) "episode" else "episodes"} before it." else "").filter { it.isNotEmpty() }.joinToString(" "))
        }

        /** The numbers it has after each thing it says, for the lines that go with them. */
        private val PINS = Regex("\\s*(\\[\\d+])+")
    }
}

/** A question about the story, from what was said or typed to what Silo is sent. */
object Ask {
    /** Asks what has been typed. It has a line of its own at the foot, so going down as far as it goes is always that. */
    const val SEND = "ask"
    /** The microphone begins again too, so it's in the place of the key that does. */
    fun keys(speech: Boolean) = (if (speech) Finding.keys.dropLast(1) + Finding.SPEAK else Finding.keys) + SEND
    /** As much as there's room to see on the way. Silo takes more. */
    const val MOST = 120
    private const val LEAST = 3
    private const val LONGEST = 300

    fun path(id: String) = "/watch/${Story.enc(id)}/companion/ask"

    /** [at] is what Silo was last told of where they are. It mustn't be any later than that, so it's a moment before, in case the next report is a hair behind this one. */
    fun body(question: String, file: String, attempt: String, at: Double): JSONObject = JSONObject().put("file_id", file).put("playback_attempt_id", attempt).put("at_seconds", (at - 1).coerceAtLeast(0.0).toLong()).put("question", question)

    fun typed(text: String, key: String): String = when (key) {
        Finding.SPACE -> if (text.isEmpty() || text.endsWith(' ')) text else "$text "
        Finding.BACK -> text.dropLast(1)
        Finding.CLEAR -> ""
        else -> text + key
    }.take(MOST)

    /** As anybody would write it. What's heard comes with no more than the words. */
    fun tidy(said: String): String {
        val s = said.trim().replace(Regex("\\s+"), " ").take(LONGEST - 1).trim()
        if (s.isEmpty()) return ""
        val from = s.replaceFirstChar(Char::uppercaseChar).replace(Regex("\\bi\\b(?!\\.)"), "I")
        return if (from.last().isLetterOrDigit()) from + if (from.substringBefore(' ').lowercase().substringBefore('\'').substringBefore('\u2019') in ASKING) "?" else "." else from
    }

    /** Whether there's enough of it for Silo to go by. */
    fun enough(question: String) = question.count { it.isLetterOrDigit() } >= LEAST

    private val ASKING = setOf("who", "whos", "whose", "whom", "what", "whats", "when", "where", "wheres", "why", "which", "how", "hows", "is", "are", "was", "were", "am", "did", "didn", "does", "doesn", "do", "don", "has", "hasn", "have", "haven", "had", "hadn", "can", "could", "will", "would", "should", "isn", "wasn", "aren", "weren")

    /** As often as it's worth asking again, while Silo reads the subtitles. It can take minutes, if they're pictures. */
    const val TIMES = 40
    const val STILL = "Silo is still reading the subtitles. Try again in a minute"

    /** Why there's no answer. [again] is how many seconds Silo wants to be left alone for, if it said. */
    fun trouble(code: Int, again: Int = 0): String = when (code) {
        403, 404 -> "Silo can\u2019t answer questions about this one"
        409 -> "Questions aren\u2019t turned on for this in Silo"
        // It keeps track of where they are for itself, and that had moved on or hadn't got there yet.
        422 -> "Silo has lost the place. Try again in a moment"
        429 -> "That\u2019s a lot of questions. Try again in " + if (again > 1) "$again seconds" else "a moment"
        503 -> "Silo is busy. Try again in a moment"
        -1 -> Story.SILENT
        else -> "Silo couldn\u2019t find an answer. Try again"
    }
    /** Whether the same question might do better in a moment. */
    fun worth(code: Int) = code !in setOf(403, 404, 409)
}

private fun JSONObject.said(key: String) = optString(key).takeIf { it != "null" }.orEmpty()
private fun JSONObject.all(key: String): List<JSONObject> = optJSONArray(key).let { a -> List(a?.length() ?: 0) { a!!.optJSONObject(it) }.filterNotNull() }
