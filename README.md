# Mercury Launcher

A fast, ergonomic, zero-telemetry Android home launcher engineered with Specification-Driven Development (SpecDD), Test-Driven Development (TDD), and 100% pure-Kotlin core line coverage.

## Highlights
- **Ergonomic Single-List Home & 120Hz Wave Scrollbar**: One-handed favorites, pop-up folders, draw-phase raised-cosine wave displacement (`Modifier.graphicsLayer`), full left/right handedness mirroring, and TalkBack `CustomAccessibilityAction` letter jumps.
- **Unicode-Aware Indexing & Universal Search**: NFD normalization + Cyrillic/Greek/Nordic transliteration, T9/acronym/fuzzy ranking, offline recursive-descent calculator, unit & currency converter, and `!bang` search shortcuts.
- **Calm Notifications & Usage Breaker**: Inline previews, scheduled notification digests, whitelist/mute rules, Android `REASON_LOCKDOWN` hard purge, gentle nudges, and optional strict launch delays.
- **Icon Packs, Foldables & Private Space**: `appfilter.xml` icon pack resolution, adaptive monochrome with per-app opt-out, foldable/desktop posture layouts, Tasker context triggers, and Android 15/16 Private Space lock enforcement.
- **Lossless Backups & Migration**: Property-tested `MercuryBackupV1` JSON/ZIP codec with Nova Launcher JSON and Niagara `.nlb` importers.
- **Open Plugin Ecosystem**: Dual-licensed Apache-2.0 `:plugin-sdk` for weather, search, and calendar providers without adding network permissions to the core launcher.

## Architecture (13 Modules)
| Layer | Modules | Role |
| :--- | :--- | :--- |
| **Domain** | `:domain` | Pure-Kotlin immutable models & narrow OS port interfaces |
| **Core Engines** | `:core:index`, `:core:physics`, `:core:search`, `:core:notifications`, `:core:wellbeing`, `:core:iconpack`, `:core:profiles`, `:core:backup` | Zero-Android deterministic business logic (100% line / >=95% branch Kover gate) |
| **Plugin SDK** | `:plugin-sdk` | Apache-2.0 manifest validator, capability registry, and provider interfaces |
| **Android Platform** | `:platform:android` | Thin OS adapters + Robolectric contract test suite |
| **UI & App** | `:ui`, `:app` | Stateless Jetpack Compose UI, `MainActivity`, Play-Store-compliant manifest, R8 full mode, ART Baseline & Startup profiles |

## Verification Commands
```bash
# 1. Verify 15/15 SpecDD requirements traceability
python3 scripts/check_traceability.py --strict-verified

# 2. Run all JVM tests, Kover coverage gates, Robolectric contract tests, and APK build
gradle test koverVerify koverLog :platform:android:testDebugUnitTest :ui:assembleDebug :app:assembleDebug --no-daemon
```

## Compliance & Licensing
- See [`docs/PLAY_STORE_COMPLIANCE.md`](docs/PLAY_STORE_COMPLIANCE.md) for Google Play Store Data Safety and permission justifications.
- Core launcher modules are licensed under **GPL-3.0-only** ([`LICENSE`](LICENSE)).
- `:plugin-sdk` is licensed under **Apache-2.0** ([`plugin-sdk/LICENSE`](plugin-sdk/LICENSE)).
