package dev.sysmoon.harbour.tv.data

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
}
