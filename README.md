# Thermal & Frame-Time Governor

A client-side Fabric mod for Minecraft **1.21.11** that manages the game's workload from two
signals at the same time:

* **Android thermal telemetry** — thermal status, current headroom, 10 second forecast, trend.
* **Minecraft client-loop frame time** — average interval, 1% low, spikes, stability.

The goal is *sustained* performance, not the highest short-term FPS. When the device heads towards
thermal throttling, the governor lowers selected Minecraft settings before frame times collapse. When
frame pacing gets bad while the device is thermally healthy, it treats that as a performance problem
and does not claim overheating. When conditions improve, it restores settings step by step.

This is not a VSync toggle and not an FPS cap with a settings screen. An FPS ceiling is one of four
workload controls and is only used at the stronger levels.

## Requirements

| Component | Version |
| --- | --- |
| Minecraft | 1.21.11 (Java Edition) |
| Mod loader | Fabric Loader 0.17.3 or newer |
| Fabric API | any 1.21.11 build (built against 0.141.7+1.21.11) |
| Java | 21 (runtime and bytecode) |
| Build JVM | JDK 25 (Fabric Loom 1.20.2 needs it) |

Optional: Mod Menu for the config screen entry. VulkanMod 0.6.8+1.21.11 is supported for rendering
and for the video-settings entry button.

Install it like any other Fabric mod: put the JAR in `mods/`. Nothing else is needed. It is a normal
standalone mod, not a client, not a launcher change, and it does not need root.

## Android launcher compatibility

The mod uses only standard Fabric Loader, Minecraft client and Java APIs. There is no
launcher-specific code, no build flavour per launcher, and no detection of a particular phone,
Snapdragon model, Adreno model or launcher. Anything that runs Minecraft Java 1.21.11 with Fabric
can run the mod.

Thermal data is the only part that depends on the environment: the mod calls the public Android NDK
functions inside `libandroid.so` and reaches them through LWJGL's libffi bindings, both of which must
be present in the process that runs the game. If a launcher does not provide them, the mod reports
"Thermal telemetry unavailable" with the reason, and keeps working on frame time alone. The governor
does not depend on the thermal path to function.

Zalith Launcher 2.9.3 is what the author tests with, but it is one test target, not a requirement.
Launcher-specific behaviour is deliberately not implemented.

## What it actually does

### Thermal telemetry

Provider: Android NDK thermal API in `libandroid.so` (`AThermal_acquireManager`,
`AThermal_releaseManager`, `AThermal_getCurrentThermalStatus`, `AThermal_getThermalHeadroom`).
The functions are called without JNI bindings, through LWJGL's libffi bindings.

* Android status values are used exactly as Android defines them: NONE, LIGHT, MODERATE, SEVERE,
  CRITICAL, EMERGENCY, SHUTDOWN. No extra states are invented.
* Android's documented error value `ATHERMAL_STATUS_ERROR` (-1) and any unknown value are treated as
  unavailable telemetry, never as `NONE` (healthy).
* Thermal headroom `1.0` is the severe throttling threshold. It is **not** a temperature, **not**
  GPU time and **not** utilisation. `NaN` means "not available yet".
* The forecast uses the 10 second horizon. Android may return the current value instead of a useful
  forecast at first, so the forecast is combined with, not trusted over, the current headroom.
* Polling runs on one daemon thread at 1 sample per second or slower, as Android asks.
* Status needs Android 11 (API 30); headroom needs Android 12 (API 31). If the headroom symbol is
  missing or fails, status monitoring continues in status-only mode.
* Provider opening is retried with bounded exponential backoff (capped at 60 seconds) after startup
  or read failures; retry state resets after a successful reading.
* Headroom history uses monotonic timestamps and only recent samples (30 seconds maximum). Missing
  headroom, provider failures, provider reopening and monitoring disable/re-enable clear the history.
  Status-only mode reports trend `UNKNOWN` until three fresh headroom samples exist again.
* Platform detection checks system properties, `ANDROID_ROOT`, and Android framework class presence
  (without loading Android classes on desktop).

**If the native path does not work, the mod says so.** Two things can fail: the launcher may not
ship the libffi native library, and `libandroid.so` must be reachable from the running process. Both
are detected, reported in the GUI and the HUD ("Thermal telemetry unavailable"), and the governor
then runs in frame-time-only mode. No fake thermal values are ever produced.

