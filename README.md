<div align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png" alt="Kommu Companion Icon" width="112" height="112" />
  <h1>Kommu Companion (<code>kommuai-app</code>)</h1>
  <p>Independent open-source Android companion app (<strong>Kotlin + Jetpack Compose + Material 3</strong>) for <strong>KommuAssist 2 (KA2)</strong> running <code>bukapilot</code>.</p>
</div>

> **Credits & Acknowledgements:** Huge thanks to the **Kommu** team for their hard work building the KommuAssist 2 hardware, `bukapilot` firmware, and the official KommuAI companion app on the Google Play Store. This project is an independent, community-built alternative — not an official Kommu product.

---

## App Preview

<div align="center">
  <table>
    <tr>
      <th align="center">Navigation (MapLibre)</th>
      <th align="center">Drive HUD (Live)</th>
      <th align="center">Logs &amp; Dashcam</th>
      <th align="center">Device Settings</th>
      <th align="center">OTA Update &amp; Reconnect</th>
    </tr>
    <tr>
      <td align="center"><img src="docs/assets/navigation.gif" alt="Navigation MapLibre" width="160" /></td>
      <td align="center"><img src="docs/assets/drive-hud.gif" alt="Drive HUD" width="160" /></td>
      <td align="center"><img src="docs/assets/logs-dashcam.gif" alt="Logs and Dashcam" width="160" /></td>
      <td align="center"><img src="docs/assets/device-settings.gif" alt="Device Settings" width="160" /></td>
      <td align="center"><img src="docs/assets/ota-update.gif" alt="OTA Update and Reconnect" width="160" /></td>
    </tr>
  </table>
  <sub><em>Note: Dongle IDs, GPS coordinates, map labels, and navigation street names are blurred for privacy.</em></sub>
</div>

---

## Official Play Store App vs. Kommu Companion

| Area | Official KommuAI App (Play Store) | Kommu Companion (`kommuai-app`) |
| --- | --- | --- |
| **Account / Cloud** | Uses Kommu account & cloud backend (`kapi`) for device sync and drive logs. | **Local-first & offline-friendly** — talks directly to KA2 over BLE & local Wi-Fi hotspot (no cloud login required). |
| **Drive Logs** | Fetches uploaded `qlog`/`rlog` summaries from Kommu’s cloud servers. | Records trips locally using phone GPS + live KA2 BLE telemetry; optionally syncs KA2 `qlog` summaries directly over BLE on custom forks. |
| **Navigation** | Official built-in navigation service. | **Free Malaysia GPS navigation** powered by OpenStreetMap (MapLibre + OpenFreeMap + Photon/Nominatim + OSRM) with EN/BM voice guidance. |
| **Drive HUD** | Official companion view. | 60fps interpolated `modelV2` road canvas with live lanes, path, lead cars, and translucent nav cues. |
| **Custom Firmware Extras** | Targets official upstream firmware only. | Auto-detects optional custom-fork settings and greys out unsupported ones with hints. |

---

## Firmware Compatibility (Upstream & Custom Forks)

