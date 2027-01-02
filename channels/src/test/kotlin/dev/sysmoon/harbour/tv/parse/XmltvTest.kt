package dev.sysmoon.harbour.tv.parse

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.Charset
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import javax.xml.parsers.SAXParserFactory
import kotlin.random.Random

class XmltvTest {
    // ---- Times

    @Test fun quickTimesMatchTheCalendar() {
        val stamp = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
        var at = LocalDateTime.of(1999, 12, 28, 23, 59, 58)
        while (at.year < 2101) {
            val text = at.format(stamp)
            val utc = at.toInstant(ZoneOffset.UTC).toEpochMilli()
            assertEquals(text, utc, XmltvTime.quick(text))
            assertEquals(text, utc - 19_800_000, XmltvTime.quick("$text +0530"))
            assertEquals(text, utc + 12_600_000, XmltvTime.quick("$text-0330"))
            at = at.plusHours(37).plusSeconds(11)
        }
    }

    @Test fun unusualTimesAreLeftToTheCarefulParser() {
        listOf("20260230120000 +0000", "20261330120000", "20261030250000", "20261030120000 BST", "2026-10-30 12:00", "20261030120000 +01:00", "0000103012000000")
            .forEach { assertNull(it, XmltvTime.quick(it)) }
        assertNull(XmltvTime.parse("20261330120000"))
        assertEquals(XmltvTime.parse("20240229120000 +0000"), XmltvTime.quick("20240229120000 +0000"))
    }

    // ---- Reading a guide

    private fun programme(channel: String, hour: Int) =
        """<programme start="202610301${hour}0000 +0000" stop="202610301${hour}3000 +0000" channel="$channel"><title>$channel at $hour</title><desc>About it</desc></programme>"""

    private fun channel(id: String) = """<channel id="$id"><display-name>$id</display-name></channel>"""

    private fun read(input: InputStream, accept: (String) -> Boolean = { true }, onChannel: ((String, List<String>) -> Unit)? = null): List<XmltvProgramme> =
        runBlocking { buildList { XmltvParser.parse(input, accept, onChannel) { add(it) } } }

    /** The titles in a guide, on the channels that are [wanted]. */
    private fun titles(xml: String, wanted: Set<String>, listsChannels: Boolean = true): List<String> {
        val ids = mutableSetOf<String>()
        return read("<tv>$xml</tv>".byteInputStream(), { it in if (listsChannels) ids else wanted }, if (listsChannels) { id, _ -> if (id in wanted) ids += id } else null).map { it.title }
    }

    /** What's said of one programme, by whatever is in it. */
    private fun one(inside: String): XmltvProgramme = read(guide(inside).byteInputStream()).single { it.channel == "a" }
    private fun guide(inside: String) = """<?xml version="1.0"?><tv><programme start="20261030110000 +0000" stop="20261030113000 +0000" channel="a">$inside</programme>${programme("b", 2)}</tv>"""

    @Test fun readsTheWantedChannelsOnly() {
        assertEquals(listOf("b at 1", "b at 2"), titles(channel("a") + channel("b") + programme("a", 1) + programme("b", 1) + programme("b", 2), setOf("b")))
    }

    @Test fun aFeedWithNothingWantedIsLeftEarly() {
        val feed = ("<tv>" + channel("a") + channel("b") + programme("a", 1).repeat(5_000) + "</tv>").byteInputStream()
        val all = feed.available()
        assertTrue(read(feed, { false }, { _, _ -> }).isEmpty())
        assertTrue("${feed.available()} of $all left", feed.available() > all * 9 / 10)
    }

    @Test fun feedsThatMixChannelsAndProgrammesAreReadThrough() {
        assertEquals(listOf("b at 1"), titles(channel("a") + programme("a", 1) + channel("b") + programme("b", 1), setOf("b")))
    }

    @Test fun aGuideWithoutChannelsIsReadThrough() {
        assertEquals(listOf("b at 1"), titles(programme("a", 1) + programme("b", 1), setOf("b"), listsChannels = false))
    }

