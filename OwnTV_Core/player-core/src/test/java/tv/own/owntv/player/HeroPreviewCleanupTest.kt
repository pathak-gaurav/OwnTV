package tv.own.owntv.player

import android.graphics.SurfaceTexture
import android.os.Looper
import android.view.Surface
import androidx.media3.common.util.UnstableApi
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import com.sun.net.httpserver.HttpServer
import java.io.Closeable
import java.io.IOException
import java.net.InetSocketAddress
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tv.own.owntv.core.network.StreamingHttpClient

/** A stopped Home hero preview must let its in-flight film response go, not keep the panel session. */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HeroPreviewCleanupTest {
    @get:Rule val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private val media = expandMdat(requireNotNull(javaClass.getResourceAsStream("/media/sample_h264.mp4")).readBytes())
    private lateinit var server: SlowMediaServer
    private lateinit var engine: HeroPreviewEngine
    private lateinit var surface: Surface

    @Before
    fun setUp() {
        server = SlowMediaServer(media)
        engine = HeroPreviewEngine(RuntimeEnvironment.getApplication(), StreamingHttpClient(OkHttpClient()))
        surface = Surface(SurfaceTexture(0))
        engine.setSurface(surface)
    }

    @After
    fun tearDown() {
        engine.release()
        surface.release()
        server.close()
    }

    @Test
    fun stopClosesTheInflightPreviewAndDoesNotReopenIt() {
        engine.play(server.url)
        runUntil(10_000) { engine.state.value == HeroPreviewEngine.State.PLAYING && server.active.get() > 0 }
        assertTrue(server.report(), server.active.get() > 0)

        engine.stop()
        runUntil(3_000) { server.active.get() == 0 }
        assertEquals(server.report(), 0, server.active.get())
        assertEquals(HeroPreviewEngine.State.IDLE, engine.state.value)

        val requestsAtStop = server.requests.get()
        repeat(100) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
            Thread.sleep(1)
        }
        assertEquals(server.report(), requestsAtStop, server.requests.get())
    }

    private fun runUntil(limitMs: Long, done: () -> Boolean) {
        var spent = 0L
        while (!done()) {
            check(spent < limitMs) { "not reached after ${spent}ms\n${server.report()} state=${engine.state.value}" }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
            Thread.sleep(1)
            spent += 20
        }
    }

    private class SlowMediaServer(private val bytes: ByteArray) : Closeable {
        val requests = AtomicInteger()
        val active = AtomicInteger()
        val outcomes = CopyOnWriteArrayList<String>()
        private val executor = Executors.newCachedThreadPool()
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = this@SlowMediaServer.executor
            createContext("/movie.mp4") { ex ->
                requests.incrementAndGet()
                active.incrementAndGet()
                var outcome = "complete"
                try {
                    val range = ex.requestHeaders.getFirst("Range")
                    val (first, last) = rangeBounds(range)
                    val status = if (range == null) 200 else 206
                    if (range != null) ex.responseHeaders.add("Content-Range", "bytes $first-$last/${bytes.size}")
                    ex.responseHeaders.add("Accept-Ranges", "bytes")
                    ex.responseHeaders.add("Content-Type", "video/mp4")
                    ex.sendResponseHeaders(status, (last - first + 1).toLong())
                    ex.responseBody.use { out ->
                        var at = first
                        while (at <= last) {
                            val n = minOf(512, last - at + 1)
                            try {
                                out.write(bytes, at, n)
                                out.flush()
                            } catch (_: IOException) {
                                outcome = "peer-closed"
                                break
                            }
                            at += n
                            try {
                                Thread.sleep(2)
                            } catch (_: InterruptedException) {
                                outcome = "interrupted"
                                break
                            }
                        }
                    }
                } catch (_: IOException) {
                    outcome = "peer-closed"
                } finally {
                    outcomes += outcome
                    active.decrementAndGet()
                    ex.close()
                }
            }
            start()
        }
        val url = "http://127.0.0.1:${server.address.port}/movie.mp4"

        private fun rangeBounds(range: String?): Pair<Int, Int> {
            if (range == null) return 0 to bytes.size - 1
            val spec = range.removePrefix("bytes=").split('-')
            val first = spec[0].toIntOrNull() ?: 0
            val last = spec.getOrNull(1)?.toIntOrNull() ?: (bytes.size - 1)
            return first to minOf(last, bytes.size - 1)
        }

        fun report(): String = "requests=${requests.get()} active=${active.get()} outcomes=$outcomes"

        override fun close() {
            server.stop(0)
            executor.shutdownNow()
        }
    }

    private companion object {
        fun expandMdat(source: ByteArray, totalBytes: Int = 20 * 1024 * 1024): ByteArray {
            val mdat = findBox(source, "mdat")
            val size = readInt(source, mdat - 4)
            val end = mdat - 4 + size
            val padding = totalBytes - source.size
            val out = ByteArray(source.size + padding)
            source.copyInto(out, 0, 0, end)
            source.copyInto(out, end + padding, end)
            writeInt(out, mdat - 4, size + padding)
            return out
        }

        private fun findBox(bytes: ByteArray, type: String): Int {
            val needle = type.toByteArray(Charsets.US_ASCII)
            for (at in 4 until bytes.size - needle.size) {
                if (bytes.copyOfRange(at, at + needle.size).contentEquals(needle)) return at
            }
            error("missing MP4 box $type")
        }

        private fun readInt(bytes: ByteArray, at: Int) =
            ((bytes[at].toInt() and 0xff) shl 24) or ((bytes[at + 1].toInt() and 0xff) shl 16) or
                ((bytes[at + 2].toInt() and 0xff) shl 8) or (bytes[at + 3].toInt() and 0xff)

        private fun writeInt(bytes: ByteArray, at: Int, value: Int) {
            bytes[at] = (value ushr 24).toByte(); bytes[at + 1] = (value ushr 16).toByte()
            bytes[at + 2] = (value ushr 8).toByte(); bytes[at + 3] = value.toByte()
        }
    }
}
