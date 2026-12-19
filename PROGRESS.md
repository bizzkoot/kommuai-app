# KommuAI Custom Companion App (`kommuai-app`) — Progress & Handoff

**Target Device:** KommuAssist 2 (KA2) running `bukapilot` (`10.1.2` / `pre_release_2`)  
**Tech Stack:** Native Android — Kotlin + Jetpack Compose + Material 3  
**Project Location:** `/Users/muhammadfaiz/CustomAPP/kommuai-app`  
**Build Environment:** MacBook (OpenJDK 21, Gradle, Android SDK `android-35` / `build-tools 35.0.0`, no USB KA2 connection required to build)

---

## 1. Detailed Plan (Split by Parts)

### Part 1 — Project Setup & BLE Bridge Core
- [x] Initialize Kotlin + Jetpack Compose Android project (`kommuai-app`) with `compileSdk = 35`, `minSdk = 26`, `targetSdk = 35`.
- [x] Implement `BleTransport` (`Ka2BleManager`, `BleChunker`, `BleReassembler`) for Nordic UART Service (`6E400001-...`).
- [x] Implement `AppBridgeClient` (`MsgPackCodec`, `Ka2Repository`) with `CHANNEL_VISUALISATION (0x01)`, `CHANNEL_SETTINGS (0x02)`, `curPage`, `devMode = true`, and `latestAck`.

### Part 2 — Device Control & Live Drive HUD
- [x] **Connect & Status Screen** (`DeviceSettingsScreen`): BLE scanner, connection state, Dongle ID, version, OS version, car name, Wi-Fi/nav status.
- [x] **Settings Screen** (`DeviceSettingsScreen`): Driving & Nav toggles, Hotspot toggle, Phone GPS source button, Reboot.
- [x] **Drive HUD Screen** (`DriveHudScreen`): Speed, cruise speed, lead car distance, alerts, active KA2 nav banner.

### Part 3 — Free Malaysia GPS Navigation & Phone Assistant
- [x] **Free Malaysia Map & Search** (`NavigationScreen`, `MalaysiaOsmClient`): MapLibre + OpenFreeMap vector tiles + Photon/Nominatim Malaysia search.
- [x] **Free OSM Routing + KA2 Adapter** (`MalaysiaOsmClient`, `NavCoordinator`): OSRM routing → KA2 `schemaVersion: 1` JSON + SHA-256 + `navRouteResponseStart`/`Part`.
- [x] **Phone GPS & Voice Assistant** (`NavForegroundService`, `NavVoiceAssistant`): `FusedLocationProviderClient` → `navRoadMatch` (`sourceMode: "phone"`), Android TTS (EN & BM), and `SpeechRecognizer` voice search.

### Part 4 — Dashcam Video Browser (Next Milestone after v1)
- [x] `CHANNEL_VIDEO` (`0x03`) clip listing + thumbnails + Wi-Fi hotspot HTTP client (`/video/download/<id>?token=...`) + `driveLogReq` / `driveLogResp` KA2 `qlog` map trace & engagement % sync.

### Part 5 — APK Build & Off-Road KA2 Verification
- [ ] Build debug APK (`./gradlew assembleDebug`) on MacBook.
- [ ] Install on Android phone and test off-road with KA2 (BLE connect, toggles, Malaysia search/route, TTS, `navRoadMatch`).

---

## 2. KA2 Protocol Reference (Verified from `bukapilot` `pre_release_2`)

- **BLE Auth:** Every incoming MessagePack dict pops `deviceList` and `devMode`. Passing `"devMode": true` (or including the KA2 `dongleID` in `deviceList`) authorizes the message.
- **Channel Switching:** Send `{"msgType": "curPage", "devMode": true}` on channel `0x01` or `0x02` to tell `appbridged.py` which stream to push.
- **Route Payload (`schemaVersion = 1`):**
  - `geometry`: `[{"latitude": Double, "longitude": Double}, ...]` (2..50,000 pts)
  - `steps`: `[{"location": {"latitude": Double, "longitude": Double}, "distance": Double, "duration": Double, "maneuver": String, "instruction": String, "bannerInstructions": [...]}, ...]`
  - `speechInstructions`: `[{"announcement": String}, ...]`
  - `navRoadMatch`: requires `sourceTimestamp` (ms), `mapboxMatchedAt` (`<= sourceTimestamp`), `sourceMode` (`"phone"`), `latitude`, `longitude`, `confidence` (`0.8..1.0`), `stationaryHold` (`Boolean`), optional `bearing` (`0..360`), `speedMps` (`>= 0`).

---

## 3. Session Log & Handoff Notes

