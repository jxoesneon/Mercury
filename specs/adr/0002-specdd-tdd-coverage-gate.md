# ADR 0002: SpecDD, TDD & ~100% Coverage Enforcement Gate

- **Status:** Accepted
- **Date:** 2026-12-21

## Context
Launchers run continuously as `ROLE_HOME` and cannot tolerate regressions in Unicode collation, wave geometry, notification privacy, or backup fidelity.

## Decisions
1. **Specification-Driven Development (SpecDD):** Every feature requirement has a stable ID (`@MER-<DOMAIN>-<NN>`) defined in `specs/features/mercury-parity-and-plus.feature`, mathematical contracts in `specs/invariants/core-invariants.md`, and machine-verifiable JSON Schemas in `specs/schemas/`.
2. **Traceability Enforcement:** `specs/traceability.csv` maps every requirement ID to its implementing module and test suite. `scripts/check_traceability.py` fails CI on any unmapped requirement ID or missing test reference.
3. **Kover Coverage Gates:**
   - Pure-Kotlin core modules (`:domain`, `:core:*`, `:plugin-sdk`): blocking CI gate at **>= 98% line** and **>= 95% branch** coverage (targeting 100%).
   - Exclusions are audited centrally in root `build.gradle.kts` (`*$$serializer`, synthetic `*Companion`).
4. **Property-Based & Flow Testing:** Use Kotest Property (`kotest-property`) for Unicode collation, wave physics clamping/monotonicity, and fuzzy search invariants; use Cash App Turbine for deterministic `StateFlow` / `Flow` verification.
5. **Android Adapter Verification:** Verify `:platform:android` adapters with Robolectric shadows (`ShadowLauncherApps`, `ShadowAppWidgetHost`, `ShadowNotificationListenerService`, `ShadowUsageStatsManager`, `ShadowWallpaperManager`).
