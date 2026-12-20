package tv.own.owntv

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LaunchGuardTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun interruptedProcessRecoversOnceAndRotationIsNotACrash() {
        val marker = temp.root.resolve("marker")
        val cold = LaunchGuard(marker)
        assertFalse(cold.begin())
        assertFalse(cold.begin())
        val retry = LaunchGuard(marker)
        assertTrue(retry.begin())
        assertTrue(retry.begin())
        retry.finish()
        assertFalse(marker.exists())
        assertFalse(LaunchGuard(marker).begin())
    }

    @Test fun unavailableStorageDoesNotBlockLaunch() {
        assertFalse(LaunchGuard(temp.newFile().resolve("marker")).begin())
    }

    @Test fun stoppedBeforeProbeDoesNotLeaveMarker() {
        val marker = temp.root.resolve("marker")
        val attempt = LaunchGuard(marker)
        attempt.finish()
        assertFalse(attempt.begin())
        assertFalse(marker.exists())
    }
}