* **Upstream firmware:** [`kommuai/bukapilot`](https://github.com/kommuai/bukapilot) — Core features (BLE connection & auto-reconnect, live Drive HUD, standard toggles & settings, free Malaysia OSM navigation, local phone-GPS trip logging, and SD card dashcam streaming) work out of the box with no firmware changes.
* **Custom forked firmware (DNGA / Perodua Alza):** [`bizzkoot/bukapilot`](https://github.com/bizzkoot/bukapilot) — Extra controls (`CornerLookahead`, `DngaSteerDeltaUp`, `MadsEnabled`, `HighwaySmoothingLevel`, `LongJerkPct` / `LongFollowTimeS`, `LateralController`, `UseActionHeadCurvature`, `LaneCenteringAssist`, the driver-alert toggles `GreenLightAlert` / `LeadDepartingAlert` / `SharpCurveAlert`, the OSM speed-limit controller + offset, the parked-only DTC clear, the Test tab diagnostics and local BLE `driveLogReq` summary sync) are gated automatically by checking which keys your KA2 sends over `CHANNEL_SETTINGS`. Controls the connected firmware does not advertise are hidden (capability-gated rows show a *"Custom fork only (DNGA / Perodua Alza)"* hint) instead of failing or breaking.
* **Built to be forked:** If you maintain your own `bukapilot` fork, you can use this app as-is or fork this repository and add your own capability flags in `Ka2Repository.kt` (`Ka2DeviceState`) and `DeviceSettingsScreen.kt`.

---

## Features

### 1. BLE Bridge (`ble/`)
- **Nordic UART Service (`6E400001-B5A3-F393-E0A9-E50E24DCCA9E`)** with MTU 512, 240-byte chunking (`BleChunker.kt`), and MessagePack serialization (`MsgPackCodec.kt`).
- Auto-saves last paired KA2 MAC address (`last_ka2_address`) and auto-reconnects on startup or unexpected disconnect.
- Supports `CHANNEL_VISUALISATION (0x01)`, `CHANNEL_SETTINGS (0x02)`, and `CHANNEL_VIDEO (0x03)` with `devMode = true` and `latestAck` flow control.

### 2. Free Malaysia GPS Navigation (`nav/`, `NavigationScreen.kt`)
- **MapLibre + OpenFreeMap** vector tiles (`liberty` Light, `dark` Dark, and Esri Satellite).
- **Malaysia-Focused Search**: Photon + Nominatim (`countrycodes=my`) with Malaysian `Lot PT` address normalization.
- **OSRM Routing → KA2 Adapter**: Fetches driving routes (`&alternatives=true`, junction lane guidance) and converts to KA2 `schemaVersion: 1` JSON + SHA-256 over BLE (`navRouteResponseStart` / `Part`).
- **Phone GPS & Voice Assistant**: `NavForegroundService` streams `navRoadMatch` (`sourceMode = "phone"`), with EN/BM Android TTS, voice search, and saved Home / Work / Favourite places.

### 3. Smooth Drive HUD (`DriveHudScreen.kt`)
- **60fps Frame-Interpolated Road Canvas**: Exponentially smooths `modelV2` polylines (`p`, `l1..l4`, `r1..r2`), lead vehicles (`o`, `t`), speed, and steering demand, with Catmull-Rom upsampling and near-plane clipping.
- **Clean 2D Car Silhouettes**: Distinct 2D ego and lead vehicle visuals, green engagement border, centered speed / `MAX` cruise / lead distance / driver monitoring (`isActiveMode`) indicators, translucent nav banner, and quick toggle chips.

### 4. Drive Logs & Dashcam Streaming (`logs/`, `LogsScreen.kt`)
- **Automatic Local Trip Recording**: Combines live KA2 BLE telemetry (`enabled`, `vEgoKph`, `carName`) with phone GPS to record route traces (cyan = manual, purple = KommuAssist engaged) and **Assisted by KommuAssist** distance/duration percentages.
- **KA2 SD Card Browser & Direct Wi-Fi Streaming (`CHANNEL_VIDEO 0x03`)**: Lists recorded drives and segment thumbnails, auto-joins KA2's Wi-Fi hotspot via `WifiNetworkSpecifier` (`Ka2HotspotConnector.kt`), streams MP4 clips directly in-app (`VideoView` + HTTP `Range`), saves clips to `Movies/KommuDashcam`, and supports `driveLogReq` / `driveLogResp` KA2 `qlog` map log sync.

### 5. Device Settings (`DeviceSettingsScreen.kt`)
- Grouped KA2 driving & navigation toggles with `ⓘ` / long-press tooltips.
- Visual `0.05 m` Drive Path Offset selector, GitHub branch fetcher with Anti-Brick Safety Gate, Wi-Fi/Hotspot/SSH configuration, and Reboot/LED guide.

---

## Build & Install

* **Toolchain:** OpenJDK 21, Gradle 9.9.4, Android SDK `android-35`

```bash
# Build Debug APK (run from the repo root)
gradle assembleDebug

# Install & Launch via ADB
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.kommu.companion/.MainActivity
```
