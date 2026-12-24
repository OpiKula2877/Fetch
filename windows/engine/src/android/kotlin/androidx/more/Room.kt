package androidx.room

/** Everything in [block] happens or nothing does. Calls inside find the same connection by themselves. */
suspend fun <R> RoomDatabase.withTransaction(block: suspend () -> R): R = useWriterConnection { it.immediateTransaction { block() } }
