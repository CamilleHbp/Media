package ac.mdiq.podcini.utils

/** Trace sections are scoped to synchronous work, so coroutine suspension cannot unbalance a thread. */
inline fun <T> performanceTrace(name: String, block: () -> T): T {
    android.os.Trace.beginSection("Podcini.$name")
    try { return block() } finally { android.os.Trace.endSection() }
}
fun performanceCounter(name: String, value: Long) {
    if (android.os.Build.VERSION.SDK_INT >= 29) android.os.Trace.setCounter("Podcini.$name", value)
}

/** Cross-thread journey from request to its first rendered page. */
class PerformanceJourney(private val name: String) : java.io.Closeable {
    private val cookie = nextCookie.incrementAndGet()
    private val finished = java.util.concurrent.atomic.AtomicBoolean(false)
    init { if (android.os.Build.VERSION.SDK_INT >= 29) android.os.Trace.beginAsyncSection("Podcini.$name", cookie) }
    override fun close() {
        if (finished.compareAndSet(false, true) && android.os.Build.VERSION.SDK_INT >= 29)
            android.os.Trace.endAsyncSection("Podcini.$name", cookie)
    }
    companion object { private val nextCookie = java.util.concurrent.atomic.AtomicInteger() }
}
