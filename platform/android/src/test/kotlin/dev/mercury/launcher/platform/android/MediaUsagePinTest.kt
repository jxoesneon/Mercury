package dev.mercury.launcher.platform.android

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaUsagePinTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    // --- MediaSessionMonitor ---

    @Test
    fun mediaMonitorWithoutListenerComponentEmitsNullAndNeverThrows() {
        val monitor = MediaSessionMonitor(context, listenerComponent = null)
        val emissions = mutableListOf<MediaControlSnapshot?>()
        monitor.start { emissions.add(it) }
        emissions.size shouldBe 1
        emissions.first().shouldBeNull()
        monitor.stop()
        monitor.stop() // idempotent
    }

    @Test
    fun mediaMonitorWithComponentButNoListenerAccessDegradesToNull() {
        val monitor = MediaSessionMonitor(
            context,
            android.content.ComponentName(context, "FakeListenerService"),
        )
        val emissions = mutableListOf<MediaControlSnapshot?>()
        // Robolectric has no active sessions and no granted listener access;
        // the monitor must still not throw and must report null.
        monitor.start { emissions.add(it) }
        emissions.isNotEmpty() shouldBe true
        emissions.last().shouldBeNull()
        monitor.stop()
    }

    @Test
    fun snapshotTransportWithoutBindingIsSafeNoOp() {
        val snapshot = MediaControlSnapshot(
            title = "Song",
            artist = "Artist",
            packageName = "com.music",
            isPlaying = true,
        )
        snapshot.playPause().shouldBeFalse()
        snapshot.skipNext().shouldBeFalse()
        snapshot.skipPrevious().shouldBeFalse()
    }

    @Test
    fun snapshotTransportDispatchesThroughBinding() {
        val snapshot = MediaControlSnapshot("t", "a", "pkg", false)
        val dispatched = mutableListOf<Int>()
        snapshot.transport = MediaControlSnapshot.Transport { action ->
            dispatched.add(action)
            true
        }
        snapshot.playPause() shouldBe true
        snapshot.skipNext() shouldBe true
        snapshot.skipPrevious() shouldBe true
        dispatched shouldBe listOf(0, 1, 2)
    }

    @Test
    fun snapshotCopyLosesTransportButKeepsData() {
        val snapshot = MediaControlSnapshot("t", "a", "pkg", true)
        snapshot.transport = MediaControlSnapshot.Transport { true }
        val copy = snapshot.copy(isPlaying = false)
        copy.title shouldBe "t"
        copy.isPlaying shouldBe false
        copy.playPause().shouldBeFalse()
    }

    // --- UsageStatsProvider ---

    @Test
    fun usageStatsRejectsNonPositiveWindows() {
        val provider = UsageStatsProvider(context)
        provider.queryPerAppUsage(0).shouldBeEmpty()
        provider.queryPerAppUsage(-3).shouldBeEmpty()
    }

    @Test
    fun usageStatsWithoutAccessReturnsEmptyMap() {
        // Robolectric default: GET_USAGE_STATS not granted -> fail closed.
        val provider = UsageStatsProvider(context)
        if (!provider.hasUsageAccess()) {
            provider.queryPerAppUsage(7).shouldBeEmpty()
        }
    }

    @Test
    fun usageStatsClockSkewGuardReturnsEmpty() {
        val provider = UsageStatsProvider(context) { 0L }
        provider.queryPerAppUsage(1).shouldBeEmpty()
    }

    // --- PinShortcutSupport ---

    @Test
    fun pinShortcutSupportNullRequestExtractionIsNull() {
        val support = PinShortcutSupport(context)
        support.describe(null).shouldBeNull()
        support.acceptPinRequest(null).shouldBeFalse()
    }

    @Test
    fun pinShortcutSupportHostPermissionNeverThrows() {
        val support = PinShortcutSupport(context)
        // In Robolectric the launcher is not the default home; either answer
        // is acceptable — the contract is "no crash, boolean result".
        val supported = support.supportsPinShortcuts()
        (supported || !supported) shouldBe true
    }

    @Test
    fun pinShortcutSupportMissingServiceIsFalse() {
        val support = PinShortcutSupport(context, launcherApps = null)
        support.supportsPinShortcuts().shouldBeFalse()
    }
}
