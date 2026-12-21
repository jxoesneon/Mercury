package dev.mercury.launcher.core.profiles

import dev.mercury.launcher.domain.model.DisplayPosture
import dev.mercury.launcher.domain.model.Handedness
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ProfileAndPostureEngineTest {

    @Test
    fun `switches foldable postures, context profiles, and Tasker triggers atomically`() {
        val coverLayout = PostureLayoutConfig(DisplayPosture.FOLDABLE_COVER, listOf("a/b#PERSONAL"), 1, Handedness.RIGHT)
        val innerLayout = PostureLayoutConfig(DisplayPosture.FOLDABLE_INNER, listOf("c/d#PERSONAL"), 2, Handedness.LEFT)
        val workLayout = PostureLayoutConfig(DisplayPosture.PHONE_PORTRAIT, listOf("w/w#WORK"), 1, Handedness.RIGHT)

        val personal = ContextProfileConfig(
            id = "personal",
            name = "Personal",
            mode = ContextMode.DEFAULT,
            postureLayouts = mapOf(
                DisplayPosture.FOLDABLE_COVER to coverLayout,
                DisplayPosture.FOLDABLE_INNER to innerLayout,
            ),
        )
        val work = ContextProfileConfig(
            id = "work",
            name = "Work",
            mode = ContextMode.WORK,
            postureLayouts = mapOf(DisplayPosture.PHONE_PORTRAIT to workLayout),
            triggerTag = "tasker:work_wifi",
        )

        val engine = ProfileAndPostureEngine(listOf(personal, work), "personal", DisplayPosture.FOLDABLE_COVER)
        engine.activeProfileId shouldBe "personal"
        engine.activePosture shouldBe DisplayPosture.FOLDABLE_COVER
        engine.currentLayout() shouldBe coverLayout

        engine.switchPosture(DisplayPosture.FOLDABLE_INNER) shouldBe innerLayout
        engine.switchPosture(DisplayPosture.DESKTOP_CONNECTED) shouldBe coverLayout // fallback to first layout

        engine.switchProfileById("missing").shouldBeFalse()
        engine.switchProfileById("work").shouldBeTrue()
        engine.currentLayout() shouldBe workLayout

        engine.applyTrigger("unknown").shouldBeFalse()
        engine.applyTrigger("tasker:work_wifi").shouldBeTrue()
        engine.activeProfileId shouldBe "work"

        ContextMode.entries.size shouldBe 5
        shouldThrow<IllegalArgumentException> { PostureLayoutConfig(DisplayPosture.PHONE_PORTRAIT, emptyList(), columnCount = 0) }
        shouldThrow<IllegalArgumentException> { PostureLayoutConfig(DisplayPosture.PHONE_PORTRAIT, emptyList(), columnCount = 5) }
        shouldThrow<IllegalArgumentException> { ContextProfileConfig("", "N", ContextMode.DEFAULT, mapOf(DisplayPosture.PHONE_PORTRAIT to workLayout)) }
        shouldThrow<IllegalArgumentException> { ContextProfileConfig("id", " ", ContextMode.DEFAULT, mapOf(DisplayPosture.PHONE_PORTRAIT to workLayout)) }
        shouldThrow<IllegalArgumentException> { ContextProfileConfig("id", "N", ContextMode.DEFAULT, emptyMap()) }
        shouldThrow<IllegalArgumentException> { ProfileAndPostureEngine(emptyList(), "id") }
        shouldThrow<IllegalArgumentException> { ProfileAndPostureEngine(listOf(work), "missing") }
    }
}
