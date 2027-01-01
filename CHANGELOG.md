# Changelog

## 0.2.3 — dashboard crash fix

### Fixed

* Opening the Dashboard no longer throws `IllegalFormatConversionException: f != java.lang.Integer`.
  The FPS summary line used `%.1f` for the integer effective FPS target. It now uses `%d` through the
  package-private `GovernorScreen.formatFpsSummary(...)` helper.

### Tests

* Added `DashboardFormattingTest`. It exercises the real `formatFpsSummary` helper with integer
  targets (120 and 90) and decimal frame-time values. The existing dashboard safety tests are
  unchanged.
* 95 JUnit tests, 0 failures, 0 skipped across 12 test classes.

### Release

* Version bumped to 0.2.3. The release workflow default tag is `v0.2.3` and it no longer uses
  `--clobber`, so the v0.2.2 release asset cannot be overwritten.
* Android runtime behavior is still unverified on physical devices.

## 0.2.2 — reliability hardening

### Fixed

* `WorkloadController` now checks the actual current Minecraft option against the last value the
  governor applied, before changing or restoring it. This fixes level 1 → 2 → 3 → 4 escalation and
  level 4 → 3 → 2 → 1 → 0 recovery, which could skip updates when the desired value differed from
  the previous applied value. New targets always come from the original baseline, so reductions do
  not accumulate. Manual player changes release governor ownership and are never overwritten.
* Thermal headroom history now keeps monotonic timestamps, expires stale samples after 30 seconds,
  and is cleared when headroom is missing, the provider fails or reopens, or monitoring is disabled
  and re-enabled. Status-only monitoring keeps working, but its trend is `UNKNOWN` until three fresh
  headroom samples arrive. An old `WORSENING` trend can no longer add pressure.
* Valid thermal pressure can now influence governor decisions while the frame-time monitor is still
  in its 10-sample warm-up. Frame pressure stays zero until enough reliable frame samples exist.
* HUD position validation now falls back to `TOP_LEFT` for unknown values; HUD defaults and saved
  preferences are covered by tests.

### Licensing and documentation

* The project is licensed under the MIT License. See `LICENSE`.
* Version bumped to 0.2.2 and published as a GitHub Release.

### Tests

* 93 JUnit tests, 0 failures, 0 skipped. New tests cover sequential workload escalation/recovery,
  manual-change protection, category toggles, fresh/stale headroom trends, status-only and provider
  failure history clearing, thermal warm-up decisions, and HUD config defaults/migration.
* Android runtime behavior is still unverified on real devices.

## 0.2.1 — reliability and effective FPS target

### Fixed

* Dashboard no longer adds Restore and Emergency Stop buttons while rendering; they are created once in
  `init()`, so repeated frames cannot append duplicate widgets.
* Android `ATHERMAL_STATUS_ERROR` (-1) and unknown status values are reported as unavailable telemetry
  instead of `NONE`. The governor never treats a failed query as a healthy/cool device.
* Android NDK provider keeps thermal status monitoring when the headroom symbol is missing and reports
  status-only mode instead of disabling all thermal telemetry. Optional headroom failures no longer
  drop valid status readings.
* Disabling monitoring applies immediately, stops thermal polling, resets governor decisions and safely
  restores governor-applied Minecraft settings (manual player changes are kept). Re-enabling monitoring
  restarts polling immediately.
* Switching an individual workload toggle off restores only that category, using the same
  manual-change protection.
* Thermal provider failures now retry opening with bounded exponential backoff; retry state resets after
  a successful reading, and read failures reopen the provider.
* Shutdown prevents rescheduling and never frees native provider resources while a native call may
  still be running. Shutdown is idempotent.
* Governor can escalate workload level 3 to 4 while staying in `HIGH_PRESSURE`, while still respecting
  condition persistence, dwell time and cooldown. Recovery still steps down gradually.
* Android detection now also checks Android framework class availability, so launchers that report
  `os.name = Linux` are still detected without loading Android classes on desktop JVMs.

### Improved

* Effective FPS target accounts for the player's original configured frame-rate cap and VSync/display
  refresh rate where reliably available. The governor's own reduced cap is not used as the next target,
  preventing feedback loops. The effective target is shown in the Dashboard and diagnostics.
* `frameTimeReduceFactor` is now part of the frame-pressure curve, and spike threshold, minimum
  stability and minimum state duration are exposed in the Governor tab.
* `diagnosticLogging` now emits rate-limited diagnostics (at most once every five seconds).
* Dashboard shows thermal sample age, status-only telemetry, effective target and the Minecraft settings
  currently modified.
* Native bridge rejects calls after `close()`; tests cover pointer, int, float and cleanup behavior.

### Tests

* 72 JUnit tests, 0 failures, 0 skipped. Includes dashboard lifecycle bytecode guard, Android status error
  handling, monitor retry/reopen/shutdown, selective restoration, manual-change protection, level 3 to 4
  escalation, effective FPS target and configuration JSON migration.
* Android runtime behavior is still unverified on hardware; Linux tests cannot prove NDK behavior on a
  Galaxy S23 or other Android launcher.

## 0.2.0 — adaptive governor

### Added

* Adaptive decision engine (`GovernorEngine`) that combines Android thermal pressure (status,
  current headroom, 10 s forecast, trend) with client-loop frame-time pressure (average interval,
  1% low, spikes, stability) and produces one of five states: NORMAL, WATCH, REDUCE, HIGH_PRESSURE,
  RECOVERY.
* Real workload control (`WorkloadController`) with four progressive levels, applied to
  `particles`, `entityDistanceScaling`, `viewDistance` and `maxFps`, with per-category toggles and
  hard bounds (minimum render distance, maximum reduction, minimum frame-rate limit).
* Baseline capture and safe restoration: a value is only restored when it still equals the value
  the governor applied, so manual changes are never overwritten.
* Hysteresis, minimum condition time, state dwell time, change cooldown, single-spike rejection and
  gradual one-level-per-step recovery.
* Settings screen with Dashboard, Governor, Monitoring, HUD and About tabs, opened from the title
  screen, the vanilla video settings screen, VulkanMod's video settings screen and Mod Menu.
* Optional HUD drawn with `DrawContext` (works with the vanilla renderer and with VulkanMod).
* Emergency stop button that disables governance and restores the player's settings.
* JUnit 5 test suite: frame statistics, ring buffer, 1% lows, decision transitions, hysteresis,
  recovery, workload bounds and configuration validation.
* GitHub Actions workflow that builds the JAR, prints its contents and uploads it as an artifact.

### Changed

* Frame timing now uses `MinecraftClient.render`, which is renderer independent, instead of a
  tick-based hook, and separates long pauses from frame intervals.
* Thermal polling is clamped to Android's once-per-second guidance and runs on a single daemon
  thread with a clean shutdown.
* Android values are documented as normalised headroom, not temperature or utilisation; `NaN` is
  treated as unavailable.

### Fixed (compared to the monitoring-only 0.1.0 design)

* Thermal status enum now uses exactly the seven Android values.
* Provider failures (missing libffi, missing `libandroid.so`, missing symbols) are reported in the
  GUI and the HUD instead of silently producing zeroes.
* Native manager and call interfaces are released on shutdown.
* No disk writes in the frame path, no allocation while sampling, bounded buffers.

### Unverified

* Running inside Minecraft, VulkanMod, Mod Menu and Android on real hardware.