### Session 1 — 2026-12-18
- **Done:**
  - Verified `bukapilot` `appbridged.py`, `ble_helper.py`, `nav_route_transfer.py`, and `video_http_server.py`.
  - Created Kotlin + Jetpack Compose project `/Users/muhammadfaiz/CustomAPP/kommuai-app`.
  - Implemented Parts 1–3 (BLE Nordic UART + MessagePack bridge, Device/Settings/Drive HUD, Free Malaysia OSM map/search/routing, Phone GPS foreground service, EN/BM TTS + voice search).
  - Built debug APK (`gradle -p /Users/muhammadfaiz/CustomAPP/kommuai-app assembleDebug`) — `BUILD SUCCESSFUL` (`app/build/outputs/apk/debug/app-debug.apk`).
  - Installed `app-debug.apk` on user's Android phone and connected wirelessly via ADB (`192.168.1.246:46737`).
  - Verified live KA2 BLE connection (`1161057613bfdeb8`, `10.1.1-release`, `Perodua Alza 2022-26`), live Malaysia OSM search + OSRM routing (`KLCC`), and live `CHANNEL_VISUALISATION` telemetry.
  - Added KA2 BLE auto-reconnect (`last_ka2_address`), directional car arrow puck, 3D/2D tilt + Recenter GPS, OSRM junction lane guidance bar (centered) + `58 dp` turn icon + `‹` `›` step preview, auto-hide search bar during navigation + bottom ETA trip bar, Home/Work/Favs with interactive pin-drag preview & update, Light/Dark/Satellite map styles, Malaysian `Lot PT` address normalizer, full grouped `CHANNEL_SETTINGS` UI with `ⓘ`/long-press tooltips, visual `0.05 m` Drive Path Offset track, GitHub branch fetcher (sorted newest-first), Anti-Brick Safety Gate, Reboot/LED guide, and live Drive Filtered Road View (`p`, `l1..l4`, `r1..r2`, `o`, `t`).
  - Created and wired the **Vision Path** Android adaptive launcher icon (`ic_launcher_foreground.xml` transparent vector emblem, `#0E1117` `ic_launcher_background.xml`, `ic_launcher_monochrome.xml`, `mipmap-anydpi-v26`, and `mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}` PNGs) and verified `assembleDebug` (`BUILD SUCCESSFUL`).
- **Next / Handoff Notes:**
  - Test off-road on phone + KA2 (permissions, Malaysia OSM search/routing, EN/BM TTS voice guidance, BLE scan/connect, toggles, `navRoadMatch`).
  - Next milestone: Part 4 (Dashcam Video Browser via `CHANNEL_VIDEO` + Wi-Fi HTTP `/video/download/...`).

### Session 2 — 2026-12-19
- **Done:**
  - **Drive HUD Stability & Visuals (`DriveHudScreen.kt`, `Ka2Repository.kt`):**
    - Added 60fps exponential frame interpolation (`rememberSmoothedDriveState` via `withFrameNanos`) for `vEgoKph`, `steeringDemand`, `leadOne`/`leadTwo`, `path`, `laneLines`, `laneProbs`, and `roadEdges` to eliminate BLE frame jitter.
    - Added Catmull-Rom spline upsampling (`smoothAndClipPolyline`, 8 pts → ~24 pts) and near-plane clipping (`xNear = 1.6 m`) so the path ribbon, lane lines, and road edges extend smoothly all the way down to the ego car instead of cutting off mid-screen.
    - Redesigned the Drive HUD with a shaded road surface, green engagement border when `enabled`, centered speed + `MAX` + lead/DM indicators (`isActiveMode`), and clean 2D car silhouettes for ego & lead vehicles.
  - **Logs Tab & Drive Trip Recorder (`DriveLogStore.kt`, `LogsScreen.kt`, `MainActivity.kt`, `KommuCompanionApp.kt`):**
    - Added automatic local drive trip recording combining KA2 `CHANNEL_VISUALISATION` (`enabled`, `vEgoKph`, `carName`) and phone GPS (`NavForegroundService.gpsState`), persisted to `filesDir/drive_logs.json`.
    - Added the **Logs** tab with a MapLibre dark map showing cyan (manual) vs purple (KommuAssist engaged) route traces, trip selector, and **Assisted by KommuAssist** distance/duration percentage breakdown.
  - **Navigation Route Chooser & Car-Following Camera (`MalaysiaOsmClient.kt`, `NavCoordinator.kt`, `NavigationScreen.kt`):**
    - Updated OSRM query to `&alternatives=3` with perpendicular via-waypoint fallback to discover up to 3 distinct corridors (`Fastest`, `Route 2`, `Route 3`), plus instant 0 ms offline toll analysis (`TollSummary`: contiguous tolled expressway segments, `E1`–`E39` highway refs, tolled km, and Class 1 RM estimate) — removing blocking Overpass calls that timed out.
    - Upgraded map car puck (`createCarArrowBitmap`) to a 3D-shaded `160×160` top-down car sprite with radial ground shadow, specular curved windshield, beveled roof, and headlight glow cones.
    - Added `isRoutePreview` state in `NavCoordinator` (`startNavigation()`) with a pre-drive Route Preview card (top-down `LatLngBounds` overview, duration/distance/delta + toll badges, and **Start Navigation** button) plus an in-drive **Routes** button in the bottom trip bar opening a `ModalBottomSheet` to switch routes mid-trip.
    - Implemented continuous Google Maps-style car-following camera in `MalaysiaOsmMapView` (`easeCamera`, `isFollowingGps` with `REASON_API_GESTURE` free-pan detection and highlighted Recenter FAB, low-speed bearing jitter guard `< 1.5 m/s` + shortest-angle smoothing, speed-based auto-zoom, and 3D lower-third look-ahead framing).
  - Built `app-debug.apk` (`BUILD SUCCESSFUL`), installed via ADB on Nothing Phone (2a), and launched `MainActivity`.
- **Known Issues / Notes:**
  - Gradle requires `BypassSandbox: true` when run from agent terminal due to `~/.gradle` native lock/cache access.
  - Minor deprecation warnings in `NavigationScreen.kt` (`Icons.Filled.VolumeOff`/`VolumeUp`) and `app/build.gradle.kts` (`kotlinOptions`), non-blocking.
