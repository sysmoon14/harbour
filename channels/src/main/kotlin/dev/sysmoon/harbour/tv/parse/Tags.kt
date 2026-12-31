package dev.sysmoon.harbour.tv.parse

import java.io.BufferedInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.nio.charset.Charset

/**
 * Goes through the tags of a guide, whether or not it's proper XML. Providers leave in a bare "&", a "<3" or a web page's "<br>", and a
 * proper parser stops at the first of them, so that every channel after it has nothing on. This one never does: what makes no sense as a
 * tag is taken for writing, and it carries on from there.
 */
internal class Tags(input: InputStream) {
    private val reader = reader(input)
    private val buffer = CharArray(32 * 1024)
    private var at = 0
    private var end = 0
    /** What the tag has between its "<" and its ">". */
    private val inside = StringBuilder()
    private var held = false

    /** "programme", for the beginning of one and for its end. */
    var name = ""
        private set
    /** It's an end. A tag that's a beginning and an end at once, like <new />, is only a beginning. */
    var ends = false
        private set
    /** There's nothing in it, and no end to come. */
    var empty = false
        private set

    /** Goes on to the next tag, adding what's written before it [into] that. False when there are no more. */
    fun next(into: StringBuilder? = null): Boolean {
        if (held) { held = false; return true }
        while (written(into)) when {
            here("<!--") -> past("-->", null)
            here("<![CDATA[") -> past("]]>", into)
            here("<!DOCTYPE") -> declared()
            here("<?") -> past(">", null)
            tag(into) -> return true
        }
        return false
    }

    /** The next one is this one again: whoever is reading had finished before it. */
    fun hold() { held = true }

    /** What this tag says of [key]. */
    operator fun get(key: String): String? {
        val n = inside.length
        var i = name.length
        fun blanks() { while (i < n && inside[i] <= ' ') i++ }
        while (i < n) {
            blanks()
            val from = i
            while (i < n && inside[i] > ' ' && inside[i] != '=') i++
            val to = i
            blanks()
            if (i == n || inside[i] != '=') continue // a word by itself, or a mark that has strayed in
            i++; blanks()
            val quote = if (i < n && (inside[i] == '"' || inside[i] == '\'')) inside[i++] else NONE
            val start = i
            while (i < n && if (quote != NONE) inside[i] != quote else inside[i] > ' ') i++
            if (to - from == key.length && inside.startsWith(key, from)) return plain(inside.substring(start, i))
            if (quote != NONE) i++
        }
        return null
    }

    /**
     * What's written from here to the end of this tag. A web page's tags in the middle of it aren't part of what it says, and any other
     * means that the end was left out.
     */
    fun text(): String {
        if (empty) return ""
        val mine = name
        val out = StringBuilder()
        while (next(out)) {
            if (ends && name == mine) break
            val web = name.lowercase()
            if (web !in WEB) { hold(); break }
            if (web in BREAKS && out.isNotEmpty() && out.last() > ' ') out.append(' ')
        }
        return out.toString().replace("\r\n", "\n").trim()
    }

    /** Up to the next "<". False if there isn't one. */
    private fun written(into: StringBuilder?): Boolean {
        val from = into?.length ?: 0
        do {
            val start = at
            while (at < end && buffer[at] != '<') at++
            if (into != null && into.length < LONGEST) into.append(buffer, start, at - start)
        } while (at == end && has(1))
        if (into != null && into.indexOf("&", from) >= 0) plain(into.substring(from)).let { into.setLength(from); into.append(it) }
        return at < end
    }

    /** Reads the tag that begins here, or finds that it isn't one. */
    private fun tag(into: StringBuilder?): Boolean {
        val first = if (has(2)) buffer[at + 1] else ' '
        at++
        if (first !in 'a'..'z' && first !in 'A'..'Z' && first != '/' && first != '_') { into?.append('<'); return false }
        inside.setLength(0)
        var quote = NONE
        var last = ' '
        while (has(1)) {
            val c = buffer[at]
            // Not in a tag, whether or not it's between quotes. The one before it was only writing, or a tag that was never finished.
            if (c == '<' || inside.length == LONGEST) { into?.append('<')?.append(inside); return false }
            at++
            if (quote != NONE) { if (c == quote) quote = NONE }
            else if (c == '>') { settle(); return true }
            else if ((c == '"' || c == '\'') && last == '=') quote = c
            if (c > ' ') last = c
            inside.append(c)
        }
        return false
    }

    private fun settle() {
        ends = inside[0] == '/'
        empty = !ends && inside.last() == '/'
        val from = if (ends) 1 else 0
        var to = from
        while (to < inside.length && inside[to] > ' ' && inside[to] != '/') to++
        name = NAMES.firstOrNull { it.length == to - from && inside.startsWith(it, from) } ?: inside.substring(from, to)
    }

    /** At least [n] more to read, unless that's all there is. */
    private fun has(n: Int): Boolean {
        while (end - at < n) {
            if (at > 0) { System.arraycopy(buffer, at, buffer, 0, end - at); end -= at; at = 0 }
            val more = reader.read(buffer, end, buffer.size - end)
            if (more < 0) return false
            end += more
        }
        return true
    }

