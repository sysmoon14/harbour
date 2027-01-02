package dev.sysmoon.harbour.tv.data

import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which of a provider's channels are the BBC's, and which of iPlayer's each one is. */
class BbcIplayerTest {
    private fun channel(name: String, url: String = "http://tv.example/$name", guide: String? = null, sky: Int? = null) =
        ChannelEntity(id = name, sourceId = 1, name = name, tvgId = guide, logo = null, groupTitle = null, streamUrl = url, position = 0, number = null, skyNumber = sky)
    private val theirs = BbcIplayer(okhttp3.OkHttpClient()).entries("bbc_one_london").map { channel(it.name, it.url, it.tvgId) }
    private fun same(name: String, guide: String? = null, sky: Int? = null) = BbcIplayer.same(channel(name, guide = guide, sky = sky), theirs)?.name

    @Test fun `each by whatever a provider calls it`() {
        for ((name, is_) in listOf(
            "UK: BBC ONE FHD" to "BBC One London", "BBC One London HD" to "BBC One London", "BBC One Lon HD" to "BBC One London", "UK | BBC Two HD" to "BBC Two", "BBC Two England" to "BBC Two",
            "BBC Three" to "BBC Three", "UK - BBC Four (1080p)" to "BBC Four", "BBC News HD" to "BBC News", "BBC News Channel" to "BBC News", "BBC Parliament" to "BBC Parliament",
            "CBBC HD" to "CBBC", "CBeebies" to "CBeebies", "BBC Scotland HD" to "BBC Scotland", "BBC ALBA" to "BBC Alba", "S4C" to "S4C",
        )) assertEquals(name, is_, same(name))
    }

    @Test fun `and nothing that is another channel`() {
        for (name in listOf("ITV1", "BBC One Scotland", "BBC Two Wales", "BBC Two Northern Ireland", "BBC One +1", "BBC Red Button", "FR: BBC News", "BBC First")) assertEquals(name, null, same(name))
        assertEquals("America's", null, same("BBC News", guide = "bbcnews.us"))
        assertEquals("BBC News", same("BBC News", guide = "BBCNews.uk"))
        assertEquals("It is one of theirs already", null, BbcIplayer.same(theirs[0], theirs))
        assertEquals("iPlayer hasn't been added", null, BbcIplayer.same(channel("BBC Two"), emptyList()))
    }

    @Test fun `101 is the region chosen for iPlayer`() {
        assertEquals("BBC One London", same("BBC One North West", sky = 101))
        assertEquals(null, same("BBC One North West", sky = 958))
    }

    /** What the BBC was asked, by platform or by playlist. */
    private val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val sizes = java.util.concurrent.ConcurrentHashMap<String, String>()
    /** [sizes] is the playlist of each platform. One that isn't there is turned away. */
    private val pretend = BbcIplayer(okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url.toString()
        val platform = if ("/mediaset/" in url) url.substringAfter("/mediaset/").substringBefore('/') else url.substringAfterLast('/').substringBefore('.')
        asked += if ("/mediaset/" in url) platform else "$platform.m3u8"
        val body = if ("/mediaset/" !in url) sizes[platform].orEmpty() else if (platform !in sizes) """{"result":"geolocation"}"""
            else """{"media":[{"kind":"video","bitrate":"5000","connection":[{"transferFormat":"hls","priority":"1","href":"https://bbc.example/$platform.m3u8"}]}]}"""
        okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("OK").body(body.toResponseBody()).build()
    }.build())
    private fun playlist(vararg of: String) = "#EXTM3U\n" + of.joinToString("") { "#EXT-X-STREAM-INF:BANDWIDTH=5000000,CODECS=\"avc1.64002A,mp4a.40.2\",RESOLUTION=$it\nx.m3u8\n" }
    private fun played() = (pretend.resolve("bbc:bbc_one_hd") as? BbcIplayer.Resolved.Ok)?.url?.substringAfterLast('/')

    @Test fun `the sharpest there is, from then on without looking`() {
        sizes["pc"] = playlist("960x540,FRAME-RATE=25", "1280x720,FRAME-RATE=50"); sizes["iptv-all"] = playlist("1920x1080,FRAME-RATE=50", "1280x720,FRAME-RATE=50")
        assertEquals("iptv-all.m3u8", played())
        asked.clear()
        assertEquals("iptv-all.m3u8", played())
        assertEquals(listOf("iptv-all"), asked.toList())
        sizes -= "iptv-all"
        assertEquals("It has gone", "pc.m3u8", played())
    }

    @Test fun `as it was when there's nothing in it`() {
        sizes["pc"] = playlist("1280x720,FRAME-RATE=50"); sizes["iptv-all"] = playlist("1280x720,FRAME-RATE=50")
        assertEquals("pc.m3u8", played())
    }

    @Test fun `or when neither will say`() {
        sizes["pc"] = ""; sizes["iptv-all"] = ""
        assertEquals("pc.m3u8", played())
        sizes.clear()
        assertEquals(null, played())
    }
}
