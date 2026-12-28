# Changelog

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
