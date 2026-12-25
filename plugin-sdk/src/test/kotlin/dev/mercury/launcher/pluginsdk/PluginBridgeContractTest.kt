package dev.mercury.launcher.pluginsdk

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/**
 * @MER-PLG-01 contract tests: deep-link allowlist and cert-pin enablement.
 */
class PluginBridgeContractTest {

    // region deep links

    @Test
    fun `allowed schemes pass`() {
        PluginBridgeContract.isAllowedDeepLink("https://example.com/x", "com.plugin") shouldBe true
        PluginBridgeContract.isAllowedDeepLink("http://example.com", "com.plugin") shouldBe true
        PluginBridgeContract.isAllowedDeepLink("geo:37.4,-122.0", "com.plugin") shouldBe true
        PluginBridgeContract.isAllowedDeepLink("content://media/item/1", "com.plugin") shouldBe true
    }

    @Test
    fun `plugin own package scheme passes`() {
        PluginBridgeContract.isAllowedDeepLink(
            "com.plugin.app://open/42",
            "com.plugin.app",
        ) shouldBe true
    }

    @Test
    fun `dangerous and foreign schemes rejected`() {
        PluginBridgeContract.isAllowedDeepLink("intent://x#Intent;end", "com.plugin") shouldBe false
        PluginBridgeContract.isAllowedDeepLink("file:///sdcard/x", "com.plugin") shouldBe false
        PluginBridgeContract.isAllowedDeepLink("javascript:alert(1)", "com.plugin") shouldBe false
        PluginBridgeContract.isAllowedDeepLink("ftp://example.com", "com.plugin") shouldBe false
        PluginBridgeContract.isAllowedDeepLink("com.other.app://x", "com.plugin") shouldBe false
        PluginBridgeContract.isAllowedDeepLink("mailto:a@b.c", "com.plugin") shouldBe false
    }

    @Test
    fun `blank and scheme-less links rejected`() {
        PluginBridgeContract.isAllowedDeepLink(null, "com.plugin") shouldBe false
        PluginBridgeContract.isAllowedDeepLink("", "com.plugin") shouldBe false
        PluginBridgeContract.isAllowedDeepLink("   ", "com.plugin") shouldBe false
        PluginBridgeContract.isAllowedDeepLink("/relative/path", "com.plugin") shouldBe false
        PluginBridgeContract.isAllowedDeepLink("example.com/path", "com.plugin") shouldBe false
    }

    @Test
    fun `scheme matching is case-insensitive`() {
        PluginBridgeContract.isAllowedDeepLink("HTTPS://example.com", "com.plugin") shouldBe true
    }

    // endregion

    // region enablement policy

    @Test
    fun `no pin means disabled by default`() {
        PluginEnablementPolicy.isActive(null, "aa") shouldBe false
        PluginEnablementPolicy.isActive(null, null) shouldBe false
    }

    @Test
    fun `matching cert enables`() {
        PluginEnablementPolicy.isActive("aabbcc", "AABBCC") shouldBe true
    }

    @Test
    fun `cert change disables`() {
        PluginEnablementPolicy.isActive("aabbcc", "ddeeff") shouldBe false
        PluginEnablementPolicy.isActive("aabbcc", null) shouldBe false
    }

    // endregion
}
