package tv.own.owntv.player

import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Privacy-safe lifecycle trace for film HTTP opens. Every identifier is a process-local counter;
 * callers must never pass URLs, headers, titles, provider ids or credentials in [event] details.
 */
internal object FilmOpenTrace {
    private val nextRequestId = AtomicInteger()
    private val active = AtomicInteger()
    private val activeByKind = ConcurrentHashMap<String, AtomicInteger>()

    class Handle internal constructor(
        internal val id: Int,
        internal val kind: String,
        internal val stage: String,
        private val openedNanos: Long,
    ) {
        internal val bytes = AtomicLong()
        internal val firstByteLogged = AtomicBoolean()
        internal val eof = AtomicBoolean()
        private val finished = AtomicBoolean()

        internal fun elapsedMs(): Long = (System.nanoTime() - openedNanos) / 1_000_000
        internal fun finishOnce(): Boolean = finished.compareAndSet(false, true)
    }

    fun event(message: String) = LiveDiagnosticsLog.event("filmtrace $message")

    fun open(kind: String, stage: String, detail: String = ""): Handle {
        val handle = Handle(nextRequestId.incrementAndGet(), kind, stage, System.nanoTime())
        val total = active.incrementAndGet()
        val kindCount = activeByKind.getOrPut(kind) { AtomicInteger() }.incrementAndGet()
        event(
            "r${handle.id} open kind=$kind stage=$stage active=$total ${kind}Active=$kindCount" +
                if (detail.isNotEmpty()) " $detail" else "",
        )
        return handle
    }

    fun headers(handle: Handle, response: Response) {
        event(
            "r${handle.id} headers code=${response.code} redirect=${response.priorResponse != null} " +
                "length=${response.body.contentLength()} t=${handle.elapsedMs()}ms active=${active.get()}",
        )
    }

    fun failed(handle: Handle, outcome: String) = finish(handle, outcome)

    /** Transfer body ownership to the consumer and complete the active count exactly once on close. */
    fun wrap(response: Response, handle: Handle): Response {
        val delegate = response.body
        val traced = object : ResponseBody() {
            private val tracedSource = object : ForwardingSource(delegate.source()) {
                override fun read(sink: Buffer, byteCount: Long): Long {
                    val read = super.read(sink, byteCount)
                    if (read > 0) {
                        if (handle.firstByteLogged.compareAndSet(false, true)) {
                            event("r${handle.id} first-byte t=${handle.elapsedMs()}ms active=${active.get()}")
                        }
                        handle.bytes.addAndGet(read)
                    } else if (read == -1L && handle.eof.compareAndSet(false, true)) {
                        event("r${handle.id} eof bytes=${handle.bytes.get()} t=${handle.elapsedMs()}ms active=${active.get()}")
                    }
                    return read
                }

                override fun close() {
                    try {
                        super.close()
                    } finally {
                        finish(handle, if (handle.eof.get()) "close-after-eof" else "close-early")
                    }
                }
            }.buffer()

            override fun contentType() = delegate.contentType()
            override fun contentLength() = delegate.contentLength()
            override fun source() = tracedSource
        }
        return response.newBuilder().body(traced).build()
    }

    private fun finish(handle: Handle, outcome: String) {
        if (!handle.finishOnce()) return
        val total = active.decrementAndGet().coerceAtLeast(0)
        val kindCount = activeByKind[handle.kind]?.decrementAndGet()?.coerceAtLeast(0) ?: 0
        event(
            "r${handle.id} close outcome=$outcome bytes=${handle.bytes.get()} eof=${handle.eof.get()} " +
                "t=${handle.elapsedMs()}ms active=$total ${handle.kind}Active=$kindCount",
        )
    }
}
