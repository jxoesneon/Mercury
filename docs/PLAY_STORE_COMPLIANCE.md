# Google Play Store Policy & Data Safety Compliance

## 1. Target API & Platform Support
- **compileSdk / targetSdk:** Android 15 (API 35), designed for seamless Android 16 (API 36) compatibility.
- **minSdk:** Android 10 (API 29).
- **Foldables & Large Screens:** Full `DisplayPosture` support (`PHONE_PORTRAIT`, `FOLDABLE_COVER`, `FOLDABLE_INNER`, `DESKTOP_CONNECTED`) via `:core:profiles`.
- **Android 15/16 Private Space:** Strictly enforces OS lock state and hidden entry-point visibility via `PrivateSpacePolicy`.

## 2. Sensitive Permissions Justification
| Permission | Scope | Policy Justification |
| :--- | :--- | :--- |
| `QUERY_ALL_PACKAGES` | Core launcher | Core home-screen (`CATEGORY_HOME`) functionality to enumerate installed apps on-device. Package inventories are never transmitted off-device. |
| `BIND_NOTIFICATION_LISTENER_SERVICE` | Optional (opt-in) | Powers inline notification previews, quick-reply dispatch, and scheduled notification digest summaries. Purges all cached notification payloads immediately on Android `REASON_LOCKDOWN`. |
| `PACKAGE_USAGE_STATS` | Optional (opt-in) | Powers local Usage Breaker gentle nudges and optional launch delays (`:core:wellbeing`). Graceful zero-fallback when ungranted. |
| `BIND_ACCESSIBILITY_SERVICE` | Optional (opt-in) | Powers the `MercuryLockScreenAccessibilityService` lock-screen shortcut (`GLOBAL_ACTION_LOCK_SCREEN` only). Declared non-exported with `canRetrieveWindowContent="false"` and `canPerformGestures="false"`; it reads no screen content and stays inert until the user enables it in Accessibility settings. |
| `ACCESS_LOCAL_NETWORK` | Not declared in core | Core APK requests zero local-network discovery permissions; network-requiring providers are isolated behind the Apache-2.0 `:plugin-sdk`. |
| `POST_NOTIFICATIONS` | Optional (opt-in, API 33+) | Lets the app post scheduled notification digest summaries. Requested at runtime only; digest posting degrades gracefully when denied. |
| `READ_CALENDAR` | Optional (opt-in) | Powers the next-event glance accessory and calendar-event local search. Queried on-device only; results never leave the device. |
| `READ_CONTACTS` | Optional (opt-in) | Powers contacts local search. Contact names are matched on-device only and are never transmitted. |
| `READ_EXTERNAL_STORAGE` (`maxSdkVersion=28`) | Optional (opt-in, Android 9 and below) | Powers local file search on pre-scoped-storage devices only. On Android 10+ (API 29+) the declaration is inert and file search is unavailable. |
| `ACCESS_HIDDEN_PROFILES` | Normal (install-time) | Required for a home launcher to enumerate and launch apps inside Android 15+ hidden/private profiles so they can be hidden or shown correctly. Profile contents are never exfiltrated. |
| `EXPAND_STATUS_BAR` | Normal (install-time) | Lets the downward home-screen swipe gesture expand the notification shade, matching stock-launcher behavior. It grants no read access to notifications. |
| `INTERNET` | Opt-in by user action | Used exclusively for user-initiated typeface downloads from the google/fonts open-source repository (OFL-licensed fonts). No telemetry, analytics, or background sync; zero network traffic occurs unless the user explicitly taps a font download in Appearance settings. |

## 3. Data Safety Declaration
- **Data collected:** None.
- **Data shared with third parties:** None.
- **Analytics / Crash SDKs:** None.
- **Backups:** User-initiated local JSON/ZIP exports (`MercuryBackupV1`) with `android:allowBackup="false"` to prevent silent cloud leakage of launcher state.

## 4. Accessibility & Ergonomics
- Draw-phase 120Hz `WaveAlphabetScrollbar` provides TalkBack `CustomAccessibilityAction` jump targets for every active letter bucket.
- Full left-handed and right-handed layout mirroring (`Handedness.LEFT` / `Handedness.RIGHT`).

## 5. Licensing & IP Hygiene
- Core launcher modules (`:domain`, `:core:*`, `:platform:android`, `:ui`, `:app`): **GPL-3.0-only**.
- External plugin contract module (`:plugin-sdk`): **Apache-2.0** (`plugin-sdk/LICENSE`).
- All source code, physics math, icons, and schemas are original clean-room implementations.
