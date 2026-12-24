# StarPilot Feature & Companion App Analysis for KA2 (`op10` + `kommuai-app`)

**Date:** 2026-12-24  
**Reference:** StarPilot (`StarPilotHQ/StarPilot`, `wiki.firestar.link`, *Galaxy: StarPilot Companion*, *StarPort*)  
**Target:** Headless KommuAssist 2 (KA2) running `bizzkoot/bukapilot` `op10_pre_release_2` + `kommuai-app` (Android, Kotlin + Jetpack Compose)

> Because KA2 is **headless** (no built-in display), StarPilot's on-device UI features naturally belong in **`kommuai-app`** (or Android Auto) rather than on the KA2 unit itself.

---

## 1. Executive Summary

| Priority | Feature (Inspired by StarPilot) | Scope | Value for KA2 / Perodua Alza |
|---|---|---|---|
| **P1 (High)** | **Curve Speed Controller (CSC)** (map/curvature-based slowdown) | **Firmware + App** | Huge real-world win: directly solves the DNGA EPS torque-saturation wide-corner issue already documented in `PROGRESS.md` (currently advisory-only via `SteerLimitAlert`). |
| **P1 (High)** | **UI Replay over Dashcam Clips** | **App-only** (using existing `CHANNEL_VIDEO` + `driveLogResp`) | Lets us review drives with speed/engagement/steer overlays on phone — great substitute for KA2 having no screen. |
| **P1 (High)** | **Settings Search & Profiles** | **App-only** | As `DeviceSettingsScreen` grows with op10 options, quick search + preset profiles (e.g. *City*, *Highway*, *Tune Test*) keeps UX clean. |
| **P2 (Medium)** | **Always-On Lateral (AOL)** | **Firmware + App** (car-dependent) | Keep steering assist independent of ACC on supported cars; needs careful DNGA safety verification before enabling. |
| **P2 (Medium)** | **Wi-Fi Direct / Local LAN Companion Transport** | **Firmware + App** | Like StarPilot *Galaxy*, allows faster bulk downloads (dashcam, logs, diagnostics) when on the same Wi-Fi without relying solely on BLE MTU/hotspot switching. |
| **P2 (Medium)** | **StarPort-style Android Auto Projection** | **App-only** (Android Auto `CarAppService`) | Projects navigation banner, lane guidance, and KA2 status onto the car head unit instead of relying only on the phone mount. |
| **P2 (Medium)** | **Push Alerts for Key Events** | **App-only** | Notify on parked update complete, `Offroad_*` faults, thermal/low-voltage warnings, or disengagement summaries. |
| **P3 (Later)** | **Speed Limit Controller (SLC)** | **Firmware + App** | Uses OSM `maxspeed` (already accessible via our Malaysia OSM data) to cap/assist cruise speed. Needs careful UX/override design. |
| **P3 (Later)** | **Driving Model Manager** | **Firmware + App** | Select/download alternative driving models; high maintenance and storage/validation overhead on KA2 hardware. |
| **P3 (Later)** | **Sentry Mode (Parked Motion Recording)** | **Firmware + App** | Risky on 12 V battery health (conflicts with KA2's 12.2 V offroad shutdown policy in `AGENTS.md`). Defer unless strictly power-budgeted. |

---

## 2. Detailed Breakdown: StarPilot vs. Our Current Stack

### A. Companion App (*Galaxy: StarPilot Companion*)

| StarPilot *Galaxy* Feature | `kommuai-app` Today | Gap / Opportunity |
|---|---|---|
| **Multi-transport connect** (Wi-Fi, LAN, HTTPS link, Bluetooth) | BLE Nordic UART + Wi-Fi hotspot HTTP only for video downloads | Add optional **local LAN HTTP API** when phone & KA2 share Wi-Fi (faster logs, settings, clip browsing). Keep BLE as the always-available primary link. |
| **Searchable settings & toggles** | Grouped collapsible cards (`DeviceSettingsScreen`) | Add a **search bar** at the top of Device Settings + **driving profile presets** that batch-apply settings (`LongitudinalPersonality`, `DrivePathOffset`, `CornerLookahead`, `DngaSteerDeltaUp`). |
| **Live monitoring, alerts & diagnostics** | Live Drive HUD + status card | Integrate op10's **`eventHistory`**, **`navControl`** (steer torque/angle delta, accel delta), and **`alertSize`** (see [OP10_COMPANION_REVIEW.md](OP10_COMPANION_REVIEW.md)). |
| **Dashcam & media manager** | `CHANNEL_VIDEO` clip list, thumbnails, hotspot MP4 download, `driveLogResp` map trace | Add **in-app playback with telemetry overlay** (StarPilot's *On-Device UI Replay* equivalent for headless KA2). |
| **Phone GPS sharing** | Already built (`NavForegroundService` → `navRoadMatch` + device-GPS fallback on KA2) | Already ahead of or equal to basic GPS sharing; expose KA2's `lastNavPosition` side-by-side to verify fallback readiness. |
| **Model manager** | Not present | Low priority until KA2 `op10` model swapping workflow is validated and storage-safe. |
| **Push notifications** | Foreground nav notification only | Add local notification alerts for update completion/failure, `Offroad_*` errors, and post-drive engagement summary. |

### B. Android Auto (*StarPort*)

StarPilot's **StarPort** brings the driving display, navigation, music controls, and connection status onto an Android Auto head unit.

- **What works cleanly for us:** `kommuai-app` already has the full Malaysia OSM navigation engine, maneuver sign renderer, lane guidance, and live KA2 telemetry.
- **How to build it:** Add an Android Auto `CarAppService` (`androidx.car.app:app`) with:
  1. Navigation template (turn banner + distance + ETA + lane guidance).
  2. Status strip (KA2 BLE connected, Engaged/Standby, active `personality`, speed).
  3. Quick action buttons (Skip Stop / End Route / Mute TTS).
- **No firmware changes required** — 100% app-side.

### C. Driving & Control Features (Firmware + App)

1. **Curve Speed Controller (CSC) — Highest Firmware Impact**
   - StarPilot slows the car down dynamically approaching curves using curvature/map data.
   - Our `kommuai-app` **already computes route curvature** in `nav/SteerLimitAlert.kt` (tuned from real Perodua Alza qlog analysis where DNGA EPS saturated at `STEER_MAX = 255` around 44–53 km/h).
   - **Next step:**
     - *Phase 1 (app-only, low risk):* refine `SteerLimitAlert` with configurable sensitivity / target lateral accel in settings.
     - *Phase 2 (firmware + app):* expose a safe, opt-in **KA2 Curve Speed Limit** param (e.g. `CurveSpeedControllerEnabled`, `CurveSpeedMaxLatAccel`) inside op10 longitudinal planning using vision/model curvature or nav route curvature. Always yield immediately to driver gas/brake override.

2. **Hybrid / Lane Centering 2.0**
   - StarPilot blends lane-line tracking with the model path when markings fade.
   - Note: op10 already improves end-to-end model path planning; before porting any lane-centering tweak, validate op10 stock lateral behavior on Malaysian roads first.

3. **Always-On Lateral (AOL)**
   - Keeps steering assist available independently of ACC.
   - **Caution:** Requires confirming DNGA/Perodua Alza EPS safety behavior and LKAS state machine; keep strictly behind a dedicated opt-in toggle and verify offroad/bench first.

4. **Speed Limit Controller (SLC)**
   - Our Malaysia OSM pipeline can fetch `maxspeed` tags (or map-match them) to display a **speed limit badge** on Navigation & Drive HUD first (*Phase 1: display-only, app-only*).
   - *Phase 2:* optionally feed advisory speed limits to KA2 longitudinal control.

5. **Vision Stop Sign Detection / Enhanced Stops**
   - Openpilot 1.0's Autospeed/e2e model already handles stopping behavior differently from op09 CEM. Evaluate op10's real-world stop performance before adding extra custom heuristics.

6. **Sentry Mode**
   - StarPilot supports parked motion recording.
   - **Not recommended on KA2 right now:** KA2 runs on the car's 12 V battery with a tuned **12.2 V cutoff and 5-minute offroad shutdown** specifically to protect battery health.

---

## 3. Recommended Roadmap (Combined `op10` + StarPilot Ideas)

### Phase 1 — App-Only Quick Wins (No Firmware Change)
1. **`eventHistory`** viewer + **`personality`** badge + **`FeaturesPackage`** chips + collapsible **`navControl`** debug strip (from [OP10_COMPANION_REVIEW.md](OP10_COMPANION_REVIEW.md)).
2. **Settings Search Bar** + **Drive Profile Presets** (batch-save common tuning combinations).
3. **Speed Limit Badge (Display-Only)** from OSM `maxspeed` in Navigation & Drive HUD.
4. **Configurable `SteerLimitAlert` threshold** (soft / standard / conservative).

### Phase 2 — High-Value Firmware + App Additions
1. Expose **`LongitudinalPersonality`**, **`InitialCruiseSpeedKph`**, **`DisengageOnAccelerator`**, **`AlwaysOnDM`**, **`RecordAudio`**, **`ShowDebugInfo`**, **`NavigationEnabled`** in op10 `appbridged.py` + app UI.
2. **In-app Dashcam + Telemetry Replay** (overlay speed, engagement, steer torque/angle from `driveLogResp` / downloaded MP4).
3. **Android Auto (*StarPort*-lite)** via `CarAppService`.

### Phase 3 — Advanced Control Experiments (Safety-Gated)
1. **Opt-in Curve Speed Controller (CSC)** (informed by our Alza DNGA torque-saturation logs).
2. **Optional Local LAN Transport** (auto-use Wi-Fi HTTP when phone & KA2 share a network).
3. **Always-On Lateral (AOL)** feasibility check for Perodua Alza DNGA.
