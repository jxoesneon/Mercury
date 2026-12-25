# Mercury Plugin SDK

Pure-Kotlin, Android-free contract types for out-of-process Mercury plugins.
The Android-side discovery, enablement, and `ContentResolver.call` bridge lives
in `platform/android` (`PluginBridge.kt`); the host wiring lives in the app's
`PluginController`.

## Plugin manifest

A plugin is an ordinary Android app exporting a `ContentProvider` with:

- `<intent-filter>` action `dev.mercury.launcher.plugin.PROVIDER`
  ([PluginBridgeContract.PROVIDER_INTENT_ACTION])
- `<meta-data android:name="dev.mercury.launcher.plugin.MANIFEST"
  android:resource="@raw/manifest"/>` holding schema-validated JSON
  (`specs/schemas/mercury-plugin-manifest-v1.schema.json`)

The host validates the manifest with [PluginManifestValidator]. Invalid
manifests are listed in Settings but can never be enabled.

## Enablement

Every plugin is **off by default**. Enabling pins the package's signing
certificate SHA-256; if the certificate changes, the pin no longer matches and
the plugin is disabled ([PluginEnablementPolicy]). The enable dialog states
that typed search text is sent to the plugin and whether it declares network
use (`requiresNetwork`).

## Calls

The host calls `ContentResolver.call(authority, method, null, extras)` off the
main thread with a 1.5 s timeout ([PluginBridgeContract.PLUGIN_CALL_TIMEOUT_MS])
and per-plugin failure isolation. Methods:

| Method | Extras | Result Bundle |
| --- | --- | --- |
| `weather` | — | `temperatureCelsius` (double), `condition`, `location` |
| `search` | `query`, `limit` | `hits`: `ArrayList<Bundle>` of `id`, `title`, `subtitle`, `deepLinkUri` (≤10/plugin) |
| `calendar` | `nowEpochMs`, `limit` | `items`: `ArrayList<Bundle>` of `title`, `startEpochMs`, `endEpochMs` (≤5/plugin) |

## Deep links

Plugin-supplied deep links are opened only via `ACTION_VIEW` and only for
`http`, `https`, `geo`, `content`, or the plugin package's own explicit scheme
([PluginBridgeContract.isAllowedDeepLink]). `intent:`, `file:`, `javascript:`
and scheme-less URIs are rejected.

Weather renders in the home header, search hits merge into search results, and
calendar items feed the glance area. Mercury core performs no network I/O —
without an enabled plugin there is no weather.
