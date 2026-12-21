# Changelog

All notable changes to Mercury Launcher are documented in this file.

## [1.0.0] - 2026-12-21
### Production General Availability
- Full 13-module Android launcher architecture with 1:1+ feature parity with modern ergonomic single-list launchers.
- 15/15 Specification-Driven Development (SpecDD) requirements verified (`scripts/check_traceability.py --strict-verified`).
- 100% application line coverage and >=95% branch coverage enforced via Kover across all 10 pure-Kotlin JVM core modules.
- Play Store Policy & Data Safety Compliance Pack (`docs/PLAY_STORE_COMPLIANCE.md`) with zero telemetry and strict Android 15/16 permission hygiene.

## [0.9.0] - 2026-12-21
- Added `docs/PLAY_STORE_COMPLIANCE.md` covering `QUERY_ALL_PACKAGES`, optional `BIND_NOTIFICATION_LISTENER_SERVICE`, zero-telemetry Data Safety, and dual licensing.
- Upgraded `.github/workflows/ci.yml` to enforce strict traceability, Kover coverage gates, Robolectric contract tests, and debug APK builds.
- Aligned ART Baseline Profile (`app/src/main/baseline-prof.txt`) with exact compiled Kotlin bytecode signatures.

## [0.8.0] - 2026-12-21
- Implemented `:ui` with stateless Jetpack Compose `MercuryHomeScreen`, draw-phase 120Hz `WaveAlphabetScrollbar` (`Modifier.graphicsLayer`), TalkBack `CustomAccessibilityAction` letter jumps, left/right handedness mirroring, pop-up folders, and universal search bar.
- Implemented `:app` with `MainActivity`, Play-Store-compliant `AndroidManifest.xml`, R8 full-mode `proguard-rules.pro`, `baseline-prof.txt`, and `startup-prof.txt`.

## [0.7.0] - 2026-12-21
- Implemented `:platform:android` thin OS adapters (`AndroidRoleAndCatalogAdapter`, `CrashGuardedWidgetHostAdapter`, `AndroidNotificationAdapter`, `AndroidUsageStatsAdapter`, `AndroidWallpaperPaletteAdapter`, `SystemClockAdapter`).
- Added Robolectric contract test suite (`@MER-OS-01`), reaching 15/15 VERIFIED requirements.

## [0.6.0] - 2026-12-21
- Implemented `:core:backup` lossless `MercuryBackupV1` JSON/ZIP codec with Kotest property-based round-trip verification plus Nova Launcher JSON and Niagara `.nlb` importers (`@MER-BKP-01`).
- Implemented Apache-2.0 `:plugin-sdk` with `PluginManifestValidator`, provider contracts (`WeatherProvider`, `SearchProvider`, `CalendarProvider`), and capability-gated `PluginRegistry` (`@MER-PLG-01`).

## [0.5.0] - 2026-12-21
- Implemented `:core:iconpack` (`AppFilterParser`, `IconPackResolver`) with user override, pack drawable, adaptive monochrome with per-app opt-out, and monogram fallback (`@MER-ICON-01`).
- Implemented `:core:profiles` (`ProfileAndPostureEngine` for foldables/desktop/Tasker triggers and `PrivateSpacePolicy` for Android 15/16 Private Space locking) (`@MER-PROF-01`, `@MER-PROF-02`).

## [0.4.0] - 2026-12-21
- Implemented `:core:notifications` (`NotificationTriageEngine` with inline previews, digest batching, whitelist/mute rules, and `REASON_LOCKDOWN` hard purge) (`@MER-NOTIF-01`, `@MER-NOTIF-02`).
- Implemented `:core:wellbeing` (`UsageBreakerEngine` with gentle nudges, optional strict launch delays, and quiet hours) (`@MER-WELL-01`).

## [0.3.0] - 2026-12-21
- Implemented `:core:search` (`UniversalSearchEngine` with exact/prefix/acronym/T9/fuzzy subsequence ranking and `UtilityAndBangParser` offline recursive-descent calculator, unit/currency converter, and `!bang` resolver) (`@MER-SRCH-01`, `@MER-SRCH-02`).

## [0.2.0] - 2026-12-21
- Implemented `:core:index` (`TextNormalizer` with NFD + Cyrillic/Greek/Nordic transliteration, `AlphabeticalIndexEngine`, `HomeProjectionEngine`) (`@MER-IDX-01`, `@MER-IDX-02`).
- Implemented `:core:physics` (`WavePhysicsEngine` 120Hz raised-cosine displacement + handedness mirroring + spring settle, `HapticCadenceEngine` 50ms debounce) (`@MER-PHY-01`, `@MER-PHY-02`).

## [0.1.0] - 2026-12-21
- Established SpecDD contracts (`specs/adr/`, `specs/schemas/`, `specs/features/`, `specs/invariants/`, `specs/traceability.csv`), traceability gate (`scripts/check_traceability.py`), Gradle/Kover build infrastructure, and `:domain` pure-Kotlin models and narrow OS ports.
