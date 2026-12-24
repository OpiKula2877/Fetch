package android.util

object Log {
    const val DEBUG = 3
    @Volatile var sink: ((tag: String, text: String) -> Unit)? = null
    fun isLoggable(tag: String, level: Int) = sink != null
    fun d(tag: String, text: String): Int { sink?.invoke(tag, text); return 0 }
    fun w(tag: String, text: String, e: Throwable? = null): Int { sink?.invoke(tag, if (e == null) text else "$text: $e"); return 0 }
    fun e(tag: String, text: String, e: Throwable? = null): Int = w(tag, text, e)
}

class LruCache<K : Any, V : Any>(private val most: Int) {
    private val map = object : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>) = size > most
    }
    @Synchronized fun get(key: K): V? = map[key]
    @Synchronized fun put(key: K, value: V): V? = map.put(key, value)
    @Synchronized fun remove(key: K): V? = map.remove(key)
    @Synchronized fun evictAll() = map.clear()
}
