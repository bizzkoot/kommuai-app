# Changelog

All notable changes to **Kommu Companion (`kommuai-app`)** are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and this project uses [Semantic Versioning](https://semver.org/spec/v2.0.0.html). Each version section is written to double directly as the GitHub Release notes.

## [Unreleased]

### Added
- **KA2 alert & OSM speed-limit toggles:** Device Settings rows for `GreenLightAlert`, `LeadDepartingAlert`, `SharpCurveAlert`, `StopSignStopsEnabled` and `SpeedLimitControllerEnabled` plus a speed-limit offset chip row (-5 / 0 / +5 / +10), each with a `ⓘ` guide, hidden unless the connected firmware advertises the key; written via `saveConfig` (KA2 fork JSON store) and listed in the backup key summary.
- **Lane Centering Assist (LCA) toggle:** `LaneCenteringAssist` switch (default OFF, hidden when the firmware doesn't advertise it) with a full technical/before/after guide, included in `ka2_lat_tune` backup/restore.
- **Lateral Curvature Source toggle (`UseActionHeadCurvature`):** experimental switch that picks action-head curvature over plan-derived curvature for the lateral controller, live-applied via `saveConfig`.
- **Per-mode lateral profile recall:** toggling `UseActionHeadCurvature` saves `CornerLookahead`, `DngaSteerDeltaUp`, `HighwaySmoothingLevel` and `LateralController` under the mode being left and restores that mode's profile (or safe defaults) on return, sent in one `saveConfig` call.
- **Per-controller lateral profile recall:** toggling `LateralController` saves `DngaSteerDeltaUp` and `HighwaySmoothingLevel` under the controller being left and restores its saved ramp rate and smoothing on return.
- **ExperimentalMode toggle** shown when the connected firmware advertises `ExperimentalMode` in the settings snapshot.
- **Tooltips for the remaining Device Settings controls:** `ⓘ` guides now cover **Drive Profile Presets**, `HighwaySmoothingLevel` (highway weave smoothing), `LongJerkPct` / `LongFollowTimeS` (longitudinal feel), `LateralController` (pid vs torque, DNGA-only, needs restart), the navigation location source (phone vs KA2 GPS), **Remote Support** and **Clear Car Error Codes (DTC)**; the System & Maintenance guide now also lists Reboot, and the settings search matches these controls by name.
- **Test tab shows lateral learner telemetry:** device snapshot now also lists the active lateral controller state, angle error, saturation / `steeringPressed` / authority-limit flags, `torqued` (`ltp_factor` filtered vs raw, friction, offset, cal %), `lagd` (`lat_delay`, status, valid blocks) and `paramsd` (`steerRatio`, `stiffnessFactor`, `angleOffsetDeg`), plus a warning when `torqued` is pinned at the sanity-band edge (1.225 floor / 2.275 ceiling for the [1.75, 1.75, 0.12] seed). The current `ka2_lat_tune` values (`controller`, smoothing, jerk, follow, lookahead, deltaUp) and a ≥ 64 kph highway-gate indicator are shown live, and the tune line is included in the copied report.
- **Test tab checklist refreshed for the pending road validations:** `LateralController` torque A/B, `torqued` pin check, `lagd` fill, `steeringPressed` driver-only, `HighwaySmoothingLevel` A/B, `LongJerkPct`/`LongFollowTimeS` A/B, standstill gate (no creep), stop-sign braking ramp and the `HOLD_WARNING` echo — replacing the finished split-RKNN/RSS/drops build checklist.
- **Test tab verification telemetry + per-build checklist:** the device snapshot now also shows the model file (split vs single), `modeld` RSS in MB, dropped frames / drop %, and MADS state; a new **Verify this build** card lists the pending on-road checks (split backend, RSS, drops, lateral, MADS, DNGA/panda, LED, audio, camerad) with PASS/FAIL + note, persisted per firmware build and included in the copied/shared report.
- **Guided Self-Test tab:** a new **Test** bottom-nav tab walks the physical test sheet inside the app — live device snapshot (firmware, panda faults/safety mode, model backend + SHA-256), timed pedal watch for `controls_allowed` auto-verdict, MADS on/off test buttons, live speed-limit/cap watch, model backend check, stop-analysis runner, and a 6-item regression checklist, ending in a **Copy report** / **Share** block in the exact "what to send back" format. Results persist and degrade cleanly on firmware without diagnostics.
- **MADS toggle ("Keep Steering While Braking"):** Device Settings switch for `MadsEnabled` (default OFF, hidden on older firmware) that keeps lateral steering active while braking and resumes longitudinal on release, with a tooltip explaining it never steers without ACC.
- **Drive HUD speed limit + applied cap:** the HUD centre block shows the OSM posted `LIMIT` and the active `CAP` (green while capping) — ceiling-only, your set speed and the cluster stay unchanged.
- **Drive HUD MADS braking chip:** a `MADS · steering kept` badge appears while braking with MADS on and openpilot engaged.
- **Own-car icon toggle in Drive:** a car button in the Drive header hides/shows the ego car on the road view (saved in app prefs); hiding it enlarges the Lane Hug arc by 30% so it covers more of the canvas width.
- **Wider steering tune options in Device Settings:** `Corner Lookahead` gains a `+0.30s` preset and `DNGA Steering Ramp Rate` gains a `6 Max` (300/s) preset, each with updated tooltips.
- **KA2 onboarding state & Accept Terms/Training confirmation:** Device Settings now shows whether KA2's Terms & Training are accepted (from the firmware settings stream) and asks for confirmation with a plain-English explanation before marking them done, with a "sent" note until KA2 confirms.
- **BLE auto-reconnect on Bluetooth toggle + history banner:** turning Bluetooth on (or launching with it off and enabling it later) auto-connects to the saved KA2, falling back to a BLE scan when the direct connect stalls; pressing **Scan KA2** auto-connects when the saved KA2 appears. The BLE card shows a "Last connected KA2" banner with a one-tap Connect.
- **Clear Car Error Codes (DTC):** parked-only Device Settings button (with confirmation) that asks KA2 to broadcast the DNGA DTC clear frame; disabled with a hint when ignition is off or the car is moving, and surfaces KA2 errors.
- **Drive HUD Lane Hug overlay:** curved lane-hug control arc with live steering-demand indicator (±0.05 m `DrivePathOffset` nudges, tap center to reset, live-applied by KA2 modeld 1.0).
- **Device Settings tooltips:** added `ⓘ` / long-press detail guides for Phase 2 toggles (`DisengageOnAccelerator`, `AlwaysOnDM`, `RecordAudio`, `ShowDebugInfo`, `NavigationEnabled`), `FeaturesPackage`, `LongitudinalPersonality`, `InitialCruiseSpeedKph`, `CornerLookahead`, `DngaSteerDeltaUp`, and `CurveSpeedMaxLatAccel`.

### Fixed
- **Drive HUD straight lane lines on bends:** lane lines with model probability below 0.15 are now hidden instead of drawn at a minimum 12% alpha, so the lane-line head's near-straight fallback on sharp/low-marking turns no longer contradicts the cornering blue path.
- **Drive HUD lead vehicle missing on openpilot 1.0 firmware:** KA2 now reads `radarState.leadOne/leadTwo` from the renamed `present` field (`status` on older firmware), so cars in front appear again.
- **`UseActionHeadCurvature` switch state persists:** the toggle is stored in `kommu_nav` preferences (included in app backups), defaulting to off (plan-derived curvature), recalled on open and overwritten by the KA2 settings echo once received.
- **Curve Speed Controller (CSC) toggle now saves:** boolean KA2 settings are sent via `saveToggle` so they write as real BOOL params instead of failing with a string-to-INT/BOOL type mismatch.

### Changed
- **Longitudinal feel controls labelled in plain English:** the two unlabelled button rows are now **Acceleration smoothness** (how gently it speeds up and slows down: `100 Stock` / `50 Soft` / `150 Firm` / `200 Max`) and **Gap to the car in front** (bigger = further back: `Auto` / `1.25s` / `1.45s` / `1.75s`), each with its own `ⓘ` guide and layman wording; `Auto` is explained as 1.45 s for Relaxed/Standard and 1.25 s for Aggressive, and the Lateral Controller guide explains pid vs torque without jargon.
- **Parked Update Mode now keeps KA2 awake for debugging:** while the mode is active from the app, KA2 pauses its offroad shutdown (12.2 V low-voltage, 5-min timeout, battery-capacity model) so you can debug parked with the engine off. Bounded by a 30-min TTL, a 2-min app-disconnect timeout, and a hard 11.8 V battery floor; manual shutdown always wins.
- **Test tab now watches the ECO/PWR drive-mode candidates:** the finished T1–T6 guided self-test cards were removed; the tab keeps the device snapshot and adds a live list of 8 candidate CAN bits (`address.byte.bit`, from KA2 `dmCand`) that highlight when they flip — press the car's ECO/NORMAL/POWER button to find the drive-mode signal. The report is now device state + candidate snapshot.
- Hide legacy **Conditional Experimental Mode** controls when the connected firmware does not expose them (e.g. openpilot 1.0 branches with Autospeed).
- **Features Package** flags are now gated by car model (`lks-tactile` and `stock-acc` are Proton-only, `ignore-dm` for all), rendered as filled/outlined buttons, and described in plain English; the DNGA/Perodua warning card is hidden for Proton.
- **Drive HUD** Lane Hug arc and ego car got higher contrast (dark casing stroke, brighter track/steering trail/knob, opaque chevron buttons) so they stay readable over the road view.
- **Drive HUD Lane Hug arc** is thicker (22dp casing, 14dp track, 10dp steering trail, larger center knob) and its apex now sits fully inside the canvas instead of being clipped at the top edge.

## [0.1.0] - 2026-12-23

First public release of **Kommu Companion**, an independent open-source native Android companion app (Kotlin + Jetpack Compose + Material 3) for **KommuAssist 2 (KA2)** running `bukapilot`.

> Credits to the **Kommu** team for their hard work on the KA2 hardware, `bukapilot` firmware, and official Play Store companion app.

### Added
- **BLE Bridge (`ble/`):** Nordic UART Service transport with MTU 512, 240-byte chunking, MessagePack codec, auto-reconnect to the last paired KA2, and support for `CHANNEL_VISUALISATION`, `CHANNEL_SETTINGS`, and `CHANNEL_VIDEO`.
- **Free Malaysia GPS Navigation:** MapLibre + OpenFreeMap (`liberty` Light / `dark` Dark / Esri Satellite), Photon/Nominatim Malaysia search with `Lot PT` address normalization, OSRM multi-route chooser with offline toll summary, junction lane guidance, `navRoadMatch` phone GPS streaming, EN/BM TTS voice guidance, saved Home/Work/Favourite places, multi-stop support, and recent searches.
- **60fps Drive HUD:** Frame-interpolated `modelV2` perspective road canvas with Catmull-Rom smoothing, 2D ego/lead vehicle silhouettes, engagement border, cruise/speed/DM indicators, translucent nav overlay, and sharp-corner steering takeover alerts.
- **Local Drive Logs & Dashcam Streaming:** Automatic local trip recording (phone GPS + live KA2 engagement traces with assisted %), KA2 SD card browser with thumbnails, direct Wi-Fi hotspot MP4 streaming/saving, and optional BLE `qlog` summary sync (`driveLogReq`/`driveLogResp`) on custom forks.
- **Device Settings:** Grouped KA2 driving & navigation toggles with `ⓘ`/long-press tooltips, visual `0.05 m` Drive Path Offset control, GitHub branch updater with Anti-Brick Safety Gate, Wi-Fi/Hotspot/SSH settings, Parked Update Mode, and Reboot/LED guide.
- **Backup & Restore:** Expandable **Backup & Restore** section in Device Settings that exports and imports all local app data (`kommu_ble_prefs`, `kommu_nav`, `kommu_saved_places`, and `drive_logs.json`) as a portable JSON file compatible between debug and release builds (zero storage permissions required).
- **About & Update Checker:** Expandable **About** section in Device Settings showing the app version, overview and Kommu team credits, current-version changelog highlights, links to the app repo and upstream/forked firmware repos, and an in-app **Check for Update** button powered by GitHub Releases.
- **Upstream & Custom-Fork Compatibility:** Automatic capability detection in `CHANNEL_SETTINGS` that keeps core features working on upstream `bukapilot` while greying out custom-fork-only controls (`CemModelStop`, `CemLowSpeed`, `CornerLookahead`, `DngaSteerDeltaUp`) with clear hints.
- **Release Signing Support:** Conditional `keystore.properties` signing configuration in `app/build.gradle.kts` (gitignored so contributors can build cleanly without private keys).

### Notes
- Signed with the project's release keystore (`versionCode = 1`, `versionName = "0.1.0"`).
- Core features work on original/upstream `bukapilot` firmware; DNGA / Perodua Alza fork controls unlock automatically when supported by the connected KA2.
