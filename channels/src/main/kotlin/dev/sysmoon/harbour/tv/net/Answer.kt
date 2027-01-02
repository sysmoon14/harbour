package dev.sysmoon.harbour.tv.net

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resumeWithException

/**
 * What [read] makes of the answer. Whoever gives up on it is done waiting there and then, and the line is dropped. A thread that waits on a
 * socket takes no notice of being interrupted, so with one of those a time limit would be as long as the socket's own.
 */
suspend fun <T> Call.answer(read: (Response) -> T): T = suspendCancellableCoroutine { c ->
    c.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = c.resumeWithException(e)
        override fun onResponse(call: Call, response: Response) = c.resumeWith(runCatching { response.use(read) })
    })
}
