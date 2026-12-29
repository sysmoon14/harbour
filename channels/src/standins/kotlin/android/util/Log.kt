package android.util

import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/** Goes to the container's own log. Small talk is left out. */
object Log {
    fun d(tag: String, message: String): Int = 0
    fun i(tag: String, message: String): Int = say("", tag, message, null)
    fun w(tag: String, message: String, e: Throwable? = null): Int = say("Warning: ", tag, message, e)
    fun e(tag: String, message: String, e: Throwable? = null): Int = say("Error: ", tag, message, e)

    /** What went wrong is said in a line: an address in there could have a login in it, and so could a trace. */
    private fun say(level: String, tag: String, message: String, e: Throwable?): Int {
        val why = e?.let { " (${it.javaClass.simpleName}: ${it.message.orEmpty().replace(LINK) { m -> m.groupValues[1] + "…" }})" }.orEmpty()
        println("${LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS)} $level$tag: $message$why")
        return 0
    }
    private val LINK = Regex("""(https?://)[^\s"')]+""")
}
