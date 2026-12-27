package tv.own.owntv.player

import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** A single GET, from focus through playback. No range splice or second connection. */
internal class FocusedFilm(client: OkHttpClient, url: String, private val agent: String) : AutoCloseable {
    // ProgressiveMediaPeriod includes the ICY opt-in even for progressive video.
    // Omitting it makes a normal Media3 open miss this request and acquire a second slot.
    private val request = Request.Builder().url(url).header("User-Agent", agent).header(ICY, "1")
        .header("Accept-Encoding", "identity").build()
    private val call = client.newCall(request)
    private val io = client.dispatcher.executorService
    private val ready = CountDownLatch(1)
    private val response = AtomicReference<Response?>()
    private val claimed = AtomicBoolean()
    private val trace = FilmOpenTrace.open("focus", "initial")
    internal val traceId: Int get() = trace.id

    init {
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                FilmOpenTrace.failed(trace, "io")
                ready.countDown()
            }
            override fun onResponse(call: Call, response: Response) {
                FilmOpenTrace.headers(trace, response)
                this@FocusedFilm.response.set(FilmOpenTrace.wrap(response, trace))
                if (call.isCanceled()) this@FocusedFilm.response.getAndSet(null)?.close()
                ready.countDown()
            }
        })
    }

    fun matches(url: String, ua: String) = request.url.toString() == url && agent == ua

    /** Called only on the loader thread. Keep the original final URL after redirects. */
    fun take(actual: Request): Response? {
        val compatible = actual.url == request.url && actual.method == request.method &&
            actual.headers.names().none { actual.headers(it) != request.headers(it) } &&
            actual.header("User-Agent") == agent
        if (!compatible || !claimed.compareAndSet(false, true)) {
            FilmOpenTrace.event("r${trace.id} focus-take miss compatible=$compatible")
            return null
        }
        val waitStart = System.nanoTime()
        try {
            if (!ready.await(12, TimeUnit.SECONDS)) {
                FilmOpenTrace.event("r${trace.id} focus-take timeout")
                close()
            }
        } catch (e: InterruptedException) {
            FilmOpenTrace.event("r${trace.id} focus-take interrupted")
            close()
            Thread.currentThread().interrupt()
            throw java.io.InterruptedIOException()
        }
        val taken = response.getAndSet(null)
        val waitMs = (System.nanoTime() - waitStart) / 1_000_000
        FilmOpenTrace.event("r${trace.id} focus-take ${if (taken != null) "hit" else "empty"} waitMs=$waitMs")
        return taken
    }

    override fun close() {
        FilmOpenTrace.event("r${trace.id} focus-close")
        call.cancel()
        ready.countDown()
        // Closing an unread HTTP/1 body can drain the socket. Focus changes
        // and activity teardown arrive on Android's main thread.
        response.getAndSet(null)?.let { unused ->
            io.execute { runCatching { unused.close() } }
        }
    }

    private companion object {
        const val ICY = "Icy-MetaData"
    }
}
