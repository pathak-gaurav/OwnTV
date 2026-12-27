package tv.own.owntv.player

import android.graphics.SurfaceTexture
import android.os.Looper
import android.view.Surface
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import com.sun.net.httpserver.HttpServer
import java.io.Closeable
import java.io.IOException
import java.net.InetSocketAddress
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Response
import org.junit.After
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
import tv.own.owntv.core.player.PlayerBudget

/**
 * What a one-session HTTP panel sees while ExoPlayer opens a redirected progressive film:
 * the request order, Range headers, overlap, and any 458 the overlap earns.
 */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExoFilmHttpTest {
    @get:Rule val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private val media = expandMdat(requireNotNull(javaClass.getResourceAsStream("/media/sample_h264.mp4")).readBytes())
    private lateinit var panel: SingleSessionPanel
    private lateinit var engine: ExoSubtitleEngine
    private lateinit var surface: Surface
    private val failure = AtomicReference<PlaybackFailure?>()
    private val httpEvents = CopyOnWriteArrayList<String>()
    private val clockStarted = System.nanoTime()
    private val firstFrame = AtomicBoolean()
    private val prepared = AtomicBoolean()
    private val positionMs = AtomicReference(0L)

    @Before
    fun setUp() {
        panel = SingleSessionPanel(media)
        val app = RuntimeEnvironment.getApplication()
        failure.set(null)
        firstFrame.set(false)
        httpEvents.clear()
        val baseHttp = OkHttpClient.Builder().eventListener(object : EventListener() {
            override fun callStart(call: Call) = event("open", call)
            override fun responseHeadersEnd(call: Call, response: Response) = event("headers-${response.code}", call)
            override fun callEnd(call: Call) = event("close", call)
            override fun callFailed(call: Call, ioe: IOException) = event("failed", call)
        }).build()
        engine = ExoSubtitleEngine(
            app,
            StreamingHttpClient(baseHttp),
            PlayerBudget("48MiB", "16MiB", "10", "30", lowSpec = true, filmCeilingBytes = 96L * 1024 * 1024),
            object : ExoSubtitleEngine.Callbacks {
                override fun onPlayingChanged(playing: Boolean) = Unit
                override fun onBuffering(buffering: Boolean) = Unit
                override fun onVideoSize(width: Int, height: Int, pixelRatio: Float) = Unit
                override fun onPositionDuration(positionMs: Long, durationMs: Long, bufferedMs: Long) {
                    this@ExoFilmHttpTest.positionMs.set(positionMs)
                    if (durationMs > 0) prepared.set(true)
                }
                override fun onFirstFrame() { firstFrame.set(true) }
                override fun onCues(cues: List<Cue>) = Unit
                override fun onAudioTracks(tracks: List<TrackOption>) = Unit
                override fun onTextTracks(tracks: List<TrackOption>) = Unit
                override fun onVideoFps(fps: Float) = Unit
                override fun onError(failure: PlaybackFailure) { this@ExoFilmHttpTest.failure.set(failure) }
                override fun onEnded() = Unit
            },
            AudioDelayClock(),
        )
        engine.filmReconnects = 0
        engine.allowBrowserRetry = true
        surface = Surface(SurfaceTexture(0))
        engine.setSurface(surface)
    }

    @After
    fun tearDown() {
        engine.release()
        surface.release()
        panel.close()
    }

    @Test
    fun redirectedResumeDoesNotOverlapRangeRequests() {
        engine.start(panel.redirectingUrl, positionMs = 15_000, surface = surface, subLang = null, subTypeIndex = -1)
        runUntil(12_000) { firstFrame.get() || failure.get() != null }
        val report = panel.report() + httpEvents.joinToString("")
        assertTrue(report, firstFrame.get())
        assertTrue(report, panel.refused.get() == 0)
        assertTrue(report, panel.peak.get() <= 1)
    }

    @Test
    fun redirectedStartFromZeroDoesNotOverlapRequests() {
        engine.start(panel.redirectingUrl, positionMs = 0, surface = surface, subLang = null, subTypeIndex = -1)
        runUntil(12_000) { firstFrame.get() || failure.get() != null }
        val report = panel.report() + httpEvents.joinToString("")
        assertTrue(report, firstFrame.get())
        assertTrue(report, panel.refused.get() == 0)
    }

    @Test
    fun busyOpenRetriesOnceThroughTheEngine() {
        panel.busyEveryOpen = true
        engine.filmReconnects = 1
        engine.start(panel.redirectingUrl, positionMs = 0, surface = surface, subLang = null, subTypeIndex = -1)
        runUntil(12_000) { failure.get() != null }
        assertTrue(panel.report(), failure.get() == PlaybackFailure.AccountInUse)
        assertTrue(panel.report(), panel.refused.get() == 2)
    }

    @Test
    fun busyOpenHonoursDisabledRetries() {
        panel.busyEveryOpen = true
        engine.filmReconnects = 0
        engine.start(panel.redirectingUrl, positionMs = 0, surface = surface, subLang = null, subTypeIndex = -1)
        runUntil(12_000) { failure.get() != null }
        assertTrue(panel.report(), failure.get() == PlaybackFailure.AccountInUse)
        assertTrue(panel.report(), panel.refused.get() == 1)
    }

    @Test
    fun readyWhilePausedDoesNotEarnBackTheBusyRetry() {
        engine.filmReconnects = 1
        engine.start(panel.redirectingUrl, positionMs = 0, surface = surface, subLang = null, subTypeIndex = -1)
        engine.pause()
        runUntil(8_000) { prepared.get() || failure.get() != null }
        assertTrue(panel.report(), prepared.get())
        assertTrue(panel.report(), failure.get() == null)

        panel.busyRanges = true
        engine.seekTo(5_000)
        runUntil(12_000) { failure.get() != null }
        assertTrue(panel.report(), failure.get() == PlaybackFailure.AccountInUse)
        assertTrue(panel.report(), panel.refused.get() == 2)
    }

    @Test
    fun stoppingDuringTheBusyWaitDoesNotReopen() {
        panel.busyEveryOpen = true
        engine.filmReconnects = 1
        engine.start(panel.redirectingUrl, positionMs = 0, surface = surface, subLang = null, subTypeIndex = -1)
        runUntil(5_000) { panel.refused.get() == 1 }
        // Let the loader deliver the refusal to the player, but stop inside the two-second busy wait.
        repeat(10) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
            Thread.sleep(10)
        }
        engine.stop()
        repeat(150) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
            Thread.sleep(1)
        }
        assertTrue(panel.report(), panel.refused.get() == 1)
        assertTrue(panel.report(), failure.get() == null)
    }

    private fun event(kind: String, call: Call) {
        val at = (System.nanoTime() - clockStarted) / 1_000_000
        httpEvents += at.toString() + "ms client-" + kind + " " + call.request().url.encodedPath +
            " range=" + call.request().header("Range") + "\n"
    }

    private fun runUntil(limitMs: Long, done: () -> Boolean) {
        var spent = 0L
        while (!done()) {
            check(spent < limitMs) {
                "not reached after ${spent}ms: failure=${failure.get()}\n${panel.report()}"
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
            Thread.sleep(1)
            spent += 20
        }
    }

    /** A redirecting panel that allows one open media response at a time. */
    private class SingleSessionPanel(private val bytes: ByteArray) : Closeable {
        data class Seen(val atMs: Long, val path: String, val range: String?, val status: Int, val activeAtOpen: Int)
        data class Ended(val atMs: Long, val path: String, val range: String?, val outcome: String)
        val seen = CopyOnWriteArrayList<Seen>()
        val ended = CopyOnWriteArrayList<Ended>()
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val refused = AtomicInteger()
        @Volatile var busyEveryOpen = false
        @Volatile var busyRanges = false
        private val started = System.nanoTime()
        private val executor = Executors.newCachedThreadPool()
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = this@SingleSessionPanel.executor
            createContext("/movie.mp4") { ex ->
                ex.responseHeaders.add("Location", "/final/movie.mp4")
                record(ex, 302, active.get())
                ex.sendResponseHeaders(302, -1)
                ex.close()
            }
            createContext("/final/movie.mp4") { ex ->
                val already = active.get()
                val range = ex.requestHeaders.getFirst("Range")
                if (busyEveryOpen || busyRanges && range != null) {
                    refused.incrementAndGet()
                    record(ex, 458, already)
                    ex.sendResponseHeaders(458, 0)
                    ex.close()
                    return@createContext
                }
                if (already > 0) {
                    refused.incrementAndGet()
                    record(ex, 458, already)
                    ex.sendResponseHeaders(458, 0)
                    ex.close()
                    return@createContext
                }
                active.incrementAndGet()
                peak.updateAndGet { maxOf(it, active.get()) }
                try {
                    val (first, last) = rangeBounds(range)
                    val status = if (range == null) 200 else 206
                    record(ex, status, already)
                    if (range != null) ex.responseHeaders.add("Content-Range", "bytes $first-$last/${bytes.size}")
                    ex.responseHeaders.add("Accept-Ranges", "bytes")
                    ex.responseHeaders.add("ETag", "\"film\"")
                    ex.responseHeaders.add("Content-Type", "video/mp4")
                    ex.sendResponseHeaders(status, (last - first + 1).toLong())
                    var outcome = "complete"
                    ex.responseBody.use { out ->
                        var at = first
                        while (at <= last) {
                            val n = minOf(512, last - at + 1)
                            try {
                                out.write(bytes, at, n)
                                out.flush()
                            } catch (_: java.io.IOException) {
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
                    ended += Ended((System.nanoTime() - started) / 1_000_000, ex.requestURI.path, range, outcome)
                } finally {
                    active.decrementAndGet()
                    ex.close()
                }
            }
            start()
        }
        val redirectingUrl = "http://127.0.0.1:${server.address.port}/movie.mp4"

        private fun rangeBounds(range: String?): Pair<Int, Int> {
            if (range == null) return 0 to bytes.lastIndex
            val spec = range.removePrefix("bytes=").substringBefore(',')
            val first = spec.substringBefore('-').toIntOrNull() ?: 0
            val last = spec.substringAfter('-', "").toIntOrNull() ?: bytes.lastIndex
            return first.coerceIn(0, bytes.lastIndex) to last.coerceIn(first, bytes.lastIndex)
        }

        private fun record(ex: com.sun.net.httpserver.HttpExchange, status: Int, activeAtOpen: Int) {
            seen += Seen(
                (System.nanoTime() - started) / 1_000_000,
                ex.requestURI.path,
                ex.requestHeaders.getFirst("Range"),
                status,
                activeAtOpen,
            )
        }

        fun report(): String = buildString {
            append("requests=").append(seen.size)
            append(" refused=").append(refused.get())
            append(" peakActive=").append(peak.get()).append('\n')
            seen.forEach {
                append(it.atMs).append("ms ").append(it.status).append(' ').append(it.path)
                    .append(" range=").append(it.range).append(" activeAtOpen=").append(it.activeAtOpen).append('\n')
            }
            ended.forEach {
                append(it.atMs).append("ms ended ").append(it.path)
                    .append(" range=").append(it.range).append(' ').append(it.outcome).append('\n')
            }
        }

        override fun close() {
            server.stop(0)
            executor.shutdownNow()
        }
    }

    private companion object {
        /** Progressive MP4s on a panel are not 100 KB long. Grow the sample's mdat with dead bytes
         *  (the frame offsets before them are unchanged), so ExoPlayer cannot buffer the whole file
         *  before a resume/seek and the panel really sees its range requests. */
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
