# openpilot 1.0 (`op10_pre_release_2`) Companion App Integration Review

**Date:** 2026-12-24  
**Firmware Baseline:** `bizzkoot/bukapilot` — branch `op10_pre_release_2` (`openpilot/selfdrive/appbridged/appbridged.py`, `openpilot/common/params_keys.h`, `openpilot/common/features.py`)  
**App Baseline:** `kommuai-app` (`main` @ `6d8d41c`)

This document reviews what `op10_pre_release_2` already exposes (or defines in `params_keys.h`) that `kommuai-app` can integrate.

---

## 1. Ready Now (Already Streamed by op10 `appbridged.py`, No Firmware Change)

These fields and message handlers already exist on `op10_pre_release_2` today. Integrating them requires **app-only** changes.

| Field / Handler | Channel / Source | Proposed App Integration |
|---|---|---|
| **`personality`** | `CHANNEL_VISUALISATION` (`selfdriveState`) | Display the active driving personality badge (`Relaxed` / `Standard` / `Aggressive`) in the Drive HUD. |
| **`eventHistory`** | `CHANNEL_VISUALISATION` (`NO_ENTRY`, `SOFT_DISABLE`, `IMMEDIATE_DISABLE`) | Recent alerts/disengagement history drawer or card (`title`, `alertStatus`, `lastSeenAt`) for diagnosing why KA2 refused to engage or dropped out. |
| **`alertSize`** | `CHANNEL_VISUALISATION` (`selfdriveState`) | Drive HUD alert banner sizing/prominence (full / mid / small). |
| **`h`** | `CHANNEL_VISUALISATION` (`extrinsicsCalibration.height[0]`) | Camera mount height readout in Device Status / Calibration card. |
| **`navControl`** | `CHANNEL_SETTINGS` (`_nav_control_snapshot`) | Collapsible live telemetry strip: `steerTorqueCmd`/`Applied`/`Delta`, `steeringAngleCmdDeg`/`AppliedDeg`/`DeltaDeg`, `accelCmdMps2`/`TargetMps2`/`CommandDeltaMps2`, `speedTargetMps`, `shouldStop`, `longitudinalPlanSource`, `longControlState`, pedal/steering overrides. Useful for tuning `DngaSteerDeltaUp` and `CornerLookahead`. |
| **`lastNavPosition`** | `CHANNEL_SETTINGS` (`gpsLocation`) | Show KA2's own GPS fix, accuracy, and bearing alongside phone GPS to confirm device-GPS fallback readiness. |
| **`FeaturesPackage`** (`lks-tactile`, `ignore-dm`, `stock-acc`) | Already parsed in `Ka2DeviceState.featuresPackage`, writable via `saveConfig` | Toggle chips in Device Settings. |
| **`navRouteSelect` / `navRouteSelectStart` / `navRouteSelectPart`** + **`navRouteSelectAck`** | `CHANNEL_SETTINGS` | In-place route switching with acknowledgement instead of forcing a full stop re-push and new request cycle. |
| **`tncAccepted`** | `CHANNEL_SETTINGS` | One-tap Terms/Training accept action (helpful after fresh installs). |
| **`rerouteNeeded`**, **`navClearReason`**, **`navDestination`** | `CHANNEL_SETTINGS` | Improved nav state synchronization and clearer stop/cancel reasons. |

---

## 2. High-Value Easy Wins (Small `appbridged.py` Addition + App UI)

These keys already exist in `openpilot/common/params_keys.h` on `op10_pre_release_2`, but `send_settings_message()` does not currently publish them over BLE (`saveToggle` / `saveConfig` already accept arbitrary keys):

| Param Key | Type / Default | Purpose |
|---|---|---|
| **`LongitudinalPersonality`** | `PERSISTENT`, `INT` (`STANDARD`) | Allow changing driving personality from the app (currently only the live state is sent in `CHANNEL_VISUALISATION`). |
| **`InitialCruiseSpeedKph`** | `PERSISTENT`, `INT` (`40`) | Configure initial cruise set speed. |
| **`DisengageOnAccelerator`** | `PERSISTENT`, `BOOL` (`0`) | Toggle whether pressing the accelerator disengages engagement. |
| **`AlwaysOnDM` / `AlwaysOnDMLock`** | `PERSISTENT`, `BOOL` | Expose Driver Monitoring always-on status/toggle. |
| **`RecordAudio`** | `PERSISTENT`, `BOOL` | Toggle microphone recording with dashcam clips. |
| **`ShowDebugInfo`** | `PERSISTENT`, `BOOL` | Toggle on-device debug overlay. |
| **`NavigationEnabled`** | `PERSISTENT`, `BOOL` (`0`) | Expose master navigation enable toggle. |
| **`LateralManeuverMode`** | `CLEAR_ON_MANAGER_START \| CLEAR_ON_OFFROAD_TRANSITION`, `BOOL` | Optional dev/debug toggle. |
| **`DisableDriverCameraIR`** | `CLEAR_ON_MANAGER_START \| CLEAR_ON_ONROAD_TRANSITION`, `BOOL` | Optional dev/debug toggle. |
| **`ChestnutActive` / `ChestnutLoading` / `Offroad_Chestnut*`** | Various | Only relevant if external Chestnut hardware is attached later. |

---

## 3. Already Handled / Changed in op10

- **`ConditionalExperimentalMode`**, **`CemModelStop`**, **`CemLowSpeed`**: removed/superseded by openpilot 1.0 Autospeed (`appbridged.py` drops incoming legacy keys, and `kommuai-app` commit `6d8d41c` hides them when omitted).
- **`DrivePathOffset`**, **`CornerLookahead`**, **`DngaSteerDeltaUp`**, **Parked Update Mode**, **`UpdaterOriginRepo`**: already integrated with capability detection in `kommuai-app`.

---

## 4. Recommended First Batch (App-Only, Zero Firmware Deploy)

1. **`eventHistory`** viewer (recent `NO_ENTRY` / disable reasons)
2. **`personality`** badge on Drive HUD
3. **`FeaturesPackage`** chips (`lks-tactile`, `ignore-dm`, `stock-acc`) in Device Settings
4. **`navControl`** collapsible live debug strip (steer torque/angle delta & accel delta)