### Frame-time analysis

Measured at the head of `MinecraftClient.render`, which is called once per frame and is independent
of the renderer, so it also works with VulkanMod. `System.nanoTime()` is used, and the buffer is
bounded (ring buffer, no allocation while sampling, statistics only every 250 ms).

Note the honest limitation: this interval **includes waits on the frame-rate limit and on VSync**. It
is not GPU execution time and not display presentation time.

Reported: current FPS, current interval, average interval, worst interval, standard deviation,
stability percent, spike count, 1% low (slowest one percent of intervals), and pauses (intervals above
1.5 s are counted as pauses and left out of the statistics).

### Adaptive decision engine

Both signals are mapped to a pressure value between 0 and 1:

* thermal pressure: status severity, headroom vs `watchHeadroom`, 10 s forecast vs
  `forecastWatchHeadroom`, plus the trend direction;
* frame pressure: average interval and 1% low against the effective frame-time target, plus spikes
  and stability. `frameTimeWatchFactor`, `frameTimeReduceFactor` and `frameTimeHighFactor` are distinct
  points on the pressure curve.

The larger value wins; when both are above 0.3 a 0.1 bonus is added. That is what lets the governor
react to a thermal problem before FPS drops, and to a frame-pacing problem without inventing a
thermal cause.

States: `NORMAL`, `WATCH`, `REDUCE`, `HIGH_PRESSURE`, `RECOVERY`.

### Effective FPS target

Measured frame intervals include the player's FPS cap and VSync waits. The governor therefore
computes an effective target from:

* the governor's manually configured target FPS;
* the player's original configured frame-rate limit, captured before the governor changes it;
* the current VSync state and the window refresh rate when it is reliably reported.

The effective target is the lowest of these applicable limits. If the display refresh rate is
unknown, VSync is noted in the Dashboard but no refresh number is guessed. Because the governor's
own reduced cap is never used as the target, lowering the cap cannot feed back into the frame
statistics and hide its own slowdown. The Dashboard and diagnostics show the effective target and
its source.

### Workload control

Levels are progressive and reversible:

| Level | Particles | Entity distance | Render distance | Frame-rate limit |
| --- | --- | --- | --- | --- |
| 0 | player's value | player's value | player's value | player's value |
| 1 | decreased | min(player, 0.75) | -1 (bounded) | untouched |
| 2 | minimal | min(player, 0.50) | -2 (bounded) | untouched |
| 3 | minimal | min(player, 0.50) | -4 (bounded) | 75% of target FPS, at least `minFpsCap` |
| 4 | minimal | min(player, 0.50) | -`maxRenderDistanceReduction` | 60% of target FPS, at least `minFpsCap` |

Bounds: render distance never goes below `minRenderDistance` or above 32, the frame-rate limit is
never raised above the player's value, and each control category can be switched off.

Render-distance and simulation changes make Minecraft rebuild chunks, which costs frames. The
hysteresis and cooldowns below exist for exactly that reason.

### Player settings safety

* The baseline of `particles`, `entityDistanceScaling`, `viewDistance` and `maxFps` is recorded before
  the first change.
* A value is restored only if it still equals the value the governor applied. If the player changed
  it by hand, it is left alone.
* Turning governance off, disabling monitoring, switching an individual workload toggle off, using
  "Restore my Minecraft settings now", "Emergency stop", or stopping the client restores the affected
  baseline values; the options file is written once on exit.
* Disabling monitoring or the governor resets the decision engine and restores all governor changes,
  so old automatic decisions cannot keep controlling Minecraft settings.

### Hysteresis, cooldowns and recovery

* a condition must hold for `minConditionMillis` (default 2500 ms) before the state changes;
* a state must be held for `minStateMillis` (default 4000 ms);
* level increases respect `cooldownMillis` (default 12000 ms), so settings cannot flap;
* a single short spike cannot move anything, because the condition must persist;
* improvements go through `RECOVERY`, which steps the level down by one per `recoveryStepMillis`
  (default 15000 ms), and only then returns to `NORMAL`.

### GUI and HUD

One settings screen, opened from:

