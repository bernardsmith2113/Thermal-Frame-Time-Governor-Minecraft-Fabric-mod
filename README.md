# Thermal & Frame-Time Governor

A client-side Fabric mod for Minecraft **1.21.11** that manages client workload from two signals
at the same time:

* **Android thermal telemetry** — thermal status, current headroom, 10 second forecast and trend.
* **Minecraft client-loop frame time** — average interval, 1% low, spikes and stability.

The goal is sustainable performance, not the highest short-term FPS. When the device shows thermal
pressure, the governor can lower selected Minecraft settings before frame times collapse. When
frame pacing degrades while the device is thermally healthy, it treats that as a performance
problem and does not claim overheating. When conditions improve, it restores settings step by step.

This is not a VSync toggle and not only an FPS cap. A frame-rate ceiling is one of four workload
controls and is used only at the stronger reduction levels.

Current release: **v0.2.3**. It fixes a dashboard crash in v0.2.2 where an integer FPS target was
formatted with a floating-point specifier.

## Requirements

| Component | Version |
| --- | --- |
| Minecraft | 1.21.11 (Java Edition) |
| Mod loader | Fabric Loader 0.17.3 or newer |
| Fabric API | Any 1.21.11 build (declared as `*`; built against 0.141.7+1.21.11) |
| Java runtime | 21 or newer |
| Build JVM | JDK 25 with Gradle 9.9.4 (what CI uses; compiled bytecode targets Java 21) |

Optional integrations:

* **Mod Menu** — adds the settings screen to Mod Menu. Compiled against Mod Menu 17.0.1; declared
  as an open version recommendation.
* **VulkanMod** — the mod has no compile-time dependency on VulkanMod. Settings screen and HUD use
  only Minecraft GUI APIs (`DrawContext`). VulkanMod detection is done by class name at runtime.
  No specific VulkanMod version is pinned or required by the mod metadata.

The mod metadata (`fabric.mod.json`) requires `fabricloader >=0.17.3`, `minecraft ~1.21.11`,
`java >=21` and `fabric-api *`. It is a client-only mod.

## Installation

1. Install Minecraft Java Edition 1.21.11 with Fabric Loader 0.17.3 or newer.
2. Put a Fabric API build for Minecraft 1.21.11 in the `mods` folder.
3. Put `thermal-frame-governor-0.2.3.jar` in the same `mods` folder.
4. Start the game. On first start the mod creates `config/thermal-frame-governor.json`.
5. Optional: install Mod Menu to open the settings screen from the mod list.

Nothing else is needed. The mod is standalone: it does not replace the launcher, needs no root and
needs no server installation. Players without Mod Menu can open the settings from the **Thermal**
button on the title screen or the **Thermal Gov** button on the video settings screen.

## Android thermal monitoring

Thermal data comes from the public Android NDK thermal API in `libandroid.so`:

* `AThermal_acquireManager`, `AThermal_releaseManager`
* `AThermal_getCurrentThermalStatus`
* `AThermal_getThermalHeadroom` (optional)

The functions have no JNI bindings, so the mod calls them through LWJGL's libffi bindings.

### Native requirements

For Android thermal telemetry to work, the process that runs Minecraft must provide:

* the LWJGL **libffi** native library, and
* a loadable **`libandroid.so`** with the thermal symbols above.

The launcher environment decides whether these are available. The mod uses no root access, no
private Android framework calls and no sysfs reads.

### Behaviour

* Android status values are used exactly as Android defines them: `NONE`, `LIGHT`, `MODERATE`,
  `SEVERE`, `CRITICAL`, `EMERGENCY`, `SHUTDOWN`.
* `ATHERMAL_STATUS_ERROR` (-1) and unknown status values are treated as unavailable telemetry,
  never as `NONE` (healthy).
* Thermal headroom is the normalised Android value where `1.0` is the severe throttling threshold.
  It is not a temperature, not GPU execution time and not usage. `NaN` means "not available yet".
* The forecast uses Android's 10 second headroom horizon. It is combined with, not trusted over,
  the current headroom.
* Polling runs on one low-priority daemon thread at 1 sample per second or slower.
* Thermal status needs Android 11 (API 30). Headroom needs Android 12 (API 31). If the headroom
  symbol is missing or a headroom call fails, status monitoring continues in status-only mode.
* If opening or reading the provider fails, the monitor retries with bounded exponential backoff
  (capped at 60 seconds). Retry state resets after a successful reading.
