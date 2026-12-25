package dev.mercury.launcher.platform.android

import android.appwidget.AppWidgetHost
import android.content.Context
import android.os.TransactionTooLargeException
import androidx.test.core.app.ApplicationProvider
import dev.mercury.launcher.domain.model.NotificationItem
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.longs.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidAdaptersTest {

    @Test
    fun crashGuardedWidgetHostRecoversFromBinderFailures() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val failingHost = object : AppWidgetHost(context, 42) {
            override fun startListening() {
                throw RuntimeException(TransactionTooLargeException("widget payload too large"))
            }
        }
        val adapter = CrashGuardedWidgetHostAdapter(failingHost)
        adapter.startListening().isFailure.shouldBeTrue()
        val id = adapter.allocateWidgetId()
        adapter.deleteWidgetId(id)
        adapter.stopListening()
    }

    @Test
    fun notificationAdapterSupportsReplyDismissRebindAndLockdownPurge() = runTest {
        var replied = ""
        var dismissed = ""
        var rebindCount = 0
        val adapter = AndroidNotificationAdapter(
            onReplyDispatch = { id, text ->
                replied = "$id:$text"
                true
            },
            onDismissDispatch = { dismissed = it },
            onRebindDispatch = { rebindCount++ },
        )
        val item = NotificationItem("n1", "com.chat", "Alice", "Hi", 1000L, hasReplyAction = true)
        adapter.updateActive(listOf(item))
        adapter.notifications.first() shouldBe listOf(item)

        adapter.sendReply("n1", "   ").shouldBeFalse()
        adapter.sendReply("n1", "On my way").shouldBeTrue()
        replied shouldBe "n1:On my way"

        adapter.dismiss("n1")
        dismissed shouldBe "n1"
        adapter.notifications.first() shouldBe emptyList()

        adapter.updateActive(listOf(item))
        adapter.onLockdownPurge()
        adapter.notifications.first() shouldBe emptyList()

        adapter.requestRebind()
        rebindCount shouldBe 1
    }

    @Test
    fun usageStatsWallpaperAndClockAdaptersWorkSafelyUnderRobolectric() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val clock = SystemClockAdapter()
        clock.nowEpochMs() shouldBeGreaterThan 0L

        val usage = AndroidUsageStatsAdapter(context, clock)
        usage.usageMinutesToday("com.example") shouldBe 0
        usage.totalLaunches("com.example") shouldBe 0
    }
}
