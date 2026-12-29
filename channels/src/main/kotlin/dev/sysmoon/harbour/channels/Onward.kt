package dev.sysmoon.harbour.channels

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Many providers have a secure address that only sends you on to a plain one, where the stream is. A TV goes along with that, but Silo
 * won't be sent from a secure address to a plain one. So that step is taken here, and Silo is given the plain address to begin with.
 */
class Onward(http: OkHttpClient = OkHttpClient(), private val clock: () -> Long = System::currentTimeMillis) {
    private val http = http.newBuilder().followRedirects(false).followSslRedirects(false).build()
    /** Hosts whose secure addresses Silo can follow by itself, and when that was seen. Looking again would open a stream only to close it. */
    private val fine = ConcurrentHashMap<String, Long>()

    /** Where Silo should be sent for [url]: the same, unless it leads from a secure address to a plain one. [agent] is what Silo calls itself. */
    suspend fun from(url: String, agent: String?): String {
        val start = url.toHttpUrlOrNull()?.takeIf { it.isHttps } ?: return url
        if (clock() - (fine[start.host] ?: 0L) < FINE_MS) return url
        // If it can't be found out, Silo is as well placed to try.
        return withTimeoutOrNull(PATIENCE_MS) { runInterruptible(Dispatchers.IO) { try { plain(start, agent) } catch (e: IOException) { null } } } ?: url
    }

    private fun plain(start: HttpUrl, agent: String?): String? {
        var at = start
        repeat(MOST) {
            val request = Request.Builder().url(at).apply { if (agent != null) header("User-Agent", agent) }.build()
            val next = http.newCall(request).execute().use { r ->
                if (r.isSuccessful) fine[start.host] = clock()
                if (r.isRedirect) r.header("Location")?.let(at::resolve) else null
            } ?: return null
            // The stream starts at the next address, so nothing here goes there.
            if (!next.isHttps) return next.toString()
            at = next
        }
        return null
    }

    private companion object {
        const val MOST = 4
        /** Silo waits 15 seconds in all, and asking whether a stream is free can take 9 of them. */
        const val PATIENCE_MS = 4_000L
        const val FINE_MS = 3_600_000L
    }
}
