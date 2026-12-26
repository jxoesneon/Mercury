package dev.mercury.launcher.runtime

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.mercury.launcher.core.search.SearchBang
import io.kotest.matchers.shouldBe
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Store-boundary validation: only http/https urlTemplates may be ingested —
 * exotic schemes are an injection vector via imported backups.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BangValidationTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clearPrefs() {
        context.getSharedPreferences(
            LauncherStateStore.PREFS_NAME,
            Context.MODE_PRIVATE,
        ).edit().clear().commit()
    }

    @Test
    fun `http and https templates are allowed`() {
        LauncherStateStore.isAllowedBangTemplate("https://duckduckgo.com/?q={q}") shouldBe true
        LauncherStateStore.isAllowedBangTemplate("http://example.com/{q}") shouldBe true
        LauncherStateStore.isAllowedBangTemplate("  HTTPS://UPPERCASE.OK/{q}") shouldBe true
    }

    @Test
    fun `non-web schemes are rejected`() {
        LauncherStateStore.isAllowedBangTemplate("javascript:alert(1)//{q}") shouldBe false
        LauncherStateStore.isAllowedBangTemplate("file:///etc/passwd{q}") shouldBe false
        LauncherStateStore.isAllowedBangTemplate("intent://x{q}") shouldBe false
        LauncherStateStore.isAllowedBangTemplate("content://contacts/{q}") shouldBe false
        LauncherStateStore.isAllowedBangTemplate("") shouldBe false
    }

    @Test
    fun `setSearchBangs drops non-web templates`() {
        val store = LauncherStateStore(context)
        store.setSearchBangs(
            listOf(
                SearchBang("!g", "Good", "https://google.com/search?q={q}"),
                SearchBang("!x", "Evil", "javascript:alert(1)//{q}"),
            ),
        )
        store.searchBangs.value.map { it.trigger } shouldBe listOf("!g")
        // Rejected bangs must not persist either.
        LauncherStateStore(context).searchBangs.value.map { it.trigger } shouldBe listOf("!g")
    }
}