* Headroom history uses monotonic timestamps and only samples no older than 30 seconds. Missing
  headroom, provider failures, provider reopening and monitoring disable/re-enable clear the
  history. The trend stays `UNKNOWN` until three fresh headroom samples exist.
* Android detection checks system properties, `ANDROID_ROOT` and the presence of Android framework
  classes. Class checks do not initialise or load Android classes on desktop JVMs.

### Fallback behaviour

Thermal telemetry is optional. If the platform is not Android, libffi is missing, `libandroid.so`
cannot be loaded, the required symbols are missing or reads fail, the mod reports the problem and
continues in **frame-time-only mode**:

* The Dashboard shows `Thermal telemetry unavailable: frame-time-only mode` and the reason.
* The HUD shows `Thermal unavailable`.
* The About tab shows the detected platform, provider and mode.
* No fake thermal values are produced. The governor still works from frame-time statistics.

## Frame-time analysis

Frame intervals are sampled at the head of `MinecraftClient.render`, which is called once per
frame and is independent of the renderer. `System.nanoTime()` is used. The sample buffer is a
bounded ring buffer: it does not grow and does not allocate while intervals are recorded.
Statistics are recomputed every 250 ms, not every frame.

The measured interval includes waits on the frame-rate limit and on VSync. It is not GPU execution
time and not display presentation time.

Reported values: current FPS, last interval, average interval, worst interval, standard deviation,
stability percent, spike count, 1% low (slowest one percent of intervals) and pauses. Intervals
above 1.5 seconds are counted as pauses and excluded from the statistics.

## Adaptive decision engine

Both signals are mapped to a pressure value between 0 and 1:

* **Thermal pressure** — status severity, current headroom against `watchHeadroom`, 10 second
  forecast against `forecastWatchHeadroom`, plus the trend direction.
* **Frame pressure** — average interval and 1% low against the effective frame-time target, plus
  spike count and stability. `frameTimeWatchFactor`, `frameTimeReduceFactor` and
  `frameTimeHighFactor` are separate points on the pressure curve.

The larger pressure wins. When both pressures are above 0.3, a 0.1 bonus is applied. This lets
the governor react to thermal pressure before FPS drops, and to frame-pacing problems without
inventing a thermal cause.

States: `NORMAL`, `WATCH`, `REDUCE`, `HIGH_PRESSURE`, `RECOVERY`.

The engine waits for at least 10 frame samples before using frame pressure. Valid thermal pressure
can still drive decisions during that warm-up.

### Stability rules

* A condition must hold for `minConditionMillis` (default 2500 ms) before a state change.
* A state must be held for `minStateMillis` (default 4000 ms).
* Level increases respect `cooldownMillis` (default 12000 ms).
* Improvements go through `RECOVERY`, which steps the level down by one per `recoveryStepMillis`
  (default 15000 ms), and only then returns to `NORMAL`.
* Workload level can escalate while the state stays `HIGH_PRESSURE` under continued pressure.

### Effective FPS target

Measured frame intervals include the player's FPS cap and VSync waits. The governor therefore
computes an effective target from:

* the governor's configured `targetFps`;
* the player's original configured frame-rate limit, captured before the governor changes it;
* the current VSync state and the window refresh rate when it is reliably reported.

The effective target is the lowest applicable limit. If the display refresh rate is unknown,
VSync is noted but no refresh number is guessed. The governor's own reduced cap is not used as the
target, so lowering the cap cannot feed back into the frame statistics and hide its own slowdown.
The Dashboard shows the effective target and its source.

## Workload controls

The governor can independently manage four client options. Each category has its own enable
toggle. Levels are progressive and reversible:

| Level | Particles | Entity distance | Render distance | Frame-rate limit |
| --- | --- | --- | --- | --- |
| 0 | player's value | player's value | player's value | player's value |
| 1 | decreased | min(player, 0.75) | -1 | unchanged |
| 2 | minimal | min(player, 0.50) | -2 | unchanged |
| 3 | minimal | min(player, 0.50) | -4 | 75% of `targetFps`, at least `minFpsCap` |
| 4 | minimal | min(player, 0.50) | -`maxRenderDistanceReduction` | 60% of `targetFps`, at least `minFpsCap` |

Details that match the source:

* Values are never made heavier than the player's baseline. Particles use the heavier of the
  player's setting and the target. Entity distance uses the lower value.
* Render distance never goes below `minRenderDistance` or above 32. The reduction at every level
  is also capped by `maxRenderDistanceReduction` (default 8).
* The frame-rate limit is only changed at levels 3 and 4. It is clamped to at least `minFpsCap`
  (default 30), at most 260, and never raised above the player's value. A baseline of 0 or 260 is
  treated as unlimited.
