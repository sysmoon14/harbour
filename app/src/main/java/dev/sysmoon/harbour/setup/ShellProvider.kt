package dev.sysmoon.harbour.setup

import android.content.ContentProvider
import android.content.ContentValues
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import dev.sysmoon.harbour.link.HttpFailure
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Set-up from a computer you have allowed to debug this TV, and nobody else.
 * No app can hold the permission this needs. See the README for the commands.
 */
class ShellProvider : ContentProvider() {
    private val actions = SetupActions { false }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        if (Binder.getCallingUid() !in SHELL) throw SecurityException("For the TV's own command line only")
        started()
        val answer = try {
            when (method) {
                "receive" -> { Courier.receive(arg.orEmpty()); Courier.status }
                "send" -> Courier.send(arg.orEmpty(), extras?.getString("key").orEmpty())
                "status" -> Courier.status
                // The path, then what to send it. Older TVs can't pass anything with a colon as an extra.
                "do" -> actions.route(arg.orEmpty().substringBefore(' '), JSONObject(arg.orEmpty().substringAfter(' ', "{}"))).toString()
                else -> "Unknown: $method"
            }
        } catch (e: HttpFailure) {
            "Failed: ${e.message}"
        } catch (e: Exception) {
            "Failed: ${e.message ?: e.javaClass.simpleName}"
        }
        return Bundle().apply { putString("answer", answer) }
    }

    /** When a command is what starts the app, it can get here before the app has finished starting. */
    private fun started() {
        if (Looper.myLooper() == Looper.getMainLooper()) return
        val ready = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post { ready.countDown() }
        ready.await(10, TimeUnit.SECONDS)
    }

    override fun onCreate() = true
    override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0

    private companion object { val SHELL = setOf(0, 2000) }
}
