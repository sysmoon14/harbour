package androidx.room

/** Room has this on Android only. One inside another is part of it, there as here. */
suspend fun <R> RoomDatabase.withTransaction(block: suspend () -> R): R = useWriterConnection { it.immediateTransaction { block() } }
