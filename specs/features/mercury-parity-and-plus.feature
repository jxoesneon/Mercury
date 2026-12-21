Feature: Mercury Android Launcher 1:1+ Parity & Differentiators

  @MER-IDX-01
  Scenario: Unicode and Latin-transliterated alphabetical indexing
    Given a catalog of installed apps with Latin, accented, CJK, Cyrillic, numeric, and symbol names
    When Mercury builds the alphabetical section index
    Then every visible app belongs to exactly one deterministic section bucket
    And accented Latin names normalize cleanly into their base A-Z bucket

  @MER-IDX-02
  Scenario: Favorites ordering, hiding, renaming, and auto-hiding foldered apps
    Given a user marks favorites, renames an app, hides an app, and enables auto-hide for folder members
    When Mercury projects the home screen and full A-Z list
    Then favorites appear in exact user order
    And hidden apps and auto-hidden folder members are excluded from the main A-Z list

  @MER-PHY-01
  Scenario: 120Hz alphabetical wave scrollbar geometry and Fitts's Law hit-testing
    Given a viewport height, handedness edge, and touch pointer Y coordinate
    When Mercury evaluates the wave displacement field for every section label
    Then all displacements are finite, bounded, symmetric around the pointer, and monotonic in index mapping

  @MER-PHY-02
  Scenario: Haptic cadence throttling on rapid alphabet scrubbing
    Given a sequence of rapid letter transitions during edge scrubbing
    When elapsed time between ticks is under 50ms
    Then intermediate ticks are throttled while section snappings still emit distinct click feedback

  @MER-SRCH-01
  Scenario: Offline universal search across apps, shortcuts, contacts, calendar, and files
    Given a query with typos, T9 digits, or Latin transliteration
    When Mercury executes offline universal search
    Then exact prefix matches rank strictly ahead of fuzzy matches and non-matches are excluded

  @MER-SRCH-02
  Scenario: Built-in calculator, unit/currency converter, and custom !bang web providers
    Given an arithmetic expression, unit conversion, or !bang query
    When Mercury parses the search input
    Then deterministic offline answers or resolved bang URLs are produced without network calls

  @MER-NOTIF-01
  Scenario: Inline notification previews, custom digest schedules, and priority whitelist
    Given incoming notifications and user-configured digest interval and whitelist rules
    When Mercury triages each notification
    Then whitelisted/urgent alerts surface inline while non-urgent alerts batch into the scheduled digest
    And ongoing system notifications are excluded from silent summaries

  @MER-NOTIF-02
  Scenario: Android Lockdown mode notification purge
    Given cached inline notifications on the home screen
    When Android emits REASON_LOCKDOWN
    Then Mercury immediately purges all cached notification payloads from memory

  @MER-WELL-01
  Scenario: Usage Breaker gentle nudges and optional strict launch delays
    Given a configured gentle nudge threshold and optional strict focus package list
    When a user launches an app after exceeding threshold or during a strict focus schedule
    Then Mercury emits either a mindful break nudge or a deterministic countdown delay gate

  @MER-ICON-01
  Scenario: Icon pack appfilter.xml parsing, Icon Assistant overrides, and monochrome fallback
    Given an icon pack appfilter.xml, user per-app overrides, and adaptive icon metadata
    When Mercury resolves an app icon
    Then user overrides persist across pack switches and missing icons fall back cleanly

  @MER-PROF-01
  Scenario: Foldable dual-layout independence and context profiles
    Given distinct configurations for Cover, Inner, and Desktop display postures plus Work/Focus profiles
    When posture or active context profile changes
    Then Mercury switches favorites, column count, widget stack, and handedness atomically

  @MER-PROF-02
  Scenario: Android 15/16 Private Space visibility and lock state
    Given a Private Space profile with PRIVATE_SPACE_ENTRYPOINT_HIDDEN enabled
    When Private Space is locked (quiet mode enabled)
    Then Private Space apps and entry point remain hidden until explicitly unlocked

  @MER-BKP-01
  Scenario: Open JSON/ZIP backup round-trip and Nova/Niagara .nlb import
    Given a complete Mercury configuration or a legacy Nova/Niagara backup payload
    When Mercury exports or imports the archive
    Then round-trip serialization is lossless and legacy favorites/folders map cleanly

  @MER-PLG-01
  Scenario: Apache-2.0 Plugin SDK manifest validation and capability isolation
    Given a third-party plugin manifest declaring capabilities and network usage
    When Mercury registers the plugin
    Then invalid manifests are rejected and core APK remains zero-telemetry

  @MER-OS-01
  Scenario: Crash-guarded AppWidgetHost and Android platform adapters
    Given Android system services via thin platform adapters
    When AppWidgetHost encounters TransactionTooLargeException or NotificationListener disconnects
    Then Mercury isolates the failing widget or requests rebind without crashing ROLE_HOME
