<div align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png" alt="Kommu Companion Icon" width="112" height="112" />
  <h1>Kommu Companion (<code>kommuai-app</code>)</h1>
  <p>Custom native Android companion app (<strong>Kotlin + Jetpack Compose + Material 3</strong>) for <strong>KommuAssist 2 (KA2)</strong> running <code>bukapilot</code>.</p>
</div>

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
# Build Debug APK
gradle -p /Users/muhammadfaiz/CustomAPP/kommuai-app assembleDebug

# Install & Launch via ADB
adb install -r /Users/muhammadfaiz/CustomAPP/kommuai-app/app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.kommu.companion/.MainActivity
```
