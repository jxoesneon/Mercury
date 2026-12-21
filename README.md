# Mercury

**Mercury** is an ultra-fluid, local-first Android launcher engineered with Specification-Driven Development (SpecDD), Test-Driven Development (TDD), and strict ~100% pure-Kotlin core test coverage.

## Key Capabilities

- **Ergonomic Wave Navigation:** Single-page vertical favorites list with a 120Hz/144Hz draw-phase alphabetical wave scrollbar, Fitts's Law edge pinning, left/right-handed mirroring, and granular haptic cadence.
- **Pop-up Folders & Unlimited Widget Stacks:** Swipe-to-reveal contextual folders, shortcuts, inline notifications, and paged widget stacks isolated from scroll-interception traps.
- **Universal Offline Search:** Instant fuzzy, T9, and Latin-transliterated search across apps, shortcuts, contacts, calendar, local files, built-in calculator, unit/currency conversions, and custom `!bang` web providers.
- **Granular Notification Triage & Focus:** Inline replies, custom digest schedules, priority whitelist rules, pending-notification section, Android Lockdown purge, and Usage Breaker with optional strict focus delays.
- **Icon Packs & Theming:** `appfilter.xml` and grayscale mask parsing, Icon Assistant override persistence, adaptive/monochrome theming, custom fonts, and Material You wallpaper color extraction.
- **Foldable & Multi-Display Independence:** Separate favorite lists, layouts, widget stacks, and handedness per display posture (Cover, Inner, Connected Desktop) plus context profiles (Work, Focus, Sleep, Travel) and Tasker/Intent triggers.
- **Open Backup & Apache-2.0 Plugin SDK:** Human-readable, schema-validated JSON/ZIP backup/restore, Nova and Niagara `.nlb` importers, and an Apache-2.0 decoupled plugin SDK for weather, search, and calendar providers.
- **Zero Telemetry:** All indexing, ranking, notification triage, and profile switching run 100% on-device.

## Architecture

Mercury isolates all domain logic, indexing, physics, search, notification triage, wellbeing, icon packs, profiles, and backup serialization into pure-Kotlin JVM modules with zero Android framework imports:

- `:domain` — Canonical models, narrow OS port interfaces, and shared fakes
- `:core:index` — Unicode/ICU A–Z partitioning, transliteration, favorites, auto-hide foldered apps
- `:core:physics` — 120Hz wave scrollbar geometry, spring physics, Fitts's Law hit-testing, haptic cadence
- `:core:search` — Universal offline search (fuzzy, T9, transliteration, calculator, unit/currency, `!bangs`)
- `:core:notifications` — Inline notification state, custom digest scheduler, whitelist/priority triage, lockdown purge
- `:core:wellbeing` — Usage Breaker mindful nudges + optional strict launch delays & schedules
- `:core:iconpack` — `appfilter.xml` & grayscale mask parser, Icon Assistant override store, monochrome fallback
- `:core:profiles` — Foldable posture layouts, Work/Focus/Sleep/Travel profiles, Private Space visibility rules
- `:core:backup` — Versioned JSON/ZIP backup codec + Nova & Niagara `.nlb` importers
- `:plugin-sdk` — Apache-2.0 decoupled plugin contract & manifest validator
- `:platform:android` — Thin OS adapters (`RoleManager`, `LauncherApps`, `AppWidgetHost`, `NotificationListenerService`, `MediaSessionManager`, `UsageStatsManager`, `WallpaperManager`, `VibrationEffect`)
- `:ui` — Stateless Jetpack Compose UI & draw-phase wave rendering
- `:app` — Android application shell, Baseline/Startup profiles, R8 full mode

## Verification Commands

```bash
# Run all pure-Kotlin unit & property tests + enforce Kover coverage gates
./gradlew test koverVerify

# Validate SpecDD traceability matrix and zero-attribution checks
python3 scripts/check_traceability.py
```

## Licensing

Core launcher modules are licensed under **GPL-3.0-only**. The `:plugin-sdk` module is licensed under **Apache-2.0**.
