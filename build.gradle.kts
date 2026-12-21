plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kover)
}

val pureJvmModules = setOf(
    "domain",
    "index",
    "physics",
    "search",
    "notifications",
    "wellbeing",
    "iconpack",
    "profiles",
    "backup",
    "plugin-sdk",
)

subprojects {
    group = "dev.mercury.launcher"
    version = "0.1.0"

    plugins.withId("org.jetbrains.kotlin.jvm") {
        apply(plugin = "org.jetbrains.kotlinx.kover")

        tasks.withType<Test>().configureEach {
            useJUnitPlatform()
        }

        extensions.configure<kotlinx.kover.gradle.plugin.dsl.KoverProjectExtension> {
            reports {
                filters {
                    excludes {
                        classes(
                            "*$\$serializer",
                            "*Companion",
                        )
                    }
                }
                verify {
                    rule("Mercury Core Coverage Gate") {
                        minBound(98, kotlinx.kover.gradle.plugin.dsl.CoverageUnit.LINE)
                        minBound(95, kotlinx.kover.gradle.plugin.dsl.CoverageUnit.BRANCH)
                    }
                }
            }
        }
    }
}

dependencies {
    subprojects.filter { it.name in pureJvmModules }.forEach { sub ->
        kover(sub)
    }
}

kover {
    reports {
        verify {
            rule("Mercury Merged Core Gate") {
                minBound(98, kotlinx.kover.gradle.plugin.dsl.CoverageUnit.LINE)
                minBound(95, kotlinx.kover.gradle.plugin.dsl.CoverageUnit.BRANCH)
            }
        }
    }
}