    /** Whether [what] comes next. If so it's gone past. */
    private fun here(what: String): Boolean {
        if (!has(what.length)) return false
        for (i in what.indices) if (!buffer[at + i].equals(what[i], ignoreCase = true)) return false
        at += what.length
        return true
    }

    private fun past(mark: String, into: StringBuilder?) {
        while (has(1)) {
            if (buffer[at] == mark[0] && here(mark)) return
            if (into != null && into.length < LONGEST) into.append(buffer[at])
            at++
        }
    }

    /** <!DOCTYPE tv SYSTEM "xmltv.dtd">, which may have a list of its own in [ and ]. */
    private fun declared() {
        var deep = 0
        while (has(1)) when (buffer[at++]) { '[' -> deep++; ']' -> deep--; '>' -> if (deep <= 0) return }
    }

    companion object {
        /** No title, description or tag is as long as this. If one seems to be, something has gone wrong with it. */
        private const val LONGEST = 20_000
        /** Not in quotes. */
        private const val NONE = '\u0000'
        /** The ones there are most of, so there needn't be a new String for each. */
        private val NAMES = arrayOf("programme", "title", "desc", "channel", "display-name", "icon", "category", "sub-title", "date", "episode-num")
        private val BREAKS = setOf("br", "p", "div", "li")
        private val WEB = BREAKS + setOf("b", "i", "u", "em", "strong", "span", "font", "a", "ul", "small", "sup", "sub")

        /** What a web page calls the characters from 160 on. */
        private const val LATIN = "nbsp iexcl cent pound curren yen brvbar sect uml copy ordf laquo not shy reg macr deg plusmn sup2 sup3 acute micro para middot cedil sup1 " +
            "ordm raquo frac14 frac12 frac34 iquest Agrave Aacute Acirc Atilde Auml Aring AElig Ccedil Egrave Eacute Ecirc Euml Igrave Iacute Icirc Iuml ETH Ntilde Ograve " +
            "Oacute Ocirc Otilde Ouml times Oslash Ugrave Uacute Ucirc Uuml Yacute THORN szlig agrave aacute acirc atilde auml aring aelig ccedil egrave eacute ecirc euml " +
            "igrave iacute icirc iuml eth ntilde ograve oacute ocirc otilde ouml divide oslash ugrave uacute ucirc uuml yacute thorn yuml"
        private val CHARACTERS = LATIN.split(' ').withIndex().associate { (i, name) -> name to (160 + i).toChar().toString() } + mapOf(
            "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "ndash" to "\u2013", "mdash" to "\u2014", "lsquo" to "\u2018",
            "rsquo" to "\u2019", "ldquo" to "\u201c", "rdquo" to "\u201d", "hellip" to "\u2026", "bull" to "\u2022", "euro" to "\u20ac", "trade" to "\u2122",
        )

        /** [s] with "&amp;" and the like put right. An "&" by itself is just that, and so is one with a name nobody has heard of. */
        fun plain(s: String): String {
            var i = s.indexOf('&')
            if (i < 0) return s
            val out = StringBuilder(s.length)
            var from = 0
            while (i >= 0) {
                var semi = i + 1
                while (semi < s.length && semi < i + 10 && s[semi] != ';') semi++
                val means = if (semi > i + 1 && semi < s.length && s[semi] == ';') meaning(s.substring(i + 1, semi)) else null
                if (means != null) { out.append(s, from, i).append(means); from = semi + 1 }
                i = s.indexOf('&', if (means != null) from else i + 1)
            }
            return out.append(s, from, s.length).toString()
        }

        private fun meaning(code: String): String? {
            if (code[0] != '#') return CHARACTERS[code]
            val n = if (code.length > 1 && code[1] in "xX") code.substring(2).toIntOrNull(16) else code.substring(1).toIntOrNull()
            return n?.takeIf { (it >= 32 || it == 9 || it == 10) && Character.isValidCodePoint(it) && it !in 0xD800..0xDFFF }?.let { String(Character.toChars(it)) }
        }

        private val ENCODING = Regex("""<\?xml[^>]*?\bencoding\s*=\s*["']([^"']+)""", RegexOption.IGNORE_CASE)

        /** By the marks it begins with, or else what it says of itself. Most say UTF-8, and those that say nothing are meant to be. */
        private fun reader(input: InputStream): Reader {
            val s = BufferedInputStream(input, 32 * 1024)
            s.mark(HEAD)
            val head = ByteArray(HEAD)
            var n = 0
            while (n < HEAD) { val more = s.read(head, n, HEAD - n); if (more < 0) break; n += more }
            s.reset()
            fun begins(a: Int, b: Int) = n >= 2 && head[0] == a.toByte() && head[1] == b.toByte()
            val charset = when {
                begins(0xFE, 0xFF) || begins(0, '<'.code) -> Charsets.UTF_16BE
                begins(0xFF, 0xFE) || begins('<'.code, 0) -> Charsets.UTF_16LE
                // One that says it's UTF-16 in plain letters isn't.
                else -> ENCODING.find(String(head, 0, n, Charsets.ISO_8859_1))?.groupValues?.get(1)
                    ?.let { runCatching { Charset.forName(it) }.getOrNull() }?.takeIf { !it.name().startsWith("UTF-16") && !it.name().startsWith("UTF-32") } ?: Charsets.UTF_8
            }
            return InputStreamReader(s, charset)
        }

        private const val HEAD = 512
    }
}