    @Test fun aGuideThatIsCutOffIsAnError() {
        val whole = "<tv>" + channel("a") + programme("a", 1) + programme("a", 2) + "</tv>"
        assertEquals(2, read(whole.byteInputStream()).size)
        for (n in 5 until whole.length) assertEquals("after $n characters", "the guide was cut off", assertThrows(IOException::class.java) { read(whole.take(n).byteInputStream()) }.message)
    }

    @Test fun aPageThatSaysWhatWentWrongIsNotAGuide() {
        for (page in listOf("", "Too many connections", "{\"error\": \"expired\"}", "<!DOCTYPE html><html><head><meta charset=utf-8></head><body>Not found<br></body></html>"))
            assertEquals(page, "that isn't a TV guide", assertThrows(IOException::class.java) { read(page.byteInputStream()) }.message)
        assertEquals("nothing on, but a guide", 0, read("<tv></tv>".byteInputStream()).size)
        assertEquals(0, read("<tv generator-info-name=\"x\" />".byteInputStream()).size)
    }

    // ---- Mistakes in one

    @Test fun whatProvidersLeaveInDoesNotStopIt() {
        fun title(s: String) = one("<title>$s</title>").title
        assertEquals("Ant & Dec", title("Ant & Dec"))
        assertEquals("Ant & Dec", title("Ant &amp; Dec"))
        assertEquals("Q&A; and more", title("Q&A; and more"))
        assertEquals("Caf\u00e9 Ren\u00e9\u2026 \u00a35", title("Caf&eacute;&nbsp;Ren&#233;&hellip; &pound;5"))
        assertEquals("It\u2019s \ud83d\ude00", title("It&#8217;s &#x1F600;"))
        assertEquals("&#0; &#xD800; &#; &nosuch;", title("&#0; &#xD800; &#; &nosuch;"))
        assertEquals("I <3 you", title("I <3 you"))
        assertEquals("1 < 2 > 0", title("1 < 2 > 0"))
        assertEquals("a <b", title("a <b"))
        assertEquals("Tom & <Jerry>", title("<![CDATA[Tom & <Jerry>]]>"))
        assertEquals("Tom &amp; Jerry", title("<![CDATA[Tom &amp; Jerry]]>"))
        assertEquals("The News", title("The <!-- not the --><b>News</b>"))
        // In descriptions, as a web page would have them.
        assertEquals("One. Two. Three", one("<title>x</title><desc>One.<br/>Two. <br>Three</desc>").description)
        assertEquals("One\nTwo", one("<title>x</title><desc>\r\n One\r\nTwo </desc>").description)
        assertEquals("the first of them counts", "x" to "y", one("<title>x</title><title>z</title><desc>y</desc><desc>z</desc>").let { it.title to it.description })
        assertEquals("nothing is said of it", "x" to null, one("<title>x</title><new/>").let { it.title to it.description })
        assertEquals("an end that was left out", "x" to "y", one("<title>x<desc>y").let { it.title to it.description })
    }

    @Test fun whatComesBeforeItDoesNotStopIt() {
        val g = guide("<title>Caf\u00e9</title>")
        fun first(bytes: ByteArray) = read(ByteArrayInputStream(bytes)).first().title
        for (before in listOf("\n", "\r\n  ", "\ufeff", "\ufeff\n", "<br />\n<b>Warning</b>: something in <b>epg.php</b> on line <b>3</b><br />\n")) assertEquals(before, "Caf\u00e9", first((before + g).toByteArray()))
        assertEquals("Caf\u00e9", first(g.replace("<tv>", "<!DOCTYPE tv SYSTEM \"xmltv.dtd\" [<!ENTITY x \">\">]>\n<tv>").toByteArray()))
        // By what it says it's written in, or how it's written.
        fun says(name: String, really: Charset) = first(g.replace("?>", " encoding=\"$name\"?>").toByteArray(really))
        assertEquals("Caf\u00e9", says("ISO-8859-1", Charsets.ISO_8859_1)); assertEquals("Caf\u00e9", says("windows-1252", Charset.forName("windows-1252")))
        assertEquals("Caf\u00e9", says("utf-16", Charsets.UTF_16)); assertEquals("Caf\u00e9", says("utf-16", Charsets.UTF_16LE))
        assertEquals("not really", "Caf\u00e9", says("utf-16", Charsets.UTF_8)); assertEquals("no such thing", "Caf\u00e9", says("utf8-ish", Charsets.UTF_8))
    }

