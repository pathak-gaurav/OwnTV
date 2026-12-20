package tv.own.owntv

import java.io.File
import java.io.IOException

/** One attempt per process. No profile IDs, stream URLs or exception text on disk.
 * Unlike a JVM exception handler this also survives a native decoder crash.
 * Both methods run on IO. Rotation must never look like a second launch. */
internal class LaunchGuard(private val marker: File) {
    private var recovery: Boolean? = null
    private var finished = false

    @Synchronized fun begin(): Boolean {
        if (finished) return false
        recovery?.let { return it }
        val interrupted = try {
            !marker.createNewFile() && marker.isFile
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        }
        recovery = interrupted
        return interrupted
    }

    @Synchronized fun finish() {
        if (finished) return
        finished = true
        try { marker.delete() } catch (_: SecurityException) { }
    }
}
