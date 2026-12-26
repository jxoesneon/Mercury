package dev.mercury.launcher.runtime

import android.content.ComponentName
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Enabled-services parsing must match full flattened components, not
 * substrings: a foreign package embedding Mercury's package name must not
 * false-positive, and entries must match in both flatten forms.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SystemPermissionGateTest {

    private val component = ComponentName(
        "dev.mercury.launcher",
        "dev.mercury.launcher.MercuryNotificationListenerService",
    )

    @Test
    fun `matches long flattened form`() {
        val flat = "com.other/.Foo:" + component.flattenToString()
        SystemPermissionGate.flattenedListContainsComponent(flat, component) shouldBe true
    }

    @Test
    fun `matches short flattened form`() {
        val short = ComponentName(
            "dev.mercury.launcher",
            "dev.mercury.launcher.MercuryNotificationListenerService",
        ).flattenToShortString()
        SystemPermissionGate.flattenedListContainsComponent(
            "com.other/.Foo:$short",
            component,
        ) shouldBe true
    }

    @Test
    fun `superstring package does not false-positive`() {
        // evil package embeds Mercury's package name as a substring.
        val evil = "dev.mercury.launcher.malware/dev.mercury.launcher.malware.FakeService"
        SystemPermissionGate.flattenedListContainsComponent(evil, component) shouldBe false
    }

    @Test
    fun `different class in same package does not match`() {
        val other = "dev.mercury.launcher/dev.mercury.launcher.OtherService"
        SystemPermissionGate.flattenedListContainsComponent(other, component) shouldBe false
    }

    @Test
    fun `blank and empty inputs never match`() {
        SystemPermissionGate.flattenedListContainsComponent("", component) shouldBe false
    }
}