* A reduction level of 4 is selected in `HIGH_PRESSURE` when combined pressure is at least 0.9 or
  the Android thermal status is `SEVERE` or worse.
* Render-distance changes make Minecraft rebuild chunks. The hysteresis and cooldowns exist to
  reduce flapping.

### Player settings protection

* The baseline of `particles`, `entityDistanceScaling`, `viewDistance` and `maxFps` is recorded
  before the first change.
* The governor restores a value only if it still equals the value the governor applied. A manual
  player change releases governor ownership and is not overwritten.
* Disabling governance, disabling monitoring, switching an individual workload toggle off, using
  **Restore my settings** / **Restore my Minecraft settings now**, using **Emergency stop**, closing
  the screen with a changed toggle, or stopping the client restores affected baseline values.
* On exit, the options file is written once after restoration.
* Monitoring-only mode keeps monitoring active and restores any governor-applied settings.

## Dashboard and HUD

One settings screen serves every entry point. It is opened from:

1. the **Thermal** button on the title screen;
2. the **Thermal Gov** button on the vanilla video settings screen (class-name detection);
3. a button on screens whose class name matches VulkanMod's `VOptionScreen` or contains
   `VulkanMod` (detected by class name, no hard dependency);
4. Mod Menu, when installed.

Tabs: **Dashboard**, **Governor**, **Monitoring**, **HUD**, **About**. Rows are 20 pixels tall for
touch input. All text and HUD values are drawn with Minecraft's GUI API (`DrawContext`); the mod
does not issue direct OpenGL calls.

### Dashboard

The Dashboard shows:

* FPS, last interval, average interval and effective target FPS;
* 1% low in milliseconds and FPS, worst interval and spike count;
* stability percent, standard deviation and sample count;
* thermal status, trend, sample age, headroom and 10 second forecast, or the unavailable message
  and reason;
* provider name;
* effective target summary and its source;
* governor state, reduction level and monitoring-only marker;
* thermal pressure, frame pressure, reason text;
* last action and the Minecraft settings currently applied.

The Dashboard has **Restore my settings** and **Emergency stop** buttons. The Governor tab also has
**Restore my Minecraft settings now** and **Emergency stop (disable + restore)**. Emergency stop
disables automatic governance and restores settings; monitoring keeps running.

### HUD

The optional HUD is a small corner overlay. A new installation enables it at `TOP_LEFT` with scale
`1.0`. The HUD tab can:

* enable or disable the HUD;
* move it between `TOP_LEFT`, `TOP_RIGHT`, `BOTTOM_RIGHT` and `BOTTOM_LEFT`;
* set scale from 0.5 to 2.5;
* toggle each line: FPS (with 1% low), frame interval, thermal status, headroom (with trend),
  10 second forecast and governor state/level.

Hiding the HUD does not stop monitoring or governance. Saved HUD preferences persist across
restarts. Older config files without HUD fields receive the defaults (`hudEnabled = true`,
`hudPosition = TOP_LEFT`, all lines on), which is covered by tests.

## Configuration

The config file is `config/thermal-frame-governor.json` under the Minecraft game directory. The GUI
writes it after each change and when the screen closes; the client also writes it on shutdown.
Every field is clamped on load, so a hand-edited file cannot set values outside supported ranges,
and existing values remain valid after upgrades.

Defaults:

| Area | Setting | Default |
| --- | --- | --- |
| Monitoring | `monitorEnabled` | `true` |
| Monitoring | `thermalPollingIntervalMillis` | `1000` (range 1000–10000) |
| Monitoring | `frameHistoryFrames` | `240` (range 30–600) |
| Monitoring | `diagnosticLogging` | `false` (logs at most once every 5 s) |
| Governor | `governorEnabled` / `monitoringOnly` | `true` / `false` |
| Governor | `targetFps` | `90` (range 20–360) |
| Governor | `aggressiveness` | `1` (0 Gentle, 1 Balanced, 2 Assertive) |
| Governor | `watchHeadroom` / `forecastWatchHeadroom` | `0.75` / `0.85` |
| Governor | `frameTimeWatchFactor` / `frameTimeReduceFactor` / `frameTimeHighFactor` | `1.12` / `1.30` / `1.55` |
| Governor | `spikeCountThreshold` / `minStabilityPercent` | `6` / `65.0` |
| Governor | `minConditionMillis` / `minStateMillis` | `2500` / `4000` |
| Governor | `cooldownMillis` / `recoveryStepMillis` | `12000` / `15000` |
| Workload | `controlParticles`, `controlEntityDistance`, `controlRenderDistance`, `controlFpsCap` | all `true` |
| Workload | `minRenderDistance` / `maxRenderDistanceReduction` / `minFpsCap` | `6` / `8` / `30` |
| HUD | `hudEnabled`, `hudPosition`, `hudScale` | `true`, `TOP_LEFT`, `1.0` |
| HUD | all `hudShow*` toggles | `true` |

