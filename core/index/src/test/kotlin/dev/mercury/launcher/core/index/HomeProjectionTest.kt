package dev.mercury.launcher.core.index

import dev.mercury.launcher.domain.model.AppEntry
import dev.mercury.launcher.domain.model.AppKey
import dev.mercury.launcher.domain.model.PopupFolder
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class HomeProjectionTest {

    @Test
    fun `projects ordered favorites, renamed apps, hidden counts, and auto-hidden folder members`() {
        val mail = AppEntry(AppKey("com.mail", "Main"), "Mail")
        val chat = AppEntry(AppKey("com.chat", "Main"), "Chat", customLabel = "ZChat")
        val bank = AppEntry(AppKey("com.bank", "Main"), "Bank")
        val secret = AppEntry(AppKey("com.secret", "Main"), "Secret", isHidden = true)

        val workFolder = PopupFolder(
            id = "f-work",
            name = "Work",
            appKeys = listOf(bank.key.toCanonicalId()),
            hideMembersFromAllApps = true,
        )
        val openFolder = PopupFolder(
            id = "f-social",
            name = "Social",
            appKeys = listOf(chat.key.toCanonicalId()),
            hideMembersFromAllApps = false,
        )

        val projection = HomeProjectionEngine.project(
            apps = listOf(mail, chat, bank, secret),
            favoriteKeys = listOf(
                chat.key.toCanonicalId(),
                secret.key.toCanonicalId(),
                "missing/Act#PERSONAL",
                mail.key.toCanonicalId(),
            ),
            folders = listOf(workFolder, openFolder),
        )

        projection.favorites.map { it.key } shouldContainExactly listOf(chat.key, mail.key)
        projection.popupFolders shouldContainExactly listOf(workFolder, openFolder)
        projection.hiddenCount shouldBe 1
        projection.allAppsSections.map { it.key } shouldContainExactly listOf('M', 'Z')
        projection.allAppsSections.flatMap { it.apps }.map { it.key } shouldContainExactly listOf(mail.key, chat.key)
    }

    @Test
    fun `duplicate favorite keys project only one star row`() {
        val mail = AppEntry(AppKey("com.mail", "Main"), "Mail")
        val projection = HomeProjectionEngine.project(
            apps = listOf(mail),
            favoriteKeys = listOf(mail.key.toCanonicalId(), mail.key.toCanonicalId()),
            folders = emptyList(),
        )
        projection.favorites.map { it.key } shouldContainExactly listOf(mail.key)

        val surface = WaveIndexEngine.build(projection)
        surface.rows.filterIsInstance<WaveRow.AppRow>().count { it.app.key == mail.key } shouldBe 2
        // One row is the star favorite and one is the normal all-apps row; there is no duplicate star row.
        surface.buckets.first { it.key == WaveIndexEngine.FAVORITES_BUCKET_KEY }.rowCount shouldBe 1
    }
}
