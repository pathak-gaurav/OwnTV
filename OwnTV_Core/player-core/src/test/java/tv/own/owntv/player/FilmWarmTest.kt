package tv.own.owntv.player

import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Episode-focus warm-up on an unknown or one-connection source must not open the film. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FilmWarmTest {
    @Test
    fun singleConnectionWarmUpLooksUpDnsWithoutOpeningMedia() {
        val lookups = CopyOnWriteArrayList<String>()
        val mediaOpens = AtomicInteger()
        val dns = Dns { host ->
            lookups += host
            listOf(InetAddress.getByName("127.0.0.1"))
        }
        val http = OkHttpClient.Builder().dns(dns).addInterceptor { chain ->
            mediaOpens.incrementAndGet()
            throw IOException("unexpected warm-up media open: ${chain.request().url}")
        }.build()
        val h = MpvHarness(httpClient = http)

        h.player.warmFilm("http://warm.test/movie/u/p/10.mp4", connectionLimit = 1)
        h.advance(349)
        assertEquals(emptyList<String>(), lookups)
        h.advance(1)

        val deadline = System.nanoTime() + 2_000_000_000L
        while (lookups.isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(10)
            h.idle()
        }
        assertEquals(listOf("warm.test"), lookups)
        assertEquals(0, mediaOpens.get())
    }
}