    /** One slip anywhere in a guide costs the programme it's in, and maybe the one beside it if it's between the two. The rest are as they were. */
    @Test fun aMistakeCostsOneProgramme() {
        val each = (0..4).map { """<programme start="202610301${it}0000 +0000" stop="202610301${it}3000 +0000" channel="a"><title lang="en">Number $it</title><desc>All about &quot;$it&quot;</desc><category>News</category></programme>""" }
        val before = "<?xml version=\"1.0\"?><tv>${channel("a")}" + each[0] + each[1]
        val whole = before + each.drop(2).joinToString("") + "</tv>"
        val right = read(whole.byteInputStream())
        assertEquals(5, right.size)
        val slips = listOf("&", "<", ">", "\"", "'", "=", "/", "</", "/>", "<>", "</>", "<b", "<br>", "&nbsp;", "&#;", "<3", "]]>", "<!", "<?", " ", "\n", "\u0000", "</title>", "</programme>", "<title>")
        for (at in before.length..before.length + each[2].length) for (slip in slips + "") {
            val wrong = if (slip == "") whole.removeRange(at, minOf(at + 1, whole.length)) else whole.substring(0, at) + slip + whole.substring(at)
            val got = read(wrong.byteInputStream())
            val others = got.filter { it.start != right[2].start }
            val next = at >= before.length + each[2].length - 1
            assertEquals("$slip at ${wrong.substring(maxOf(0, at - 20), at)}", if (next) others else right - right[2], others)
            if (next) assertTrue("${others.size} at the join, with $slip", others.containsAll(right - right[2] - right[3]))
        }
    }