The Dashboard, Governor, Monitoring and HUD tabs expose these settings. The About tab shows the
mod version, Minecraft target, detected platform, provider and current mode.

## Building

The compiled JAR targets Java 21 (class file version 65) and needs Java 21 or newer at runtime.
JDK 25 is only the build JVM used by CI; it still compiles to Java 21 bytecode.

The repository does not currently include a Gradle wrapper script (`gradlew`). Use a Gradle 9.9.4
installation with JDK 25, as CI does:

```bash
gradle build
```

Run tests with:

```bash
gradle test
```

The remapped production JAR is written to `build/libs/thermal-frame-governor-0.2.3.jar`. The GitHub
Actions build workflow runs `gradle build` on every push, shows the JAR contents and uploads it as
the `thermal-frame-governor-jar` artifact. The manual `Publish release asset` workflow builds the
same JAR and uploads it to an existing release tag.

## Verified and unverified

Last checked against the v0.2.3 source tree at commit `f33293d`.

**Verified by build and automated tests in this repository:**

* The project builds against Minecraft 1.21.11 with Yarn `1.21.11+build.6`, Fabric Loader 0.20.1
  (compile dependency; metadata minimum is 0.17.3) and Fabric API `0.141.7+1.21.11`.
* Mixins (`MinecraftClientMixin`, `ScreenManagerMixin`, `InGameHudMixin`) and the access widener
  are present and apply during remapping.
* The JAR contains remapped classes, `fabric.mod.json` with version `0.2.3`, license `MIT`, and the
  bundled license file.
* **95 JUnit 5 tests pass, 0 failures, 0 skipped** across 12 test classes: frame statistics, ring
  buffer behaviour, 1% lows, decision transitions, hysteresis, escalation and recovery, sequential
  workload escalation/recovery, manual-change safety, fresh-only thermal trends, configuration
  validation and JSON migration, monitor retry/shutdown, native libffi call behavior, HUD
  defaults/migration, dashboard lifecycle safety and dashboard FPS summary formatting. The
  formatting regression test checks the exact dashboard line for integer targets 120 and 90,
  including decimal frame-time values.
* The Android NDK symbol names, argument types and return types used by `AndroidThermalProvider`
  and `LibFfiBridge` match the NDK thermal API as written in the source.

**Not tested on physical Android hardware:**

* Running on a real Android device through any launcher.
* Whether a launcher provides LWJGL libffi and whether `libandroid.so` is loadable with the
  required thermal symbols in that process.
* Real Android thermal status, headroom and forecast values, and the status-only fallback path on
  an Android device.
* Touch interaction on a phone.

**Not verified at runtime in this environment:**

* Full gameplay inside Minecraft (no game instance was available during verification).
* VulkanMod runtime behavior and its video settings screen. Detection is by class name; the mod
  does not pin a VulkanMod version.
* Mod Menu runtime integration. It is compiled against Mod Menu 17.0.1 as `compileOnly`.

Runtime behavior on a specific device, launcher or mod combination can differ from the unit-test
results. No performance increase, thermal protection or compatibility guarantee is claimed.

## Licensing

MIT License. See [`LICENSE`](LICENSE).

You may use, copy, modify, merge, publish, distribute, sublicense and sell copies of the software
under the standard MIT terms, including keeping the copyright and permission notice with copies.

## Limits

* The mod cannot prevent Android thermal throttling and does not promise any FPS number.
* The 10 second forecast is whatever Android provides at that moment. The mod does not predict
  throttling on its own.
* It changes only client-side options. Server load, chunk generation spikes and mod-side
  inefficiency are outside its control.
* Thermal headroom values are not comparable between devices. Thresholds are configurable for that
  reason.

## Links

* Source code and releases: https://github.com/bernardsmith2113/Thermal-Frame-Time-Governor-Minecraft-Fabric-mod
* Issue reporting: https://github.com/bernardsmith2113/Thermal-Frame-Time-Governor-Minecraft-Fabric-mod/issues
* v0.2.3 release: https://github.com/bernardsmith2113/Thermal-Frame-Time-Governor-Minecraft-Fabric-mod/releases/tag/v0.2.3
