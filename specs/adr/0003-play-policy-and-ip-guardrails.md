# ADR 0003: Google Play Policy, Accessibility & IP/Trade-Dress Guardrails

- **Status:** Accepted
- **Date:** 2026-12-21

## Context
Third-party Android launchers face strict Google Play automated and manual policy enforcement as well as IP/trade-dress boundaries.

## Decisions
1. **Target SDK & Permissions:**
   - Target Android 15/16 (`compileSdk = 35/36`, `targetSdk = 35/36`).
   - `QUERY_ALL_PACKAGES` is restricted strictly to on-device app discovery and search; zero off-device transmission.
   - `BIND_ACCESSIBILITY_SERVICE` is strictly opt-in (never requested during onboarding), MUST NOT set `isAccessibilityTool="true"`, and requires a standalone in-app prominent disclosure with explicit accept and decline flows.
   - `READ_CONTACTS` is opt-in for universal search with graceful degradation to `Intent.ACTION_PICK_CONTACTS` (ahead of the January 27, 2027 Android 17 policy deadline).
   - No `ACCESS_LOCAL_NETWORK` in the core APK; LAN integrations belong exclusively in external plugins.
2. **Zero-Telemetry Data Safety:** All search indexing, notification triage, usage tracking, and profile switching execute 100% locally. User-initiated JSON/ZIP backups go directly to user-controlled storage.
3. **Accessibility (WCAG 2.2 & TalkBack):** Minimum 48x48 dp interactive targets, >= 4.5:1 text contrast, and explicit `AccessibilityAction` letter-jump controls so TalkBack users are never trapped in continuous edge drags.
4. **IP & Trade-Dress Hygiene:** Achieve 1:1+ functional parity cleanly with 100% original branding, copy, typography, motion language, and iconography—never copying third-party trademarks, proprietary icon assets, or source code.