    /** Where there are no mistakes, it's read as anything else would read it. */
    @Test fun aProperGuideIsReadProperly() {
        val r = Random(7)
        val bits = listOf("News", "Ant &amp; Dec", "&lt;b&gt;", "&#8217;", "&#xe9;", "\u00e9\u20ac", "<![CDATA[a < b & c]]>", "<!-- no -->", " ", "\n", "'\"", "&quot;", "]", "=", "x".repeat(300))
        fun words() = List(r.nextInt(6)) { bits.random(r) }.joinToString("")
        repeat(300) {
            val xml = buildString {
                append("""<?xml version="1.0" encoding="UTF-8"?>${if (r.nextBoolean()) "\n<!DOCTYPE tv>" else ""}<tv generator-info-name="a > b &amp; c">""")
                repeat(3) { append("""<channel id="c$it"><display-name lang='en'>${words()}</display-name><icon src="http://x/?a=1&amp;b=2" /><display-name>${words()}</display-name></channel>""") }
                repeat(r.nextInt(60)) { i ->
                    val at = listOf("""start="202610${10 + i % 20}120000 +0000"""", """stop='202610${10 + i % 20}130000 +0100'""", """channel = "c${i % 3}"""", """clumpidx="0/1"""").shuffled(r)
                    append("<programme ${at.joinToString(if (r.nextBoolean()) " " else "\n\t")}>")
                    append(listOf("<title>${words()}</title>", "<desc>${words()}</desc>", "<new />", "<credits><actor role=\"x\">${words()}</actor></credits>", "<icon src=\"a>b\"/>", "<sub-title/>").shuffled(r).joinToString(if (r.nextBoolean()) "" else "\n  "))
                    append("</programme>")
                }
                append("</tv>\n")
            }
            val names = mutableListOf<Pair<String, List<String>>>()
            val (channels, programmes) = proper(xml)
            assertEquals(programmes, read(xml.byteInputStream(), onChannel = { id, n -> names += id to n }))
            assertEquals(channels, names)
        }
    }

    /** The channels and the programmes in [xml], by Java's own reader. */
    private fun proper(xml: String): Pair<List<Pair<String, List<String>>>, List<XmltvProgramme>> {
        val channels = mutableListOf<Pair<String, MutableList<String>>>()
        val programmes = mutableListOf<XmltvProgramme>()
        SAXParserFactory.newInstance().newSAXParser().parse(InputSource(xml.reader()), object : DefaultHandler() {
            var its = emptyMap<String, String>()
            val said = HashMap<String, String>()
            val text = StringBuilder()
            override fun startElement(uri: String?, localName: String?, name: String, a: Attributes) {
                text.setLength(0)
                if (name == "programme" || name == "channel") { its = (0 until a.length).associate { a.getQName(it) to a.getValue(it) }; said.clear() }
                if (name == "channel") channels += its.getValue("id") to mutableListOf()
            }
            override fun characters(ch: CharArray, start: Int, length: Int) { text.append(ch, start, length) }
            override fun endElement(uri: String?, localName: String?, name: String) {
                if (name == "display-name") channels.last().second += text.toString().trim()
                if (name == "title" || name == "desc") said[name] = text.toString().trim()
                if (name == "programme" && !said["title"].isNullOrEmpty())
                    programmes += XmltvProgramme(its.getValue("channel"), XmltvTime.parse(its["start"])!!, XmltvTime.parse(its["stop"])!!, said.getValue("title"), said["desc"])
            }
        })
        return channels to programmes
    }

    @Test fun aProgrammesPictureIsReadIfItHasOne() {
        fun one(icons: String) = """<programme start="20261030180000 +0000" stop="20261030183000 +0000" channel="a"><title>T</title>$icons</programme>"""
        val said = "<tv><channel id=\"a\"><display-name>a</display-name><icon src=\"http://x/badge.png\"/></channel>" + one("""<icon src=" https://x/one.jpg "/><icon src="https://x/two.jpg"/>""") + one("") + one("""<icon src="file:///etc/passwd"/>""") + "</tv>"
        val got = mutableListOf<String?>()
        runBlocking { XmltvParser.parse(ByteArrayInputStream(said.toByteArray())) { got += it.picture } }
        assertEquals("the first of them, and only one that's on the web", listOf("https://x/one.jpg", null, null), got)
    }

    @Test fun aProgrammeWithoutAnEndLastsUntilTheNext() {
        fun p(channel: String, start: String, title: String, stop: String? = null) = """<programme start="2026103$start +0000"${stop?.let { " stop=\"2026103$it\"" } ?: ""} channel="$channel"><title>$title</title><desc>About $title</desc></programme>"""
        fun on(vararg p: String) = read("<tv>${p.joinToString("")}</tv>".byteInputStream()).map { Triple(it.channel, it.title, (it.stop - it.start) / 60_000) }
        assertEquals("whatever comes between them", listOf(Triple("b", "Long", 60L), Triple("a", "One", 30L), Triple("a", "Two", 90L), Triple("a", "Last", 60L)),
            on(p("a", "0110000", "One"), p("b", "0110000", "Long", "0120000 +0000"), p("a", "0113000", "Two", "soon"), p("a", "0130000", "Last")))
        assertEquals("the next one may have one", listOf(Triple("a", "One", 30L), Triple("a", "Two", 15L)), on(p("a", "0110000", "One"), p("a", "0113000", "Two", "0114500 +0000")))
        assertEquals("nothing for days", listOf(Triple("a", "One", 1_440L), Triple("a", "Two", 60L)), on(p("a", "0110000", "One"), p("a", "1110000", "Two")))
        assertEquals("out of order", setOf("One" to 60L, "Two" to 60L), on(p("a", "0110000", "One"), p("a", "0090000", "Two")).map { it.second to it.third }.toSet())
        assertEquals("the same one twice", listOf(Triple("a", "One", 30L), Triple("a", "Two", 60L)), on(p("a", "0110000", "One"), p("a", "0110000", "One"), p("a", "0113000", "Two")))
    }
}
