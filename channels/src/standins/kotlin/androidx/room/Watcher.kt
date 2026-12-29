package androidx.room

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/** Told when one of [tables] changes. It takes the place of InvalidationTracker.Observer, which Room has on Android only: see build.gradle.kts. */
abstract class Watcher(vararg val tables: String) {
    abstract fun onInvalidated(tables: Set<String>)
}

private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
private val watches = ConcurrentHashMap<Watcher, Job>()

fun InvalidationTracker.addObserver(watcher: Watcher) {
    watches[watcher] = scope.launch { createFlow(*watcher.tables, emitInitialState = false).collect { runCatching { watcher.onInvalidated(it) } } }
}

fun InvalidationTracker.removeObserver(watcher: Watcher) { watches.remove(watcher)?.cancel() }