1. a small **Thermal** button on the title screen (the governor's only button there);
2. a **Thermal Gov** button on the vanilla Video Settings screen;
3. the same button on VulkanMod's `VOptionScreen` (detected by class name, no hard dependency);
4. Mod Menu, when installed.

Tabs: Dashboard, Governor, Monitoring, HUD, About. Everything is 20+ px tall for touch. All values
are drawn with the Minecraft GUI API (`DrawContext`), never with OpenGL calls.

The optional HUD is small, corner-placed, and can show FPS, interval, thermal status, headroom,
forecast and the active level. A new installation shows it at `TOP_LEFT` by default. The HUD tab can
disable it, re-enable it, move it to any corner, scale it and toggle each line separately. Hiding the
HUD does not stop monitoring or governance. Saved HUD preferences persist across restarts, and older
config files without HUD fields receive `hudEnabled = true` and `hudPosition = TOP_LEFT`.

### Configuration

`config/thermal-frame-governor.json`, written once per change from the GUI and at exit. All values
are clamped on load, so a hand-edited file cannot break the mod, and existing configuration values
remain valid after upgrades. `diagnosticLogging` writes rate-limited diagnostics (at most once every
five seconds), never per frame. All threshold and workload settings are exposed in the tabs.

## Building

```bash
./gradlew build
```

Or, when only a plain Gradle install is available: `gradle build` with Gradle 9.9.4.

The remapped production JAR appears at `build/libs/thermal-frame-governor-0.2.2.jar`. CI builds it
on every push with Gradle 9.9.4 and uploads it as the `thermal-frame-governor-jar` artifact.

Tests: `./gradlew test` (JUnit 5; frame statistics, buffer behaviour, 1% lows, decision transitions,
hysteresis, escalation and recovery, sequential workload escalation/recovery, manual-change safety,
fresh-only thermal trends, configuration validation, monitor retry/shutdown, native libffi calls,
HUD defaults/migration and dashboard lifecycle).

## Verified and unverified

* Verified: it compiles and builds against Minecraft 1.21.11 with Yarn `1.21.11+build.6`, Fabric
  Loader 0.20.1 and Fabric API 0.141.7; mixins and the access widener apply; 93 unit tests pass; the
  JAR contains remapped classes and the expected metadata.
* Verified: the Android symbol names, argument types and return types match the NDK reference.
* **Not verified:** Android on a real device through any launcher. Whether libffi is present and
  whether `libandroid.so` can be loaded in that process are unknown until tested on hardware.
* **Not verified:** runtime behaviour inside Minecraft (no game instance was available), VulkanMod
  at runtime, Mod Menu, and touch interaction on a phone.

## Licensing

Starting with version **0.2.2**, this project is source-available under the
[PolyForm Noncommercial License 1.0.0](https://polyformproject.org/licenses/noncommercial/1.0.0)
(SPDX identifier: `PolyForm-Noncommercial-1.0.0`). It is **not** OSI-approved open source software.

Under this license you may view and study the source, fork it, modify it, and share and distribute
modified versions for noncommercial purposes. **Commercial use is restricted**: you may not sell the
code, bundle it into a commercial product, or otherwise use it for commercial purposes without a
separate license from the copyright holder. You must keep the license terms and the required notice
with copies of the software. See `LICENSE` and `NOTICE`.

Releases **v0.2.0 and v0.2.1** were published under the MIT License. The MIT license text is kept in
`LICENSE-MIT`, and the permissions already granted for those releases are not withdrawn. The
PolyForm license applies only to versions released under it, starting with 0.2.2.

Before enabling CurseForge creator rewards, advertising, paid distribution or donation-linked
benefits, check that those arrangements fit a noncommercial license. The license permits
noncommercial use; it does not automatically approve monetized distribution. Ask the platform or a
qualified adviser if the revenue arrangement counts as commercial use.

## Limits

* It cannot prevent Android throttling, and it does not promise any FPS number.
* The 10 second forecast is whatever Android provides at that moment; the mod does not predict
  throttling on its own and never claims guaranteed protection.
* It only changes client-side options. Server load, chunk generation spikes and mod-side inefficiency
  are outside its control.
* Thermal headroom is not comparable between devices; the thresholds are configurable for that
  reason.
