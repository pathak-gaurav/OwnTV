package tv.own.owntv.player

import android.os.Looper
import androidx.media3.common.util.UnstableApi
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import com.sun.net.httpserver.HttpServer
import java.io.Closeable
import java.net.InetSocketAddress
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tv.own.owntv.core.player.EnginePreference

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FilmPreloadOwnershipTest {
    @get:Rule val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private val media = expandMdat(requireNotNull(javaClass.getResourceAsStream("/media/sample_h264.mp4")).readBytes())
    private lateinit var panel: StrictFilmPanel
    private lateinit var harness: MpvHarness

    @Before
    fun setUp() {
        panel = StrictFilmPanel(media)
        harness = MpvHarness(httpClient = OkHttpClient())
    }

    @After
    fun tearDown() {
        harness.player.release()
        panel.close()
    }

    @Test
    fun matchingExoOpenConsumesTheFocusedPreloadOnce() {
        warmAndPlay(startPositionMs = 0)
        pumpUntil(15_000) { harness.player.duration.value > 0 || harness.player.error.value != null }

        assertNull(panel.report(), harness.player.error.value)
        assertTrue(panel.report(), harness.player.duration.value > 0)
        assertEquals(panel.report(), 0, panel.refused.get())
        assertEquals(panel.report(), 1, panel.initialMediaOpens())
        assertTrue(panel.report(), panel.peak.get() <= 1)
    }

    @Test
    fun resumeExoOpenAlsoConsumesOrClosesTheFocusedPreloadBeforeRanging() {
        warmAndPlay(startPositionMs = 15_000)
        pumpUntil(15_000) { harness.player.duration.value > 0 || harness.player.error.value != null }

        assertNull(panel.report(), harness.player.error.value)
        assertTrue(panel.report(), harness.player.duration.value > 0)
        assertEquals(panel.report(), 0, panel.refused.get())
        assertTrue(panel.report(), panel.peak.get() <= 1)
    }

    @Test
    fun stoppingFilmPlaybackReleasesTheActiveUpstreamResponse() {
        warmAndPlay(startPositionMs = 0)
        pumpUntil(15_000) { harness.player.duration.value > 0 || harness.player.error.value != null }
        assertNull(panel.report(), harness.player.error.value)
        assertTrue(panel.report(), panel.active.get() > 0)

        harness.player.stop()
        harness.settle()
        Thread.sleep(500)
        harness.settle()

        assertEquals(panel.report(), 0, panel.active.get())
    }

    @Test
    fun mpvStartDuringRelayPreloadDoesNotOverlapTheIncompleteWarmRead() {
        val key = "7:MOVIE:10"
        val playbackHttp = OkHttpClient()
        harness.core.onLoadfile = { url -> openAsMpv(url, playbackHttp) }
        harness.player.warmCatalogMovie(panel.movieUrl, key, 2, EnginePreference.MPV_FIRST, selected = false)
        pumpUntil(3_000) { panel.seen.any { it.path == "/final/movie.mp4" && it.range != null } }

        harness.player.play(
            panel.movieUrl,
            isLive = false,
            contentKey = key,
            vodEngineOverride = EnginePreference.MPV_FIRST,
            catalogMovie = true,
            connectionLimit = 2,
        )
        harness.settle()
        pumpUntil(5_000) {
            panel.refused.get() > 0 || panel.seen.count { it.path == "/final/movie.mp4" } >= 2
        }

        assertEquals(panel.report(), 0, panel.byteZeroRefusals())
        assertEquals(panel.report(), 1, panel.byteZeroRangeOpens())
        assertTrue(panel.report(), panel.peak.get() <= 1)
    }

    @Test
    fun repeatedWarmOfTheSameFilmReusesTheIncompletePreparedRelay() {
        val key = "7:MOVIE:10"
        harness.player.warmCatalogMovie(panel.movieUrl, key, 2, EnginePreference.MPV_FIRST, selected = false)
        pumpUntil(3_000) { panel.seen.any { it.path == "/final/movie.mp4" && it.range != null } }

        harness.player.warmCatalogMovie(panel.movieUrl, key, 2, EnginePreference.MPV_FIRST, selected = true)
        pumpFor(1_200)

        assertEquals(panel.report(), 0, panel.byteZeroRefusals())
        assertEquals(panel.report(), 1, panel.byteZeroRangeOpens())
    }

    @Test
    fun resumeDuringRelayPreloadAlsoReusesTheByteZeroOwner() {
        val key = "7:MOVIE:10"
        harness.player.warmCatalogMovie(panel.movieUrl, key, 2, EnginePreference.EXO_FIRST, selected = false)
        pumpUntil(3_000) { panel.seen.any { it.path == "/final/movie.mp4" && it.range != null } }

        harness.player.play(
            panel.movieUrl,
            isLive = false,
            startPositionMs = 15_000,
            contentKey = key,
            vodEngineOverride = EnginePreference.EXO_FIRST,
            catalogMovie = true,
            connectionLimit = 2,
        )
        harness.settle()
        pumpUntil(15_000) { harness.player.duration.value > 0 || harness.player.error.value != null }

        assertNull(panel.report(), harness.player.error.value)
        assertTrue(panel.report(), harness.player.duration.value > 0)
        assertEquals(panel.report(), 0, panel.byteZeroRefusals())
        assertEquals(panel.report(), 1, panel.byteZeroRangeOpens())
    }

    @Test
    fun stoppingUnusedRelayPreloadReleasesUpstreamWithoutReopening() {
        val key = "7:MOVIE:10"
        harness.player.warmCatalogMovie(panel.movieUrl, key, 2, EnginePreference.MPV_FIRST, selected = false)
        pumpUntil(3_000) { panel.seen.any { it.path == "/final/movie.mp4" && it.range != null } }
        assertTrue(panel.report(), panel.active.get() > 0)
        val opensBeforeStop = panel.mediaRequests()

        harness.player.stop()
        harness.settle()
        Thread.sleep(500)
        harness.settle()
        pumpFor(500)

        assertEquals(panel.report(), 0, panel.active.get())
        assertEquals(panel.report(), opensBeforeStop, panel.mediaRequests())
        assertEquals(panel.report(), 0, panel.refused.get())
    }

    @Test
    fun relayParallelDiscoveryDoesNotImmediatelyStackBusyRefusals() {
        val key = "7:MOVIE:10"
        harness.player.play(
            panel.movieUrl,
            isLive = false,
            contentKey = key,
            vodEngineOverride = EnginePreference.EXO_FIRST,
            catalogMovie = true,
            connectionLimit = 2,
        )
        harness.settle()
        pumpUntil(15_000) { harness.player.duration.value > 0 || harness.player.error.value != null }

        assertNull(panel.report(), harness.player.error.value)
        assertTrue(panel.report(), harness.player.duration.value > 0)
        assertTrue(panel.report(), panel.refused.get() <= 1)
    }

    @Test
    fun directExoPlaybackStillUsesTheUpstreamReopenPacer() {
        val key = "7:MOVIE:10"
        val reopenWaitsBefore = reopenWaits()
        harness.player.play(
            panel.movieUrl,
            isLive = false,
            contentKey = key,
            vodEngineOverride = EnginePreference.EXO_FIRST,
            catalogMovie = true,
            connectionLimit = 1,
        )
        harness.settle()
        pumpUntil(15_000) { harness.player.duration.value > 0 || harness.player.error.value != null }

        assertNull(panel.report(), harness.player.error.value)
        assertTrue(panel.report(), harness.player.duration.value > 0)
        assertTrue(panel.report(), reopenWaits() > reopenWaitsBefore)
    }

    @Test
    fun playDuringRelayPreloadDoesNotOverlapTheIncompleteWarmRead() {
        val key = "7:MOVIE:10"
        val reopenWaitsBefore = reopenWaits()
        harness.player.warmCatalogMovie(panel.movieUrl, key, 2, EnginePreference.EXO_FIRST, selected = false)
        pumpUntil(3_000) { panel.seen.any { it.path == "/final/movie.mp4" && it.range != null } }

        harness.player.play(
            panel.movieUrl,
            isLive = false,
            contentKey = key,
            vodEngineOverride = EnginePreference.EXO_FIRST,
            catalogMovie = true,
            connectionLimit = 2,
        )
        harness.settle()
        pumpUntil(15_000) { harness.player.duration.value > 0 || harness.player.error.value != null }

        assertNull(panel.report(), harness.player.error.value)
        assertTrue(panel.report(), harness.player.duration.value > 0)
        assertEquals(panel.report(), 0, panel.byteZeroRefusals())
        assertEquals(panel.report(), 1, panel.byteZeroRangeOpens())
        assertEquals(panel.report(), 0, panel.opensWhileByteZeroActive.get())
        assertEquals("relay loopback opens must not use the upstream reopen pacer", reopenWaitsBefore, reopenWaits())
    }

    private fun reopenWaits() = LiveDiagnosticsLog.snapshot().lines().count { it.contains("exo reopen-wait") }

    private fun openAsMpv(url: String, client: OkHttpClient) {
        Thread {
            runCatching {
                client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    val input = response.body.byteStream()
                    input.read()
                    Thread.sleep(2_000)
                }
            }
        }.apply { isDaemon = true }.start()
    }

    private fun warmAndPlay(startPositionMs: Long) {
        val key = "7:MOVIE:10"
        harness.player.warmCatalogMovie(panel.movieUrl, key, 1, EnginePreference.EXO_FIRST, selected = true)
        harness.settle()
        harness.player.play(
            panel.movieUrl,
            isLive = false,
            startPositionMs = startPositionMs,
            contentKey = key,
            vodEngineOverride = EnginePreference.EXO_FIRST,
            catalogMovie = true,
            connectionLimit = 1,
        )
        harness.settle()
    }

    private fun pumpFor(limitMs: Long) {
        var spent = 0L
        while (spent < limitMs) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
            Thread.sleep(5)
            spent += 20
        }
        harness.settle()
    }

    private fun pumpUntil(limitMs: Long, done: () -> Boolean) {
        var spent = 0L
        while (!done()) {
            assertTrue("not reached after ${spent}ms\n" + panel.report(), spent < limitMs)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
            Thread.sleep(5)
            spent += 20
        }
        harness.settle()
    }

    private class StrictFilmPanel(private val bytes: ByteArray) : Closeable {
        data class Seen(val atMs: Long, val path: String, val range: String?, val status: Int, val activeAtOpen: Int)
        val seen = CopyOnWriteArrayList<Seen>()
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val refused = AtomicInteger()
        val opensWhileByteZeroActive = AtomicInteger()
        private val activeByteZero = AtomicInteger()
        private val started = System.nanoTime()
        private val executor = Executors.newCachedThreadPool()
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = this@StrictFilmPanel.executor
            createContext("/movie.mp4") { ex ->
                ex.responseHeaders.add("Location", "/final/movie.mp4")
                record(ex, 302, active.get())
                ex.sendResponseHeaders(302, -1)
                ex.close()
            }
            createContext("/final/movie.mp4") { ex ->
                val already = active.get()
                val range = ex.requestHeaders.getFirst("Range")
                if (already > 0) {
                    refused.incrementAndGet()
                    record(ex, 458, already)
                    ex.sendResponseHeaders(458, 0)
                    ex.close()
                    return@createContext
                }
                active.incrementAndGet()
                peak.updateAndGet { maxOf(it, active.get()) }
                var servingByteZero = false
                try {
                    val (first, last) = rangeBounds(range)
                    servingByteZero = range?.startsWith("bytes=0-") == true
                    if (servingByteZero) activeByteZero.incrementAndGet()
                    else if (activeByteZero.get() > 0) opensWhileByteZeroActive.incrementAndGet()
                    val status = if (range == null) 200 else 206
                    record(ex, status, already)
                    if (range != null) ex.responseHeaders.add("Content-Range", "bytes $first-$last/${bytes.size}")
                    ex.responseHeaders.add("Accept-Ranges", "bytes")
                    ex.responseHeaders.add("ETag", "\"film\"")
                    ex.responseHeaders.add("Content-Type", "video/mp4")
                    ex.sendResponseHeaders(status, (last - first + 1).toLong())
                    ex.responseBody.use { out ->
                        var at = first
                        while (at <= last) {
                            val n = minOf(512, last - at + 1)
                            try {
                                out.write(bytes, at, n)
                                out.flush()
                            } catch (_: java.io.IOException) {
                                break
                            }
                            at += n
                            try {
                                Thread.sleep(2)
                            } catch (_: InterruptedException) {
                                break
                            }
                        }
                    }
                } finally {
                    if (servingByteZero) activeByteZero.decrementAndGet()
                    active.decrementAndGet()
                    ex.close()
                }
            }
            start()
        }
        val movieUrl = "http://127.0.0.1:${server.address.port}/movie.mp4"

        fun initialMediaOpens() = seen.count { it.path == "/final/movie.mp4" && it.range == null && it.status != 458 }

        fun byteZeroRangeOpens() = seen.count {
            it.path == "/final/movie.mp4" && it.range?.startsWith("bytes=0-") == true && it.status != 458
        }

        fun byteZeroRefusals() = seen.count {
            it.path == "/final/movie.mp4" && it.range?.startsWith("bytes=0-") == true && it.status == 458
        }

        fun mediaRequests() = seen.count { it.path == "/final/movie.mp4" }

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
        }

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
