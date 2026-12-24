# KA2 Companion App & `op10` Integration Master Plan

**Date:** 2026-12-24  
**Firmware Target:** `bizzkoot/bukapilot` — `op10_pre_release_2`  
**App Target:** `kommuai-app` (Kotlin + Jetpack Compose + Material 3)  
**Vehicle Baseline:** Perodua Alza 2022–26 (DNGA) — headless KA2

> **Explicitly Out of Scope (Will NOT Integrate):**
> - **Sentry Mode** (conflicts with KA2's 12.2 V offroad shutdown / 12 V battery protection policy).
> - **Model Manager** (high storage, validation, and maintenance overhead on KA2).

---

## Execution Order Overview

```mermaid
flowchart LR
  P1["Phase 1: op10 App-Only<br/>(eventHistory, personality, FeaturesPackage, navControl)"] --> P2["Phase 2: op10 Firmware+App<br/>(LongitudinalPersonality, Cruise, DM, Audio, Debug)"]
  P1 --> P3["Phase 3: App UX & Safety<br/>(Settings Search, Profiles, OSM Speed Limit, SteerLimit Tuning)"]
  P2 --> P4["Phase 4: In-App UI Replay<br/>(MP4 + Telemetry Overlay)"]
  P3 --> P5["Phase 5: Android Auto<br/>(StarPort-lite CarAppService)"]
  P2 --> P6["Phase 6: Curve Speed Controller<br/>(Opt-In Firmware + App)"]
```

---

## Phase 1 — `op10` Ready-Now Integrations (App-Only, Zero Firmware Deploy)

### What We're Adding
Already emitted by `op10_pre_release_2:openpilot/selfdrive/appbridged/appbridged.py`:
- **`eventHistory`** (`CHANNEL_VISUALISATION`): recent `NO_ENTRY`, `SOFT_DISABLE`, `IMMEDIATE_DISABLE` events (`title`, `alertStatus`, `lastSeenAt`) → collapsible card/bottom sheet on Drive HUD / Device screen.
- **`personality`** (`CHANNEL_VISUALISATION`): live `Relaxed` / `Standard` / `Aggressive` badge in `DriveHudScreen`.
- **`alertSize`** (`CHANNEL_VISUALISATION`): drive alert banner emphasis (full/mid/small).
- **`h`** (`CHANNEL_VISUALISATION`): camera mount height (`extrinsicsCalibration.height[0]`) in Device Status.
- **`navControl`** (`CHANNEL_SETTINGS`): collapsible live diagnostics strip (`steerTorqueCmd`/`Applied`/`Delta`, `steeringAngleCmdDeg`/`AppliedDeg`/`DeltaDeg`, `accelCmdMps2`/`TargetMps2`, `longControlState`, `shouldStop`, overrides).
- **`lastNavPosition`** (`CHANNEL_SETTINGS`): KA2's own `gpsLocation` fix/accuracy/bearing alongside phone GPS.
- **`FeaturesPackage`** (`lks-tactile`, `ignore-dm`, `stock-acc`): toggle chips in `DeviceSettingsScreen` via existing `saveConfig`.
- **`tncAccepted`**: one-tap Terms/Training accept action in System section.
- **`navRouteSelect` / `Ack`** (optional sub-step): in-place route switch without full stop re-push.

### Exact Files
- `ble/Ka2Repository.kt`: add data classes (`Ka2EventHistoryItem`, `Ka2NavControl`, `Ka2GpsPosition`), parse new keys from `handleVisualisationMessage` / `handleSettingsMessage`, add `acceptTerms()` helper.
- `ui/DriveHudScreen.kt`: `personality` badge, `alertSize`-aware alert box, quick access button for `eventHistory` sheet.
- `ui/DeviceSettingsScreen.kt`: `FeaturesPackage` chip group, camera height `h` readout, `lastNavPosition` line, collapsible `navControl` debug strip, `tncAccepted` button.

### Pros
- **Zero firmware risk** — uses fields already streamed by `op10_pre_release_2`.
- Instant diagnostic value (`eventHistory` + `navControl` make DNGA tuning and engagement troubleshooting dramatically faster).
- Clean backwards compatibility: all fields optional/nullable so older firmware degrades gracefully.

### Cons
- `personality` is **read-only** in Phase 1 (changing it requires Phase 2's `appbridged.py` param exposure).
- `navControl` only emits when a route is active and `instruction.valid == true` in `appbridged._nav_control_snapshot()`.

### Gotchas & Mitigations
- **`FeaturesPackage` string formatting:** `openpilot/common/features.py` expects `", "` delimiter (`FEATURE_DELIMITER = ', '`) and lowercased valid tokens only. Always join with `", "` and trim; never send unknown feature strings.
- **BLE frame bloat / recomposition churn:** `eventHistory` repeats on every visualisation frame. Deduplicate / only update state when `eventHistory` content changes so Compose doesn't recompose the HUD at frame rate.
- **`navControl` is NOT emitted offroad/without nav:** gate the debug strip with a clear `"Active during navigation"` hint instead of showing stale zeros.
- **Older firmware compatibility:** guard every new field with null checks / capability flags (same pattern as `supportsDrivePathOffset`).

### Verification
- Unit test `FeaturesPackage` serialization & `eventHistory` parsing.
- Connect to KA2 on `op10_pre_release_2`: confirm `personality` badge, `h` readout, `FeaturesPackage` persistence across reconnect, and `eventHistory` populating after a `NO_ENTRY` event.

---

## Phase 2 — `op10` Firmware + App Settings Expansion

### What We're Adding
Expose existing `openpilot/common/params_keys.h` parameters in `send_settings_message()` (`saveToggle` / `saveConfig` already accept arbitrary keys):
- **`LongitudinalPersonality`** (`INT`, `PERSISTENT`): selectable `Relaxed` / `Standard` / `Aggressive` control.
- **`InitialCruiseSpeedKph`** (`INT`, `PERSISTENT`, default `40`): initial cruise set speed stepper.
- **`DisengageOnAccelerator`** (`BOOL`, `PERSISTENT`, default `0`).
- **`AlwaysOnDM`** / **`AlwaysOnDMLock`** (`BOOL`, `PERSISTENT`).
- **`RecordAudio`** (`BOOL`, `PERSISTENT`).
- **`ShowDebugInfo`** (`BOOL`, `PERSISTENT`).
- **`NavigationEnabled`** (`BOOL`, `PERSISTENT`, default `0`).

### Exact Files
- Firmware (`kommuai-op10` / `op10_pre_release_2`): `openpilot/selfdrive/appbridged/appbridged.py` — add keys to `bool_keys` / `int_keys` (or `string_keys`) in `send_settings_message()`, validate ranges in `saveConfig` for `LongitudinalPersonality` (`0..2`) and `InitialCruiseSpeedKph` (e.g. `20..130`).
- App (`kommuai-app`): `ble/Ka2Repository.kt` (parse + capability flags), `ui/DeviceSettingsScreen.kt` (controls + tooltips), `ui/BackupRestoreSection.kt` (include new persistent keys in JSON backup/restore).

### Pros
- Small, surgical firmware diff (tens of lines in `appbridged.py` — no planner/control changes).
- Immediately unlocks the most useful day-to-day op10 toggles directly from the phone.
- Reuses existing `saveToggle` / `saveConfig` BLE protocol and capability-gating pattern.

### Cons
- Requires one firmware build/deploy via the app updater (or SSH sync + process restart).
- Adds settings density to `DeviceSettingsScreen` (mitigated by Phase 3 Settings Search).

### Gotchas & Mitigations
- **Type mismatch on `LongitudinalPersonality` & `InitialCruiseSpeedKph`:** `safe_put_all` expects strings for `params.put` or proper conversion; validate `int` vs `str` in `appbridged.py` so passing `"2"` vs `2` never raises or corrupts the param.
- **`AlwaysOnDMLock`:** may be a lock flag rather than a user-facing toggle — expose it as read-only status unless explicitly verified in op10 DM code.
- **`saveToggle` writes `params` directly:** verify whether `openpilot` daemons hot-reload each param or require offroad/restart, and note that in each setting's `ⓘ` tooltip.
- **No-op on older firmware:** capability-gate every new row using `m.containsKey(...)` (same pattern as `supportsCornerLookahead`).

### Verification
- `python3 -m py_compile appbridged.py` on firmware.
- Toggle each setting on-device offroad, reconnect app, confirm persisted value matches `cat /data/params/d/<Key>`.
- Verify Backup/Restore round-trips all new keys cleanly.

---

## Phase 3 — App-Only UX & Safety Features (StarPilot *Galaxy*-Inspired)

### 3A. Settings Search Bar + Drive Profile Presets
- **What:**
  - Instant keyword filter bar at the top of `DeviceSettingsScreen` (filters titles, descriptions, and technical tooltips; auto-expands matching collapsible sections).
  - **Drive Profile Presets** (e.g. *City Comfort*, *Highway*, *Tune Test*, plus *Save Current* custom slot) stored locally in `SharedPreferences` / JSON. Applying a preset sends only the supported keys (`LongitudinalPersonality`, `DrivePathOffset`, `CornerLookahead`, `DngaSteerDeltaUp`, `InitialCruiseSpeedKph`, `QuietMode`, etc.) with a confirmation summary.
- **Exact Files:** `ui/DeviceSettingsScreen.kt`, new `data/DriveProfileStore.kt` (optional, or inside `ui/BackupRestoreSection.kt`).
- **Pros:** 100% app-only; makes the growing op10 settings list fast to use; easy A/B switching while tuning `CornerLookahead`/`DngaSteerDeltaUp`.
- **Cons:** Profiles are phone-local unless exported via JSON backup.
- **Gotchas:**
  - **Offroad vs onroad safety:** Warn or skip keys that aren't safe to change mid-drive; never silently flip `SshEnabled` or `NavigationEnabled` from a driving preset.
  - **Capability drift:** Skip any key the connected KA2 firmware doesn't advertise (`supports*`).
  - **Compose state:** Keep search filtering derived (`remember(query, dev)`) and don't collapse/lose unsaved text inputs when clearing the search query.

### 3B. OSM Speed Limit Badge (Display-Only)
- **What:**
  - Display a circular Malaysian-style speed limit sign (`60` / `80` / `90` / `110`) on `NavigationScreen` and `DriveHudScreen` sourced from OpenStreetMap `maxspeed` tags.
  - Optional subtle amber highlight when `vEgoKph > speedLimit + 5`.
- **Exact Files:** `nav/MalaysiaOsmClient.kt` (parse/cache `maxspeed` along route or via lightweight Overpass query along route corridor — strictly non-blocking background fetch), `nav/NavCoordinator.kt` (expose `currentSpeedLimitKph: Int?`), `ui/NavigationScreen.kt`, `ui/DriveHudScreen.kt`.
- **Pros:** Zero firmware change; very practical on Malaysian expressways and federal roads; strictly advisory (never alters KA2 speed on its own).
- **Cons:** OSM `maxspeed` coverage in Malaysia is **incomplete** in smaller towns and residential roads.
- **Gotchas:**
  - **Overpass rate limits & latency:** Earlier Overpass calls timed out in `PROGRESS.md`. Make the fetch **strictly asynchronous, cached per route segment**, with a short timeout (e.g. 4 s) and graceful hide when missing — **never block route building or navigation start**.
  - **Stale speed limits:** Only show the badge while actively matched onto the road segment with a known `maxspeed`; clear it on gaps > ~500 m rather than showing an outdated `110` on a city exit ramp.
  - **Units / strings:** Parse `"60"`, `"60 km/h"`, `"MY:national"`, etc.; ignore invalid/non-numeric tags safely.

### 3C. Configurable `SteerLimitAlert` Threshold
- **What:**
  - Let the user pick `Conservative` (`1.2 m/s²`), `Standard` (`1.5 m/s²` — current log-tuned default), or `Relaxed` (`1.9 m/s²`) for the sharp-corner warning in `SteerLimitAlert.kt` (persisted in `kommu_nav` prefs).
- **Exact Files:** `nav/SteerLimitAlert.kt`, `nav/NavCoordinator.kt`, `ui/NavigationScreen.kt` (Navigation Options dialog).
- **Pros:** Tiny diff; reduces false-positive annoyance for drivers on familiar bends or makes warnings earlier for wet weather.
- **Cons:** Too relaxed could warn too late on DNGA EPS torque-saturated corners.
- **Gotchas:** Keep the high-speed `2.4 m/s²` ceiling hard-capped so users can't disable the safety warning on fast sweepers; update `SteerLimitAlertTest.kt` to cover each preset.

### Verification (Phase 3)
- Unit tests for `maxspeed` parser, preset capability filtering, and `SteerLimitAlert` presets.
- Emulator/phone test: search filters expand matching cards, clearing restores layout; Navigation starts instantly even with airplane/offline Overpass.

---

## Phase 4 — In-App UI Replay Over Dashcam Clips

### What We're Adding
StarPilot's *On-Device UI Replay* adapted for headless KA2: play back a downloaded dashcam MP4 inside the app with a synchronized HUD overlay (speed, engagement status dot/border, steering/lane state when logged, and optional mini-map trace).

### Exact Files
- `logs/DriveLogStore.kt`: check/align timestamp metadata between downloaded MP4 segments and `DriveLogEntry` points.
- `app/build.gradle.kts`: add `androidx.media3:media3-exoplayer` + `media3-ui` (offline-capable local MP4 playback).
- New `ui/VideoReplayScreen.kt` (or modal inside `LogsScreen.kt` / video browser): `PlayerView` + Compose Canvas HUD overlay driven by `player.currentPosition`.
- Optional tiny firmware enhancement (`openpilot/selfdrive/appbridged/drive_log_summary.py`): include `t` (relative ms), `v` (speed kph), and `steer` in `driveLogResp` points so KA2-only drives (even when the phone wasn't connected) get rich overlays.

### Pros
- Gives headless KA2 owners full visual drive review without needing a computer or web app.
- Great debugging tool for reviewing cornering, braking, and disengagement clips alongside `eventHistory`.
- Reuses our existing `CHANNEL_VIDEO` MP4 download & `driveLogResp` pipeline.

### Cons
- Adds `media3` dependency (~1–2 MB APK size increase).
- Local phone storage can fill up if users keep many downloaded MP4 segments.

### Gotchas & Mitigations
- **Audio/video vs telemetry clock sync:** KA2 segments are ~60 s clips starting at `segment * 60s` relative to drive start, whereas phone GPS logs have phone wall-clock timestamps. Anchor replay sync explicitly to **segment start time** (`segmentStartMs`), and provide a small manual `±1 s` nudge slider when using phone-recorded logs.
- **Memory & lifecycle:** Release `ExoPlayer` strictly in `DisposableEffect(onDispose)` and pause on background so tab switches don't leak decoders or crash on emulator.
- **Missing telemetry:** If a clip has no matching `DriveLogEntry`, play the MP4 cleanly with a subtle `"No telemetry synced — tap Sync KA2 Log"` pill instead of showing wrong numbers.
- **Backwards-compatible `driveLogResp`:** Don't break the existing `[lat, lon, engaged]` array format — add optional trailing fields or a separate parallel array.

### Verification
- Play back a downloaded MP4 on device with a synced `DriveLogEntry`: confirm scrub bar updates overlay smoothly, rotation/tab switch releases player cleanly, and missing-telemetry clips still play normally.

---

## Phase 5 — StarPort-lite Android Auto Projection (`CarAppService`)

### What We're Adding
Bring navigation and live KA2 status onto the car's infotainment screen (like StarPilot's **StarPort**):
- Navigation template (`NavigationTemplate` / `RoutingInfo` / `TravelEstimate`) showing next maneuver, distance, ETA, and lane strip.
- Compact KA2 status indicator (`Connected` / `Engaged` / `Standby`, active `personality`, speed limit badge).
- Quick action strip: `Skip Stop`, `End Route`, `Mute/Unmute TTS`.

### Exact Files
- `app/build.gradle.kts`: add `androidx.car.app:app`.
- `app/src/main/AndroidManifest.xml`: declare `CarAppService`, `com.google.android.gms.car.application` metadata, and `androidx.car.app.category.NAVIGATION`.
- New `res/xml/automotive_app_desc.xml`.
- New `auto/KommuCarAppService.kt`, `auto/KommuCarSession.kt`, `auto/KommuNavScreen.kt` — thin UI adapter consuming the existing `NavCoordinator.uiState` and `Ka2Repository.deviceState`/`driveState` singletons.

### Pros
- **100% app-only** — zero firmware changes.
- Keeps the driver's eyes on the head unit rather than a phone mount.
- Reuses `NavCoordinator`, `Ka2Repository`, `MalaysiaOsmClient`, and `SteerLimitAlert` without duplicating navigation logic.

### Cons
- **Strict Google Play / Android Auto template rules:** You cannot draw arbitrary Compose HUDs (no free-form 3D road canvas on standard Navigation template unless using `SurfaceCallback` + custom renderer).
- Cannot install/test on real Android Auto easily without **Developer Mode** enabled in Android Auto (or Google's Desktop Head Unit, DHU).

### Gotchas & Mitigations
- **DHU testing vs real car:** Use Google's **Desktop Head Unit (DHU)** for bench testing; real-car Android Auto sideloaded builds require enabling *"Unknown sources"* in Android Auto Developer Settings.
- **No Compose inside `CarAppService`:** Android Auto screens use `androidx.car.app.model.*` templates with strict rate-limiting (refresh throttled — don't push updates at 60 fps). Throttle `invalidate()` calls to ~1 Hz or on meaningful step/state change.
- **App lifecycle split:** The head unit can launch `KommuCarAppService` while `MainActivity` is closed. `Ka2Repository` and `NavCoordinator` must live in the `Application` singleton (not Activity scope) so BLE + GPS keep running cleanly.
- **Driver distraction compliance:** Keep actions limited to `Skip Stop`, `End Route`, `Mute`, and a read-only KA2 status chip — no settings editing or typing keyboards while moving.

### Verification
- Build & run against Android Auto **Desktop Head Unit (DHU)** with simulated navigation: verify turn updates, ETA countdown, KA2 status badge, and `Mute`/`End Route` actions with zero rate-limit exceptions.

---

## Phase 6 — Curve Speed Controller (CSC) [Firmware + App]

### What We're Adding
Opt-in, safety-gated automatic slowdown before sharp curves — building directly on our real Perodua Alza DNGA qlog findings (`PROGRESS.md` Sessions 22–24: EPS torque saturates at `STEER_MAX = 255` around 44–53 km/h when `latAccel > 1.5–2.4 m/s²`).

### Recommended Architecture (Two-Stage, Safe by Design)
1. **Source of curvature:**
   - **Primary (on-device, works even with no phone):** `modelV2` planned path curvature ahead inside `openpilot/selfdrive/controls/lib/longitudinal_planner.py` (using a short look-ahead window, smoothed/median-filtered to reject single-frame noise).
   - **Optional future enhancement (when phone nav active):** route-geometry curvature hint from `SteerLimitAlert.kt` for tight blind junctions *before* the camera sees them. *(Keep Phase 6 v1 strictly vision-only on KA2 so BLE latency/loss can never cause surprise braking!)*
2. **Firmware params (`op10_pre_release_2`):**
   - `CurveSpeedControllerEnabled` (`PERSISTENT`, `BOOL`, default **`0` / OFF**).
   - `CurveSpeedMaxLatAccel` (`PERSISTENT`, `STRING` / `FLOAT`, default `1.8`, clamped `1.2..2.5` m/s²).
   - Exposed in `appbridged.py` with capability flag `supportsCurveSpeedController`.
3. **Speed cap math:**
   - For peak upcoming curvature `κ` (above `MIN_CURVATURE`, e.g. `0.005` ≈ R ≤ 200 m):
     $$v_{\text{curve}} = \sqrt{\frac{a_{\text{lat,max}}}{\kappa}}$$
   - Apply a gentle **max deceleration limit** (e.g. `-1.5 m/s²` comfortable braking, never panic brake) and a **minimum floor speed** (e.g. `25 km/h` / `7.0 m/s` so it never creeps to zero on a roundabout/parking lot).
   - Take `min(v_cruise, v_curve)` inside the longitudinal planner target **only** when engaged and enabled.
4. **App UI (`kommuai-app`):**
   - Toggle + 3-step lateral accel preset (`Conservative 1.4` / `Balanced 1.8` / `Dynamic 2.2 m/s²`) in `DeviceSettingsScreen`.
   - Drive HUD pill when CSC is actively capping speed (`CSC → 38 km/h`).

### Exact Files
- Firmware (`op10_pre_release_2`):
  - `openpilot/common/params_keys.h` (register 2 new keys)
  - `openpilot/selfdrive/controls/lib/longitudinal_planner.py` (apply smoothed curvature cap with gentle decel ramp & floor)
  - `openpilot/selfdrive/appbridged/appbridged.py` (expose params + optional live `cscSpeedMps` cue on `CHANNEL_VISUALISATION`)
- App (`kommuai-app`):
  - `ble/Ka2Repository.kt` (parse + `supportsCurveSpeedController`)
  - `ui/DeviceSettingsScreen.kt` (toggle + sensitivity selector + clear `ⓘ` safety tooltip)
  - `ui/DriveHudScreen.kt` (active `CSC` speed badge)

### Pros
- **Directly addresses our #1 real-world DNGA driving issue** (wide corner exits from torque saturation at 44–53 km/h).
- Works **offline on KA2** without needing phone BLE or OSM maps.
- Opt-in (`default = OFF`), gently ramped, and always yields instantly to driver gas/brake override.

### Cons
- **Longitudinal safety surface:** Any modification to `longitudinal_planner.py` affects acceleration/braking and requires careful unit testing + conservative road testing.
- Vision-only curvature can be **late on blind crests/90° urban turns** (where `SteerLimitAlert` on the phone still gives earlier warning).

### Gotchas & Mitigations
- **Phantom braking / false curvature spikes:** Single-frame model wiggle or lane-change desire can spike curvature. **Must** low-pass filter curvature, require a brief persistence window (e.g. ≥ 0.3 s), and **suppress CSC during active lane-change desires** (`desire != none`) and blinker-on turns.
- **No-op on stock ACC cars:** Only affects cars running openpilot longitudinal control (`openpilotLongitudinalControl == true`). Note that in the UI tooltip and detect/warn if `stock-acc` is enabled in `FeaturesPackage`.
- **Hard braking into curves:** Never step-drop `v_target`; always ramp deceleration softly (`≤ 1.5 m/s²`) and release smoothly on curve exit so the car doesn't surge.
- **Minimum speed floor:** Never let CSC command below ~`25 km/h` (prevents unexpected stops at roundabouts/hairpins).
- **Driver override:** Pressing accelerator immediately overrides slowdown (standard openpilot behavior — verify explicitly during testing).
- **Rollback safety:** Keep the entire block behind `CurveSpeedControllerEnabled` (default `0`) so flipping the toggle OFF instantly restores exact stock op10 longitudinal planning with no reboot.

### Verification
- Offline Python unit tests feeding synthetic straight, gentle highway sweep, sharp R=65 m bend (from 2026-12-22 log), lane-change spike, and noisy 1-frame spike.
- Verify output target speed, decel limit, floor speed, blinker suppression, and `enabled=False` byte-for-byte parity with stock op10.
- Controlled off-peak road test on the same known corner from `PROGRESS.md` Session 23, comparing new qlog torque saturation duration against the prior 1.8–4.0 s baseline.

---

## Summary Comparison Matrix

| Phase | Feature | Firmware Change? | Risk | Impact |
|---|---|---|---|---|
| **1** | `op10` Ready-Now (`eventHistory`, `personality`, `FeaturesPackage`, `navControl`, etc.) | No | Very Low | High |
| **2** | `op10` Extra Params (`LongitudinalPersonality`, Cruise, DM, Audio, Debug) | Tiny (`appbridged.py`) | Low | High |
| **3** | Settings Search, Drive Profiles, OSM Speed Limit Badge, `SteerLimitAlert` Tuning | No | Low | High |
| **4** | In-App UI Replay Over Dashcam Clips | Optional (`drive_log_summary.py`) | Low | Medium–High |
| **5** | StarPort-lite Android Auto (`CarAppService`) | No | Low–Medium (AA testing) | High |
| **6** | Curve Speed Controller (CSC) | Yes (`longitudinal_planner.py`) | Medium (safety-gated) | Very High |
