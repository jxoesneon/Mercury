# ADR 0001: Multi-Module Architecture, Hybrid Compose UI & Dual Licensing

- **Status:** Accepted
- **Date:** 2026-12-21

## Context
Mercury targets 1:1+ feature parity with Niagara Launcher Pro while maintaining 120Hz/144Hz zero-jank frame pacing, ~100% pure-Kotlin core test coverage, zero telemetry, and long-term extensibility.

## Decisions
1. **Pure-Kotlin JVM Core Isolation:** All domain logic, indexing, wave physics, universal search, notification triage, digital wellbeing, icon pack parsing, foldable/context profiles, and backup serialization live in zero-Android-import `kotlin("jvm")` modules (`:domain`, `:core:*`, `:plugin-sdk`).
2. **Thin Android Platform Adapters (`:platform:android`):** Narrow port interfaces bridge `RoleManager`, `LauncherApps`, Android 15/16 Archive & Private Space, `AppWidgetHost`, `NotificationListenerService`, `MediaSessionManager`, `UsageStatsManager`, `WallpaperManager`, and `VibrationEffect` into pure domain types.
3. **Hybrid Jetpack Compose + Isolated `AppWidgetHostView` (`:ui`, `:app`):** Use Compose with draw-phase lambdas (`Modifier.graphicsLayer`, `Modifier.drawBehind`, `Modifier.offset`) for 120Hz wave navigation, while isolating third-party `AppWidgetHostView` instances inside non-competing paged/pop-up containers to prevent nested scroll interception and Binder `TransactionTooLargeException` crash loops.
4. **Dual Licensing:** Core launcher modules are licensed under `GPL-3.0-only`. The `:plugin-sdk` module is licensed under `Apache-2.0` to foster an unrestricted third-party weather, search, and calendar provider ecosystem while keeping the core APK permission-lean.
