package android.os

object Process {
    const val THREAD_PRIORITY_BACKGROUND = 10
    fun setThreadPriority(@Suppress("UNUSED_PARAMETER") priority: Int) { Thread.currentThread().priority = Thread.MIN_PRIORITY }
}
