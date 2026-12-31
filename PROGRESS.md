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
- **Fork settings store (`ka2_lat_tune`, JSON `/data/params/ka2_lat_tune.json`)** — merged into every `CHANNEL_SETTINGS` message by `read_lat_tune()` and written via `saveConfig` (keys popped before `safe_put_all`):
  - Bool keys default `"1"` except **`MadsEnabled` default `"0"`** (`BOOL_DEFAULTS` in `common/ka2_lat_tune.py`). Firmware commit `5eb113878` added `MadsEnabled`; `GreenLightAlert`/`LeadDepartingAlert`/`SharpCurveAlert`/`SpeedLimitControllerEnabled`/`StopSignStopsEnabled` follow the `"1"` default. `SpeedLimitOffsetKph` clamped `-15..15`.
- **Visualisation frame (`CHANNEL_VISUALISATION`) additions (firmware `84c8e8d59`, current tree `d1c6b2409`):**
  - `speedLimitKph` (int, **only sent when > 0**) — posted limit matched from the device's OSM index (`/data/ka2_osm_my.bin`).
  - `appliedCapKph` (int, **only sent when > 0**) — effective cap `limit + SpeedLimitOffsetKph` (min 5) and only while it binds below the driver's set speed.
  - `speedLimitActive` (bool, **only sent with `appliedCapKph`**) — true while the planner is capped. Ceiling-only: `vCruise` and the cluster keep the driver's number. Absence of a key = no match / cap not binding, so the app clears them each frame.
  - Live panda/pedal fields (firmware `3fdaf428b` / `237550f5c`): `controlsAllowed` (bool), `pandaFaults` (int), `safetyTxBlocked` (int), `gasPressed` (bool), `brakePressed` (bool).
- **Diagnostics + self-test commands (firmware `3fdaf428b`, device tree ≥ `d1c6b2409`):**
  - `CHANNEL_SETTINGS` carries a `diag` dict: `commit`, `dirty`, `pandaFw`, `pandaFaults` (int count), `pandaFaultStatus` (str), `safetyMode` (str; `"dnga"` onroad, `"19"`/`noOutput` car off), `txBlocked` (int), `controlsAllowed` (bool), `heartbeatLost` (bool), `modelBackend` (`rknn`/`tinygrad`/`tinygrad_fallback`), `modelSha` (hex), `modelLoadSeconds` (float), `latestRoute` (str). Absent on older firmware → app hides/greys the diag-dependent self-tests.
  - Commands on the `sendSettings` path: `{"msgType": "runStopAnalysis"}` → `stopAnalysisResult` (text) in the next settings messages for ~5 s; `{"msgType": "readOsmState"}` → `osmState` (dict) likewise. `ka2_osm_state` JSON (`/data/params/ka2_osm_state.json`) also holds `appliedCapKph` + `active` (device-side only).
  - Firmware MADS: `EventName.brakePressedOverride @111` (`OVERRIDE_LONGITUDINAL`) with an empty alert, so it never appears in `eventHistory` (`appbridged._update_event_history()` only records non-empty `alertText2`). The app infers the MADS-braking badge from `enabled && brakePressed && MadsEnabled`.
  - Minimum firmware per feature: `5eb113878` (`MadsEnabled`), `84c8e8d59` (speed-cap keys), `3fdaf428b` (diag + self-test commands), current deployed tree `d1c6b2409`.
- **BLE Auth limits:** only one stream at a time — `curPage` switches between `CHANNEL_SETTINGS` (3 Hz) and `CHANNEL_VISUALISATION`; the self-test screen temporarily switches to visualisation for the 12–15 s pedal/speed-cap watches.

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

### Session 3 — 2026-12-19 — Navigation logic audit & P0/P1 fixes
- **Root cause found (KA2 route push was completely broken — 5 protocol mismatches vs `appbridged.py`):**
  1. `navigationd` route requests carry no `destKey`; the app read `req["destKey"]` and returned early, so **no route response was ever sent**. Now derived from `req.destination` as `"%.5f|%.5f"` (`Locale.US`).
  2. `navRouteResponseStart.candidateRoutes` lacked `payloadSha256`/`payloadBytes` → `invalid_manifest`/`invalid_start`.
  3. Start **and** part messages lacked `sourceMode` + `stopVersion` → `_nav_route_transfer_matches_request` rejection (`stale_start`/`stale_part`).
  4. Parts used `dataBase64` and omitted `totalBytes`/`partCount`; firmware expects `routePartBase64` + full identity on every part.
  5. Route JSON had no `totalDistance`/`totalDuration` → `invalid_metrics`; even if installed, `route_engine` would compute `distance_remaining == 0` and declare arrival immediately.
- **Done (`Ka2Repository.kt`, `NavCoordinator.kt`, `MalaysiaOsmClient.kt`, `NavVoiceAssistant.kt`, `NavForegroundService.kt`, `NavigationScreen.kt`, `DriveHudScreen.kt`):**
  - Fixed all 5 protocol fields; route JSON now carries `totalDistance`/`totalDuration` and geometry is Douglas-Peucker simplified (8 m) + rounded — 30 km KL route: 749 → 128 pts, ~11.6 KB (3 BLE parts) to fit KA2's 20 s route-request timeout.
  - Replaced the `dist < 25 m` step hop with real route progress: point-to-polyline projection (`prepareRoute`/`projectOnRoute`), along-route step index, `distanceToTurnM`/`remainingDistanceM`/`remainingDurationSec`, `nextStepIndex` + `afterNextInstruction`, and `isNoOpStep` filtering (`continue`/`new name`/`turn straight`) so "Then:" no longer repeats the current instruction.
  - Live ETA + remaining distance in the bottom trip bar (was frozen at trip start); `formatDistance()` (1.7 km / 350 m / 60 m) in Nav + Drive HUD; lanes gated to ≤450 m before the junction; banner trimmed.
  - Off-route detection (>60 m for 5 s) with phone-side reroute + stop re-push to KA2; KA2 `reason="reroute"` requests now rebuild the route from `req.start` instead of re-sending the stale one; KA2-only destinations (no phone search) are now routed from the phone.
  - `selectRoute` mid-drive re-pushes the stop so KA2 asks for a fresh route (a second response to an answered `requestId` is rejected by appbridged).
  - `navRoadMatch` now sends the route-snapped position and GPS-accuracy-derived confidence (was raw GPS with hardcoded 0.95); voice buckets 1000 m / 250 m / 80 m + arrival/reroute, BM locale applied after async TTS init, mute/BM/avoid-tolls persisted in `kommu_nav` prefs.
  - Better OSRM instruction text (`new name`/`continue` → "Continue onto X", `turn straight` → "Continue onto X", `end of road`).
- **Verified live:** search → route → Start Navigation on device; banner now shows `230 m / Turn right / Then: Turn left onto Jalan RP 6`, ETA counts down (`15:48`), car puck 3D.
- **Not yet verified on hardware:** KA2 accepting the route — `navigationd` only issues route requests when **not offroad**, so this needs a real drive. Check `adb logcat -s KommuNav` for `KA2 route request=… reason=initial`, `KA2 route json … bytes=…`, `KA2 route sent …`.
- **Next (P2 backlog):** `bannerInstructions` for every step (currently only steps with lanes), multi-stop (`navStopReorder`/`navSkipStop`/`navStopIndex` sync), mirror KA2 `nv` banner as single source of truth when connected, search-along-route + recents, own time-of-day traffic model from `DriveLogStore` trips, surface `NavDesiresAllowed`/`NavLongitudinalAllowed`/`NavLanePositioningAllowed` in UI.

### Session 4 — 2026-12-19 — P2: KA2-guidance depth, multi-stop, search-along-route, recents
- **Firmware hooks verified first (all from `kommuai/selfdrive/…`):**
  - `route_engine.parse_banner_instructions` reads `primary.{text,type,modifier}`, `secondary.text`, and lane components' `active_direction` (**snake_case**, and `string_to_direction` is case-sensitive: send `"slight left"`, not `"slightLeft"`), keeps the last banner whose `distanceAlongGeometry` exceeds the remaining distance → emit far-first.
  - `navigationd._publish_state` derives `activeLaneDirection`/`sameSideLaneCount` from those lanes; `nav_desire._effective_modifier` keys off `maneuverType in ("off ramp","fork")` → the old fallback `step.maneuver` ("turn right") never matched, so banner `type` was required for desires.
  - `dst_store.apply_stop_operation`: `navSkipStop` needs `expectedStopId` == head stop id; `navRemoveStop` needs `stopId`; `navReorderStops` needs `stopIds` equal to the device list; max 10 stops; stop ids come from `navStopList` in the settings push.
  - `normalize_destination_payload` prefers `place_name` → **fixed**: `navAddStop` was sending the address as `place_name`, so KA2 displayed the whole address as the destination name.
  - `saveToggle` accepts `NavDesiresAllowed` / `NavLongitudinalAllowed` / `NavLanePositioningAllowed` (already wired in `DeviceSettingsScreen`).
- **Done (`MalaysiaOsmClient.kt`, `Ka2Repository.kt`, `NavCoordinator.kt`, `SavedPlacesStore.kt`, `NavigationScreen.kt`):**
  - **Banner instructions on every step**: 2 banners (far `min(leg,800 m)` with `secondary: "Then …"`, near `300 m`), `primary.{text,type,modifier}`, lane `sub.components` with `active_direction` mapped to firmware's accepted set; `RouteStep` now carries `maneuverType`/`maneuverModifier`; no-op steps (`continue`/`new name`/`turn straight`) skipped for the "Then" chain.
  - **Multi-stop**: parsed `navStopList`/`navStopIndex`/`navStopListVersion` → `Ka2DeviceState.navStops`; `navSkipStop(expectedStopId)`, `navRemoveStop`, `navReorderStops`; coordinator `addStop`/`skipCurrentStop`/`removeStop`/`moveStop`; `+ Stop` on search results (BLE-gated) and a stop chip row + **Skip** in the trip bar when ≥2 stops; KA2 advancing a stop (new session + destination) now rebuilds the next leg because `handleKa2RouteRequest` rebuilds whenever the request's `destKey` differs from the local destination.
  - **KA2 `nv` mirror**: `Ka2NavBanner.lanes` (`[[directions], active, activeDirection]`) parsed; banner card prefers KA2's `nv` primary/secondary/`md` while `navStatus == "route_active"` so phone and KA2 never disagree.
  - **Search along route**: while navigating, search is biased ~2 km ahead and filtered to ≤3 km of the route polyline (`distanceToPolylineMeters`); status "N places along the route".
  - **Recents**: `SavedPlacesStore.recents` (last 8) + idle chip row with history icon; recorded on route selection.
- **Verified:** real 30 km KL route payload dumped from the device and run through the firmware's own `_nav_parse_route_payload` + `_nav_validate_candidate_manifest` → **PASS** (18–32 KB, 5–8 BLE parts, `totalDistance`/`totalDuration` present), `NavigationRoute.from_mapbox_route` + `get_progress` + `build_instruction_payload` return real `remaining`/`time_remaining` and resolved lane `activeDirection`. Live on device: recents chip, `+ Stop` button, `navStopList` parsing (`navStops=1 head=…`).
- **Not verified on hardware:** multi-stop advance/skip and KA2 `nv` mirror need an on-road drive (KA2 is `paused_offroad` while parked).
- **Deferred:** own time-of-day traffic model from `DriveLogStore` — trips store raw points but no route identity, so a factor would need ≥2 matching trips before it says anything; left out rather than guessed.

### Session 5 — 2026-12-19 — Phone-loss policy for KA2 nav (what happens when the app goes away)
- **Firmware behaviour verified (decides the policy):**
  - `navigationd._update_location` rejects any `navRoadMatch` whose `receivedAtMonotonic` is older than **6 s** (`0 <= now - received_at <= 6.0`), then `_build_progress` returns `(None, None)`, `NavInstructionState` is removed, `nv` degrades to destination name only, `navStatus → waiting_for_gps`. **A dead phone can never steer guidance.**
  - `NavLocationSource` is persisted in params (`_apply_nav_location_source` is a no-op when unchanged, and clears route/request/candidate context when it changes). Leaving it on `phone` after the app stops streaming is the only sticky poison → KA2 waits for GPS forever.
  - Stops/route are device-owned and persist by design across offroad/reboot.
- **Decision:** do NOT destroy the route/stops when the app closes — it cannot be guaranteed (crash/kill/out-of-range sends nothing, so it would only create false confidence), and it would delete the user's planned multi-stop trip on every app close or BLE blip. KA2 already enforces "only while connected" for the position stream.
- **Done (`NavCoordinator.kt`, `Ka2Repository.kt`, `MainActivity.kt`, `DeviceSettingsScreen.kt`):**
  - `releaseKa2Nav()` → `navLocationSource: device`; called from End (`clearNavigation`) and from the Exit App dialog *before* `bleManager.disconnect()` (disconnect clears the write queue, so exit now waits 300 ms for the one release chunk to leave the air).
  - `pushStopsToKa2()` re-pushes the **whole** stop list with the existing stop ids (route switch / phone reroute) instead of clear+single-add, so a multi-stop trip is not reduced to one leg; `navAddStop` accepts a `stopId`.
  - `startNavigation` skips `navAddStop` when KA2 already has that destination as head stop.
  - Resume-on-start: first non-empty `navStopList` after app start (once a GPS fix exists) adopts KA2's head stop, rebuilds the route from the current position and reclaims `navLocationSource=phone`; degenerate <30 m legs are rejected. Fixes "phone idle while KA2 guides" after an OS kill/restart.
  - Device → System: added **Use KA2 GPS** button (recovery path if the phone app died while it owned the nav source).
- **Verified live:** killed/reinstalled the app with KA2 holding a stop → app adopted it, built 3 routes (30 km), banner resumed (`260 m Turn right / Then: Turn left onto Jalan RP 6`), no bogus off-route reroute.
- **Known gap (firmware, needs a decision):** if the phone dies hard (no graceful exit), `NavLocationSource` stays `phone` and KA2 sits at `waiting_for_gps` until someone taps "Use KA2 GPS" or the source changes. The only crash-proof fix is a firmware fallback after N seconds without a fresh match.

### Session 6 — 2026-12-19 — Graceful phone loss: KA2 device-GPS fallback (firmware + app)
- **Research (why the app-side "release to device" was not enough):**
  - `NavLocationSource` is `PERSISTENT` (`common/params_keys.h:112`), survives reboot — once the phone sets `phone`, KA2 never reverts on its own.
  - `NavRoadMatch` is the **only** position input and the only writer is `appbridged._apply_nav_road_match` (phone). There is **no device-side road matcher**: `NavLocationSource=device` is a dead state (still `waiting_for_gps`), so releasing the source only stops KA2 waiting for a phone that may return.
  - A road match older than 6 s is rejected → `location_valid=false` → progress paused, `nv` degrades, `navStatus=waiting_for_gps`. Safe (no stale guidance) but frozen forever if the phone is gone.
  - `NavRoadMatch` is `CLEAR_ON_MANAGER_START | CLEAR_ON_OFFROAD_TRANSITION`, and `in_gps_grace` (4 s) already suppresses instant reroute on a source transition — the fallback inherits that protection.
- **Firmware (`kommuai/selfdrive/nav/…`, Python-only → restart `kommu` on KA2, no recompile):**
  - `navigationd_policy.device_gps_fallback_ready(source, seconds_since_match, has_device_fix)` + `PHONE_MATCH_STALE_SECONDS = 10.0`.
  - `navigationd`: new `_location_source()` and `_phone_match_unavailable()`; the three "no usable match" paths now fall back to `sm['gpsLocation']` (lat/lon/bearing) once the phone has been quiet ≥10 s (or never matched since boot) *and* the device has a fix. `NavLocationSource` stays `phone` and `_last_source_mode` is unchanged, so a returning phone takes over on its next match with no re-route. Logs `navigationd device_gps_fallback engaged …` / `… released phone_match_resumed`. Stationary-hold rejects still use `_reject_nav_match` (phone alive, holding still) so parked phones do not trigger a fallback.
  - `navigationd_test.py`: `test_device_gps_fallback_only_after_phone_goes_quiet` (fresh match / 9.5 s / 10 s / never-matched / no device fix / device source).
- **Verified:** `python3 -m unittest selfdrive.nav.navigationd_test selfdrive.nav.destination_store_test` → 10 tests OK; `py_compile` OK; off-device harness drove `_update_location` through accept → 15 s stale fallback (position/bearing from device GPS, `_navigation_position()` non-None) → 2 s hiccup (no fallback) → no device fix (no fallback) → phone returns (released). `nav_route_transfer_test` failures are pre-existing on macOS (no `/proc/meminfo`), identical with these changes stashed.
- **Not verified:** on-KA2 deploy + on-road behaviour (needs the 3 `selfdrive/nav/*.py` files synced to `/data/openpilot` and `kommu` restarted).

### Session 7 — 2026-12-19 — App cleanups after the firmware fallback landed
- **Removed the automatic `navLocationSource → device` release (End + Exit App) and the 300 ms exit delay.** `appbridged._apply_nav_location_source` on any source change removes `NavRouteData`, `NavRouteInstalledRouteId`, `NavInstructionState`, `NavRouteCandidateContext` and sets `NavHasRoute=False` → releasing on Exit deleted KA2's loaded route, which is now the opposite of graceful: leaving `phone` lets the new device-GPS fallback keep guiding. `Device → Use KA2 GPS` stays as the manual escape hatch; `setNavLocationSource("phone")` is only sent from `startNavigation()` and `adoptKa2Stop()` (no-op when already `phone`, so no route churn on resume).
- **`nv` mirror gated on route identity:** parsed `navRouteCandidateContext.activeRouteId` into `Ka2DeviceState.navInstalledRouteId`; the banner card only mirrors KA2's `nv` when that equals the `routeId` the phone drew. After an app restart the phone rebuilds its route from the current position, so without this the phone could show KA2's instructions over a different alternative. Divergence (if any) converges on the next reroute.
- Rebuilt/installed; verified resume-on-start still adopts KA2's stop and builds 3 routes with no crash.

### Session 8 — 2026-12-19 — Fork firmware actually installed via the app (box real, not upstream)
- **Root cause of "the app installed upstream":** `system/updated/updated.py` hardcodes remote **`origin`** (`git ls-remote origin`, `git fetch origin <branch>`); there is no param or app command for a repo URL (`params.get` in updated.py = `UpdaterTargetBranch` only). The app's `GitHub Repo (owner/repo)` field is phone-side only (`GithubBranchClient.fetchBranchesSorted`); only the branch *name* reaches KA2. KA2's `origin` was `kommuai/openpilot` (upstream), so Check said "up to date" and Install just rebooted.
- **Fix (one-time SSH, no `.git` checkout touched):** on KA2 `git remote set-url origin https://github.com/bizzkoot/bukapilot.git`, `git remote set-url fork https://github.com/kommuai/openpilot.git`, `git remote rename fork upstream`. Verified `origin` → fork and `ls-remote origin pre_release_2` = `c1b5c48`.
- **App fix — reconnect re-subscribe (real bug that made the Device card lie):** `appbridged.send_channel` is `None` after every manager start (KA2 reboot) and is only set by a `curPage` message; the app sent `curPage` only in `LaunchedEffect(tab)`. Added `lastChannel` + `navPanelSubscribed` to `Ka2Repository`, and a `ble.status` collector that re-sends `curPage` (+ `navPanelSubscription`) on each transition into `CONNECTED`.
- **App honesty note:** under the repo field, "Branch list source only — KA2 downloads from its own 'origin' git remote." (`kommuai/bukapilot` chip left as-is; that repo exists.)
- **Verified end-to-end (app UI, not SSH):** cold-start app → Device card shows true `569e8dd` → 1. Check → 2. Fetch (via the app's own signals) → `UpdaterNewDescription = 10.1.2-release / pre_release_2 / c1b5c48 / Dec 19`, `UpdateAvailable=1`, green banner → 3. Install + Confirm → KA2 rebooted → `git log -1` = `c1b5c4816` and `grep -c device_gps_fallback_ready selfdrive/nav/navigationd.py` = 2. Without touching the phone, the Device card auto-refreshed to `Version: 10.1.2-release (c1b5c48)`, "Up to date on 'pre_release_2'", Install disabled → the re-subscribe fix works across a real reboot.
- **Not done:** the repo field still does not steer KA2 (would need an appbridged command + firmware install; the remote swap was the bootstrap). On-road nav fallback verification still pending.

### Session 9 — 2026-12-19 — App repo field now really steers KA2's updater (BLE, no SSH)
- **Question answered:** could the app do the remote swap itself over SSH? Yes technically — `AuthorizedKeysFile /data/params/d/GithubSshKeys` means SSH keys are a param the app already writes via `msgType: "ssh"`, and sshd listens on `0.0.0.0:22` (KA2 hotspot `192.168.43.1`). Rejected because: Android has no `ssh` binary (needs JSch/sshj + key generation), the `ssh` command **replaces** `GithubSshKeys` and the settings stream does not include the current value (it holds the Mac's key — would lock out `ssh ka2`), and it only works while the phone is on KA2's network. Now that KA2 runs the fork, the firmware route is available and strictly smaller.
- **Firmware (`7fa8526f7`, pushed to `bizzkoot/bukapilot` `pre_release_2`, installed on KA2):** `selfdrive/appbridged/appbridged.py` — `case 'setUpdaterRemote'` → `set_updater_remote(repo)` (validates `owner/repo` with a strict regex, runs `git -C BASEDIR remote set-url origin https://github.com/<repo>.git`, caches + logs `setUpdaterRemote: origin -> …`); `updater_origin_repo()` parses `remote.origin.url` once and `UpdaterOriginRepo` is added to the BLE settings stream.
- **App:** `Ka2DeviceState.updaterOriginRepo` parsed from the stream; `Ka2Repository.setUpdaterRemote(repo)`; the repo field now sends it on **Fetch Branches** and **Verify & Switch Branch** (only when the input matches `owner/repo`); the caption shows the real download source ("KA2 downloads from origin: bizzkoot/bukapilot").
- **Verified live through the app UI:** card auto-refreshed to `7fa8526` after the reboot with no tab switch; tapping `kommuai` + Fetch Branches → device `remote.origin.url` = `kommuai/bukapilot` and swaglog `setUpdaterRemote: origin -> https://github.com/kommuai/bukapilot.git`; tapping `bizzkoot` + Fetch Branches → back to `bizzkoot/bukapilot` (final state). Deploy itself went through the app's own 1.Check → 2.Fetch → 3.Install.
- **Known limitation (not fixed):** the phone-side branch list uses the unauthenticated GitHub API and now returns `GitHub API 403` (rate limit, 60/h per IP) after repeated taps. Only affects the branch *list*; the KA2 update path uses git, not the API.

### Session 10 — 2026-12-19 — Sim navigation + 3D car size fix (car-marker follow bug open)
- **Sim navigation added.** `NavForegroundService` gets `setSimulating(on)` + `publishSimulatedLocation(...)` (writes the same `PhoneGpsState` the real GPS writes, and `onLocationUpdate()` returns early while simulating so real fixes don't fight it). `NavCoordinator.toggleSimulation()` walks the active route at `route.distanceM / route.durationSec` (clamped 3–40 m/s) × `simSpeedMult` on a 1 s tick and feeds **both** `publishSimulatedLocation` and `onPhoneLocation()` — so guidance, ETA, reroute logic and the KA2 `navRoadMatch` stream behave exactly as with real GPS. Stops on arrival, on `clearNavigation()`, and on `startNavigation()`. `cycleSimSpeed()`: default **5x**, **+5x per tap**, wraps back to 5x past 60x (60x ≈ 940 m per tick, beyond that the step guidance jumps too far to be meaningful). UI = two FABs above the 3D button (speed chip amber above 1x, `Sim` → green `Stop`).
- **3D car size was zoom-dependent and wrong.** `build3dCarGeoJson()` scaled its footprint by `map.cameraPosition.zoom` read at an arbitrary moment inside a `LaunchedEffect`; during the 750 ms `easeCamera` that value is stale by up to ~4 zoom levels = a **16× size swing**, which is why the marker alternated between an invisible ~4 px speck (correct zoom) and a screen-filling block (stale zoom), and why changing the constant only changed *which* moments looked right. `addOnCameraIdleListener` is not a fix either: while following, the camera eases every second and never goes idle. Final: the effect uses `followZoom` (a state the follow-camera effect sets to its own `targetZoom`) whenever `isFollowingGps && isNavigating`, and the constant is calibrated on device — `12.0 * 2^(16.2 - zoom)` — where the 12.0 folds in the ~6× magnification the 52° tilt applies near the bottom of the screen (45.0 = correct metres-per-pixel maths and renders ~370 px). **User confirmed the size is now correct — do not retune it.**
- **Open bug (only remaining item): the car marker does not follow the simulated position** — it stays at/near the phone GPS position while the camera, ETA and guidance all track the sim. `lat/lon` reaching `MalaysiaOsmMapView` are the simulated ones (the camera follows them), so the suspect is `existingCar.setGeoJson(...)` on the already-added source not being applied. Not investigated further — see `HANDOFF.md` section 0.
- **Tooling gotcha that cost real time:** plain `adb logcat -d` hides **D-level** logs on this device, so the car-block `Log.d` output looked like it never ran (the code was verified present in the installed dex via `adb pull` + `grep` on `classes*.dex`). Use `adb logcat -d -b main -b system -b crash -b events '*:V' | grep <tag>`.

### Session 11 — 2026-12-19 — Nav framing, per-zone zoom tuning, sim/real parity
- **Car framing moved to lower third**: follow camera sets `CameraPosition.padding(top = 52% of map height)` so the car sits ~80% down the map; look-ahead now scales with zoom (`45 m × 2^(16.7 − targetZoom)`) so the on-screen car height is identical in every speed zone.
- **3D nav tilt raised 52° → 60°** to see further ahead.
- **Per-speed-zone zoom tuning**: `+`/`−` FABs above the `3D` button adjust the current speed zone's zoom (±0.5, clamped 12–19); values persist in `SharedPreferences("kommu_nav")` as `zoom_zone_0..3` and replace the old fixed auto-zoom table (17.2 / 16.7 / 16.0 / 15.0).
- **Sim now matches real navigation visually**: sim publishes the route's real speed (`baseSpeed`) instead of the time-multiplier speed, and look-ahead applies in Sim too, so zoom zone, speed display and car framing match real driving.
- **Car model size cap**: `build3dCarGeoJson` zoom-compensation clamp widened to `-3.0` (matches zoom 12–19 range) — a tuned 18.5 zone at 0 km/h no longer renders a giant car.
- **Removed** the bottom GPS coordinate/status chip from the Nav screen (no value).
- Verified on device (screenshot + on-phone check): framing, tilt, zoom tuning, sim/real parity and car size all confirmed good by user.

### Session 12 — 2026-12-19 — Map Colour Themes (Night & Day Contrast Options)
- **Added `MapColorTheme.kt` (`ui/MapColorTheme.kt`)** with 4 options (`Default`, `Balanced Slate`, `Cockpit Cyan`, `Warm OLED`) applied dynamically in-place onto both OpenFreeMap `dark` and `liberty` styles via MapLibre layer paint overrides (matched against live OpenFreeMap layer IDs).
- **Updated `NavigationScreen.kt`:**
  - Persists `dark_map_mode`, `satellite_mode`, `map_theme_dark`, and `map_theme_light` in `SharedPreferences("kommu_nav")`.
  - Adds a 2×2 **Night Map Colour** / **Day Map Colour** `FilterChip` selector (with color swatch dots) inside the **Navigation Options** dialog whenever `!satelliteMode`.
  - Tracks `styleRevision` incremented inside `setStyle` callbacks so `ka2-alt-routes-layer`, `ka2-route-layer`, and `ka2-car-3d-layer` reliably re-attach after any theme/style reload; instant in-place recolor when switching between enhanced themes.
  - Added **Auto / Light / Dark** `MapAppearanceMode` selector replacing the single dark switch (`map_theme_mode` persisted in `kommu_nav`, migrating from `dark_map_mode`). `Auto` uses offline astronomical `computeSunSchedule(lat, lon)` (zenith 90.833°, UTC midnight wrap-around safe for MYT/UTC+8), re-checks every 60 s, and displays live `Night/Day now • Sunrise / Sunset`.
- **Verified:** `gradle assembleDebug` succeeded; installed & launched on connected Android device via `adb`.

### Session 13 — 2026-12-19 — Bypass/Split/Tunnel Banner Hints + 2-Way KA2 Feedback (Phase A + B)
- **Phase A (`MalaysiaOsmClient.kt`, `NavCoordinator.kt`, `NavigationScreen.kt`):**
  - Added `RoadHintType` / `RoadHint` and parsed `step.destinations`, `step.exits`, and **every** intersection in `step.intersections` (`parseIntersectionHints`) to detect mid-step bypass splits, forks, exit signs, and `tunnel` class entries that OSRM hides inside `continue`/`new name`/`turn straight` steps.
  - Precomputed along-route distances for all hints in `NavCoordinator.prepareRoute()` with speed-scaled look-ahead (`900 m` at >= 70 km/h, `600 m` otherwise).
  - Updated `NavigationScreen.kt` banner to show a compact split/exit/tunnel pill (`Keep left past exit • 320 m · Stay on DUKE`, `Tunnel ahead • 200 m`) and speed-scaled lane guidance (`750 m` highway / `450 m` city) that prioritizes the imminent mid-step split's lane arrows when closer than the main turn.
  - Kept `schemaVersion: 1` route JSON payload strictly compatible with KA2 `route_engine.py`.
- **Phase B (`kommuai/selfdrive/appbridged/appbridged.py`, `Ka2Repository.kt`, `NavCoordinator.kt`):**
  - Added lightweight, backwards-compatible telemetry cues to `CHANNEL_VISUALISATION`: `bl` (blinker bitmask), `vMps` (`carState.vEgo`), `yr` (yaw rate `curvature * vEgo` clamped `[-2, 2]`), and `pt` (`modelV2.position` vertical slope `dz/dx` clamped `[-0.25, 0.25]`). Verified with `python3 -m py_compile`.
  - Parsed new fields in `Ka2DriveState` with `receivedAtMs` freshness tracking (`<= 2.5 s`).
  - Added safe advisory-only fusion in `NavCoordinator.onPhoneLocation` / `updateGuidance`:
    - Opposite-blinker advisory within `180 m` of a split (`Right blinker — route keeps left`).
    - Early yaw-rate divergence advisory within `60 m` of a split (`Veering right? Route keeps left`).
    - Slope badge (`Ascending` / `Descending`) near splits/tunnels for flyover vs underpass context.
    - Bounded tunnel/weak-GPS dead-reckoning (when `accuracyM > 40 m` and KA2 speed is fresh, capped at `60 s`) displaying `Weak GPS — using KA2 speed`.
- **Verified:** `gradle assembleDebug` → `BUILD SUCCESSFUL in 6s`; `python3 -m py_compile appbridged.py` → clean. Needs on-device APK install + `appbridged.py` sync on KA2 for live road testing.

### Session 14 — 2026-12-20 — Emulator MapLibre Crash Fix (glDrawElements SIGSEGV)
- **Symptom:** app died ~7–90 s after opening the Nav map (and right when tapping *Start Nav*): `Fatal signal 11 (SIGSEGV) SEGV_MAPERR fault addr 0x30`, native stack `GL2Encoder::s_glDrawElements → libmaplibre.so → mbgl::android::MapRenderer::render` on `RenderThread`, emulator `sdk_gphone64_arm64` / API 34.
- **Cause:** known emulator-only MapLibre regression introduced in **11.5.2** (maplibre-native#3308, identical fault addr `0x30` + `glDrawElements` frame; reporter confirms 11.5.1 emulates fine). Not app code — no Kotlin changes needed.
- **Fix:** `app/build.gradle.kts` → `org.maplibre.gl:android-sdk:11.5.1` (pin downgrade with a comment).
- **Verified on emulator:** `gradle assembleDebug` → `BUILD SUCCESSFUL`; installed and ran a full simulated navigation (route fetch → Start Nav → 3D tilt, lane guidance, 3D car extrusion layer) for 4+ min plus a Nav↔Logs tab switch (MapView destroy/recreate): `pid` unchanged, `logcat -b crash` = 0 fatal signals.

### Session 15 — 2026-12-20 — Sim 3-State Button (Sim → Pause → Stop)
- **`NavCoordinator.kt`:** `NavUiState.simPaused`; `toggleSimulation()` replaced by `cycleSimulation()` + `startSimulation()` / `pauseSimulation()`. Pause cancels `simJob` but keeps `NavForegroundService.setSimulating(true)` so the car, camera and banner freeze at that exact spot and live GPS stays suppressed; Stop clears both flags and hands back to live GPS. Re-Sim resumes from the paused `lastProgressM`.
- **`NavigationScreen.kt`:** Sim FAB is now 3-state — `Sim` (idle) → `Pause` (green, running) → `Stop` (amber, paused at that moment).
- **Verified on emulator:** route → Start Navigation → Sim → Pause froze the trip bar at `2.4 km • 4 min` for 6 s (no drift, amber `Stop`) → Stop returned the label to `Sim` with the route still active; `logcat -b crash` = 0 fatal signals.

### Session 16 — 2026-12-20 — Maneuver Sign Drawn as a Path (Roundabout Exits + Real Junction Geometry)
- **Cause of the wrong arrow:** `NavigationScreen.maneuverIcon()` mapped every maneuver to a static Material icon — `roundabout`/`rotary` always drew `Icons.Default.RoundaboutRight` regardless of which exit was needed, and OSRM's `maneuver.exit` (the exit number to take) was never parsed (`step.exits` is the road exit name, not the roundabout exit).
- **`MalaysiaOsmClient.kt`:** added `RouteStep.exitNumber` (`maneuver.exit`) and `junctionAltDegs` parsed from `intersections[0].bearings` (within `±125°`, including `entry == false` one-way cross-roads; `outIdx` is not skipped in the client so micro-node stubs never hide real straight roads).
- **`NavigationScreen.kt`:** replaced `maneuverIcon()` with `ManeuverSign()` — a Compose `Canvas` that draws crisp geometric paths: the leg the driver takes is bright (`#4ADE80`), and the alternative legs are shaded (`#35735A`).
  - Bright leg direction is driven by OSRM's `maneuver.type`/`maneuver.modifier`/`exitNumber` (always matching the guidance text); `ManeuverSign` drops whichever `junctionAltDegs` arm is closest to `deg` (within `28°`) so `outIdx` micro-node stubs never drop `12 o'clock` or push `3 o'clock` to `4–5 o'clock`.
  - Shaded legs use straight geometric lines (`drawLine`); bright turn legs use a rounded corner at `center` (`len * 0.30`) into a straight exit segment with a `±142°` arrowhead (`len = 0.37u`, `ringR = 0.19u`, roundabout `tip = 1.85r`) utilizing the full arrow box without clipping.
  - Roundabouts (`roundabout`, `rotary`, `roundabout turn`, `exit roundabout`, `exit rotary`) draw a clean shaded ring + bright entry stem + clockwise arc + exit arrow (no fake stubs, matching Google Maps).
  - `isStraightAhead`, `depart`, `arrive`, and plain `straight`/`continue` draw a clean straight arrow; `ka2Driving` syncs with `ka2Banner.maneuverType`/`maneuverModifier`; U-turn loops clockwise for Malaysia LHT.
  - **Banner cleanup (`NavigationScreen.kt`):** fixed `92.dp` square maneuver box (removed `IntrinsicSize.Min` text/pill clipping), deduplicated `Then` / `hint` (only shows `hint` when distinct in distance/tunnel or straight-ahead, and hides `Then` when identical to primary), added compact `destLabel` (`Exit` / `destinations`) when distinct, and removed the redundant `"N lanes"` header from `LaneGuidanceStrip`.
- **Verified on emulator (`Pixel_6_API_34`):** `gradle assembleDebug` → `BUILD SUCCESSFUL`; Putrajaya Sentral → Masjid Putra confirmed Turn Left (`9` bright, `12`+`3` shaded), Turn Slight Left (`-34°` bright, `12` shaded fork, clean banner + `[↑][↑][↱]` lanes), and Turn Right onto Lebuh Wawasan (`3` bright, `12`+`9` shaded 4-way, zero `4–5 o'clock` stub).

### Session 17 — 2026-12-21 — Bold Maneuver Sign, Real Turn Angles, Roundabout Ordinals
- **Wording (phone banner + KA2 banner + TTS):** roundabout instructions now say `Take the 1st exit onto X` / `Take the 2nd exit onto X` (ordinal helper in `MalaysiaOsmClient.ordinal()`); OSRM's `roundabout` step is merged with its `exit roundabout` step so the exit road name comes from the exit step and the duplicate "continue" step is gone. Fallback when `maneuver.exit` is missing: `At the roundabout, go <modifier>`.
- **`RouteStep` geometry:** added `roadName`, `bearingBeforeDeg`/`bearingAfterDeg` (OSRM maneuver bearings → real turn angle), and `roundaboutEntryDeg`/`roundaboutExitDeg` (circle-fit on the roundabout step geometry, entry/exit relative to ring centre). `junctionAltDegs` now excludes the arm matching `bearing_after` (deduped, max 3) instead of the old drop/push heuristic; `exit roundabout`/`exit rotary` are guidance no-ops.
- **`ManeuverSign` rewrite (bold two-tone):** stroke `0.135 × min(w,h)`, filled arrowhead, shaft anchored at tile bottom, full-tile fill, real `turnDeg` clamped to ±105° with modifier fallback only when bearings are missing. Roundabout: larger ring drawn with entry always at the bottom but the exit at its true clockwise offset (so the ring matches the real route), plus a white exit-number badge in the centre. Hint chips now reuse `ManeuverSign` (no more Material icon mismatch). Straight-ahead preview copy changed from `Straight · then …` to `Continue, then …`.
- **`NavVoiceAssistant`:** spells small ordinals (`1st`→`first` … `10th`→`tenth`) before TTS.
- **Verified on emulator (`Pixel_6_API_34`):** `gradle assembleDebug` → `BUILD SUCCESSFUL`; Dataran Putra route showed `Take the 2nd exit onto Psrn Perdana` with bold ring + `2` badge + clockwise arc at the real exit angle; Jln P8 D route showed bold Turn Right with two shaded junction arms; `logcat -b crash` had no app crashes (only an emulator SystemUI crash).
- **Roundabout icon spacing (follow-up):** roundabout glyph now uses its own proportions (`ring r = 0.18s`, stroke `0.115s`, centre `0.50h`), exit stem starts at the rim and the arrowhead (`0.17s` long) sits fully outside the ring with a small gap; entry stem lengthened to `0.42s` to balance. Verified on emulator: `Take the 2nd exit onto Psrn Perdana` icon shows a clear stem + full arrowhead beyond the circle.

### Session 18 — 2026-12-21 — Banner Text Auto-Fit, Pinned Step Preview, Readable Fork Angles
- **Banner text truncation fix (`NavigationScreen.kt`):** the old auto-shrink checked `result.lineCount > 2` under `maxLines = 2`, so it never triggered. Now overflow is detected via `hasVisualOverflow`/`isLineEllipsized`, shrinking 21sp → 16sp, then allowing a 3rd line. Verified: "Keep slight right at the fork onto Psrn Sultan Salahuddin Abdul Aziz Shah" wraps to 3 lines with no ellipsis; secondary "You have arrived at your destination" shortened to "Arrive at destination".
- **Step preview pinning (`NavCoordinator.kt`):** tapping Previous/Next Step now pins the previewed step (new `previewingStep` UI flag) instead of being overwritten by the next GPS `updateGuidance` tick; it stays pinned until live progress advances to a new step or the route is replaced/cleared. Banner skips the "Continue, then …" straight-ahead override while previewing.
- **Icon readability:** minimum bend per modifier class (`sharp ≥ 85°`, `slight/keep ≥ 30°`, `turn ≥ 55°`) so shallow real OSRM angles (e.g. a 10° fork) still draw as a visible fork/turn; sign still follows the modifier.
- **Verified on emulator (`Pixel_6_API_34`):** `gradle assembleDebug` → `BUILD SUCCESSFUL`; Next/Prev pinned across multiple GPS ticks, Sim auto-unpinned when the live step advanced, fork glyph + long banner screenshot confirmed.

### Session 19 — 2026-12-21 — Lane Guidance Matches the Current Maneuver
- **Bug:** banner showed a right turn at a T-junction while the lane strip highlighted left+straight. `parseOsrmLanes` scanned a step's `intersections` from last to first, so it returned lane data from a downstream junction inside the step (Jalan P1: intersection[0] = `[right]`, intersection[5] 509 m later = `[straight,left]`/`[straight]`); the UI also fell back to `nextStep.lanes`.
- **Fix:** `parseOsrmLanes(intersections, maneuver)` now picks the lane-bearing intersection closest to the maneuver location (60 m tolerance for micro-nodes) and `activeLanes` no longer borrows `nextStep` lanes.
- **Verified on emulator:** `At the end of the road, turn right onto Jln P1` lane strip now shows a single right arrow matching the sign; next step `Psrn Kemajuan` shows straight/straight/right(dim). Build `BUILD SUCCESSFUL`.

### Session 20 — 2026-12-21 — 3D Buildings No Longer Hide the Road in KL
- **Investigation first:** MapLibre `android-sdk:11.5.1` has **no** `clip` layer property (`javap` on `FillExtrusionLayer`), and `within` filtering returns `false` for polygon features in native `within.cpp:227` ("only support Point/LineString"), so a true car-centred geometry clip is impossible. Buildings come from the OpenFreeMap style layer `building-3d` (`fill-extrusion-height = ["get","render_height"]`, `base = ["get","render_min_height"]`, opacity `0.8`).
- **Fix (`MapColorTheme.kt` → new `applyBuildingHeightLimit`):** scale/cap heights (`min(render_height × 0.5, 30 m)`, same for base) and fade `fill-extrusion-opacity` 0.8 at z16 → 0 at z17. Nav low-speed zones (z16.7 / z17.2) end up flat; highway zones (z15 / z16) keep a low skyline.
- **Hook trap fixed:** the first attempt lived inside `applyMapColorTheme`, which early-returns for `MapColorTheme.DEFAULT`, so nothing changed on device. Now `applyBuildingHeightLimit` is called at the top of `applyMapColorTheme` **and** in the DEFAULT-theme style reload path (`NavigationScreen.kt`).
- **Verified on emulator (`Pixel_6_API_34`), KL at 3.1579/101.6869:** buildings fully gone at the z17.2 nav zoom (road, route and labels clear); with the fade stops temporarily pushed to 18.5/19.5 buildings reappear clearly shorter than the pre-change towers, confirming both expressions are live.

### Session 21 — 2026-12-21 — Reroute Guard Against GPS Drift
- **Reroute audit:** confirmed automatic reroute works (`NavCoordinator.maybeReroute`: off-route > 60 m for 5 s, 15 s cooldown, re-fetches from current GPS position, re-pushes stops to KA2). The suspected "preview triggers reroute" bug was **not** real: preview keeps `activeRoute = null`, so `onPhoneLocation` never reaches the reroute block.
- **Fixes:** added a same-route hold (30 s / 40 m anchor, mirroring KA2 `navigationd_policy.py` `SAME_ROUTE_REROUTE_HOLD_SECONDS` / `SAME_ROUTE_REROUTE_DISTANCE_M`) so stationary GPS drift cannot re-reroute and re-announce in a loop; `lastRerouteAtMs` + the hold are now reset in `startNavigation()` / `clearNavigation()`.

### Session 22 — 2026-12-22 — Steering-Limit Takeover Alert
- **Root cause of the small turn / wide exit (firmware facts, no firmware change):** `selfdrive/controls/lib/drive_helpers.py` caps requested curvature at the lateral-acceleration limit **3.0 m/s²** (`MAX_LATERAL_ACCEL_NO_ROLL`) and `MAX_CURVATURE = 0.2`; `controlsd.py` clips every model curvature to it. `CornerLookahead` only shifts *when* the plan is sampled (starts the turn earlier), it cannot raise the clamp. `DngaSteerDeltaUp` (default 3, max 5) ramps EPS torque at 150–250 units/s toward 255. So at ~50–60 km/h a 90° junction (radius ~10 m needs 15–25 m/s²) is physically outside KA2 lateral control → small initial turn then runs wide; it needs ~15–20 km/h to fit.
- **New pure helper (`nav/SteerLimitAlert.kt`):** builds per-vertex route curvature from geometry, finds max curvature ahead within a 6 s horizon (45–240 m), and warns when `v²·κ > 2.4 m/s²` (80% of KA2's 3.0 clip); computes safe speed `sqrt(2.4/κ)` and `urgent` at ≤2.5 s to corner. Advisory only.
- **App integration:** `NavCoordinator` precomputes the curvature profile in `prepareRoute`, emits `steerTakeoverText` / `steerTakeoverDetail` / `steerTakeoverUrgent`, and speaks once per corner+severity via TTS ("Get ready to take over steering…" then "Take over steering now"); text switches to "TAKE OVER STEERING" when KA2 is fresh+engaged, else "SHARP TURN AHEAD". Rendered as a red/amber card in both `NavigationScreen` and `DriveHudScreen`; cleared on `clearNavigation`.
- **Build/test:** `app/build.gradle.kts` adds `buildToolsVersion = "35.0.0"` (only 35.0.0 installed locally) and `testImplementation junit 4.13.2`; new `SteerLimitAlertTest` (straight/no warn, sharp corner early+urgent, slow corner/no warn) → `gradle testDebugUnitTest assembleDebug --offline` **BUILD SUCCESSFUL**; debug APK installed and launched on phone `0005014AQ003488` with no new crash.

### Session 23 — 2026-12-22 — KA2 Drive-Log Analysis of Cornering (qlogs, routes 23-05-04 & 09-14-44)
- **Device state read (SSH now working):** KA2 `pre_release_2` @ `a8b2c4522`, AGNOS `12.0.1`; `ka2_lat_tune.json` = `CornerLookahead 0.10`, `DngaSteerDeltaUp 3`; `DrivePathOffset=0.05`; modeld swaglog confirms `CornerLookahead: 0.10 s` loaded.
- **Morning route `2026-12-21--23-05-04`** (07:11:41–07:12:31 engaged): corner at 07:11:57–07:12:01, 53 km/h, desired curvature −0.0118 (R≈85 m, ~2.4–2.5 m/s²), actual peak only −0.0093 and −0.0067 at the 07:11:59.5 peak (57% of target); steering angle 21.3° vs desired 40.5° at peak; torque output +255 saturated for **2.7 s**.
- **Afternoon route `2026-12-22--09-14-44`** (17:18:27–17:22:46 & 17:23:03–17:24:22 engaged):
  - 17:20:03–05: 49 km/h, desired +0.0112, steering lagged −13.7° vs −33.0° while torque −255 saturated 1.8 s; then overshoot/reversal +255 at 17:20:06.7.
  - 17:24:17 (video frame 44 km/h right bend): desired −0.0154 (R≈65 m), actual only −0.0052 (31%), steering +16.5° vs desired +49.0° (32° error), torque +255 saturated **~4 s** (17:24:14.9–18.2); after catch-up steering overshot 54.9° vs 40.9° and command reversed −217 → oscillation.
  - 17:23:48–54 at 23–24 km/h right turn succeeded: steering reached 118–126°, actual/desired curvature 0.94.
- **Conclusion:** logs do NOT show the 3.0 m/s² `clip_curvature` cap as the limiter in these events (desired lat accel 1.7–2.5 m/s²). Real bottleneck = DNGA EPS torque saturation at `STEER_MAX=255` + steering-angle slew lag at speed, with aggressive PID angle gain (kp 0.12–0.14 → ~7° error already near full output) causing overshoot after saturation. `CornerLookahead 0.10` only advances the target 100 ms; `DngaSteerDeltaUp=3` only affects ramp to an already-saturated 255. At ~24 km/h the same controller can achieve 0.04 curvature; at 40–53 km/h it cannot.
- **Alert retune (`SteerLimitAlert.kt`):** old 2.4 m/s²-only rule would have missed the 17:24 event (1.7–2.3 m/s²). Now warns when `curvature ≥ 0.008 (R≤~125 m)` and `lat accel > 1.5 m/s²`, or any curve with `lat accel > 2.4 m/s²`; safe speed uses 1.5 m/s². Added regression tests for logged corner and gentle 80 km/h highway curve; `gradle testDebugUnitTest assembleDebug --offline` **BUILD SUCCESSFUL**; updated APK installed on phone `0005014AQ003488`.
- **No firmware changes made** (read-only SSH analysis). Not yet road-tested.

### Session 24 — 2026-12-22 — Cornering Root Cause Correction + Firmware FF Clip
- **Correction from rlog/qlog cross-check:** the dominant big-error torque gap is **not** feedforward >1 or the 3.0 m/s² clip; it is the `DngaSteerDeltaUp=3` torque ramp (97.5% of big-error samples rate-limited; PID already asks for `|out|=1.0` while CAN torque averages 0.32–0.51). `|raw_ff| > 1.0` occurred on only 0.14% of the Dec 21 drive and 0.0% of Dec 22.
- **Firmware (deployed off-road, Python-only):** removed the `DngaFfGuard`/`DngaFfMax`/`DngaFfFadeFrac` fade-to-zero experiment (mostly inert; fade cliff risk) and kept only a DNGA-only `ff = clip(ff, -1.0, 1.0)` in `selfdrive/controls/lib/latcontrol_pid.py`. Set KA2 `ka2_lat_tune.json` to `CornerLookahead=0.10`, `DngaSteerDeltaUp=4` for the next drive test (single variable). See `kommuai/HISTORY.md` for backups/revert.
- **Not done:** new drive log validation; possible follow-ups are `DeltaUp=5`, `kf ≈ 0.00015` after a highway log, or small `k_d` damping from steering rate.

### Session 25 — 2026-12-22 — HUD Car Scale Matches Lane/Path Width
- **Ego car (`DriveHudScreen.kt`):** scale now derived from the same perspective projection as the lane/path (`1.75 m` car width at `xNear`), so it sits at real width relative to the green path/lane gap instead of the old tiny `w/420` clamp. Lower body is cropped below the canvas by anchoring `centerBottom` below `h` so visible height was capped at ~34% of canvas height; follow-up crops visible height another 45% to ~19% of canvas height.
- **Lead cars (`DriveHudScreen.kt`):** removed static `14/(dRel+9)` / `15/(dRel+9)` scale; lead width now uses the same `1.75 m` physical width at its projected `dRel`, clamped `0.08 .. egoScale`, so cars ahead shrink/grow consistently with lane width at their distance.
- **Verified:** `gradle assembleDebug --offline` BUILD SUCCESSFUL; APK installed on phone `0005014AQ003488`; not visually road-tested yet.

### Session 24 — 2026-12-24 — Drive Panel Lane Hug Quick Controls + openpilot 1.0 DrivePathOffset
- **Firmware (`op10_pre_release_2`):** restored `DrivePathOffset` in openpilot 1.0 modeld using the existing `get_warp_matrix(..., x_offset_pix=...)` path, including the KA2 `-30 px` camera crop baseline; modeld now re-reads `DrivePathOffset` at ~1 Hz so changes apply live while driving without a restart, and `apply_parallel_output_shift` shifts published plan/lane lines.
- **App:** added **Lane Hug ◀ Left / Center / Right ▶** quick buttons in the Drive panel (`DriveHudScreen`, ±0.05 m steps) backed by `DrivePathOffset`; added `supportsDrivePathOffset` capability detection.
- **Compatibility cleanup:** hide the legacy `ConditionalExperimentalMode` quick chip/settings row when the connected firmware no longer advertises it (openpilot 1.0 Autospeed), and clear stale toggle state on reconnect.
- **Build/test:** `gradle -p /Users/muhammadfaiz/CustomAPP/kommuai-app testDebugUnitTest assembleDebug --offline` → `BUILD SUCCESSFUL`.

### Session 25 — 2026-12-24 — Phases 1–6 Implementation (`op10` + StarPilot-Inspired Plan)
- **Docs added:** `docs/OP10_COMPANION_REVIEW.md`, `docs/STARPILOT_FEATURE_ANALYSIS.md`, `docs/INTEGRATION_MASTER_PLAN.md` (explicitly excluding Sentry Mode and Model Manager).
- **Firmware (`kommuai-op10` / `op10_pre_release_2`, uncommitted):**
  - Phase 2 (`appbridged.py`): exposed `DisengageOnAccelerator`, `AlwaysOnDM`, `AlwaysOnDMLock` (read-only), `RecordAudio`, `ShowDebugInfo`, `NavigationEnabled`, `LongitudinalPersonality` (`0..2`), and `InitialCruiseSpeedKph` (`20..130`).
  - Phase 6 (`params_keys.h`, `curve_speed.py`, `longitudinal_planner.py`, `appbridged.py`, `test_curve_speed.py`): opt-in `CurveSpeedControllerEnabled` (default `0`) + `CurveSpeedMaxLatAccel` (`1.2..2.5`, default `1.8`), low-pass curvature filter, `>= 0.3 s` persistence, lane-change/blinker suppression, `MAX_DECEL_MPS2 = 1.5`, `MIN_SPEED_MPS = 7.0`. `py_compile` passed (run `test_curve_speed.py` inside the KA2 Python env with `numpy`).
- **App (`kommuai-app`, uncommitted):**
  - Phase 1/2/3A/6 UI (`Ka2Repository.kt`, `DriveHudScreen.kt`, `DeviceSettingsScreen.kt`, `BackupRestoreSection.kt`): `eventHistory` sheet, `personality` badge, `alertSize` banner scaling, camera height `h`, `lastNavPosition`, collapsible `navControl` debug strip, `FeaturesPackage` chips, `tncAccepted` button, Settings Search + Drive Profile Presets, and capability-gated Phase 2 & 6 controls.
  - Phase 3B/3C (`SteerLimitAlert.kt`, `MalaysiaOsmClient.kt`, `NavCoordinator.kt`, `SteerLimitAlertTest.kt`): `SteerAlertSensitivity` presets (`1.2` / `1.5` / `1.9 m/s²`, hard cap `2.4 m/s²`), `parseOsmMaxSpeedKph`, non-blocking 4s Overpass `fetchSpeedLimitKph`, unit tests.
  - Phase 4 & 5 (`ui/VideoReplayScreen.kt`, `auto/KommuCarAppService.kt`, `auto/KommuCarSession.kt`, `auto/KommuNavScreen.kt`, `res/xml/automotive_app_desc.xml`): Media3 ExoPlayer UI Replay with `±1 s` sync nudge + StarPort-lite Android Auto `CarAppService` (`NavigationTemplate`). Wired `media3` + `androidx.car.app` in `app/build.gradle.kts` and `AndroidManifest.xml`.
- **Verified:** `gradle -p /Users/muhammadfaiz/CustomAPP/kommuai-app testDebugUnitTest assembleDebug` → `BUILD SUCCESSFUL in 21s` (41 tasks, 0 errors).

### Session 26 — 2026-12-25 — DNGA DTC Reset Button + openpilot 1.0 Lead Fix
- **Lead car display fixed:** openpilot 1.0 renamed `radarState.LeadData.status` to `present`; KA2 appbridged was reading `status` and silently failing, so the Drive HUD never showed a lead vehicle. `extract_lead` now reads `present` (fallback `status`).
- **Clear Car Error Codes (DTC):** new parked-only button in Device Settings (`Clear Car Error Codes (DTC)`, confirm dialog) calls `clearDtc()` → KA2 `dtcReset`. KA2 rejects offroad/moving/engaged requests and streams `dtcResetError`; card broadcasts the DNGA `0x7DF` DTC clear frame for 2 s once queued. App parses `dtcResetError` / `supportsDtcReset`.
- **Verified:** `gradle -p /Users/muhammadfaiz/CustomAPP/kommuai-app testDebugUnitTest assembleDebug --offline` → `BUILD SUCCESSFUL`; APK at `app/build/outputs/apk/debug/app-debug.apk`.
- **Firmware side:** `op10_pre_release_2_release` `6bf064f94` on KA2 includes the checksum, lead, DTC-reset and updater fixes.

### Session 27 — 2026-12-25 — Drive HUD Low-Confidence Lane Line Fade
- **Root cause (KA2 `op10_pre_release_2_release` test drive):** on sharp/low-marking bends the 1.0 model's lane-line head returns near-straight fallback geometry with `laneLineProbs ≈ 0.00–0.02` while the e2e path/road edges still corner. The Drive HUD forced every lane line to a minimum `0.12` alpha, so those priors rendered as visible straight lanes next to the cornering blue path. RKNN modeld itself is healthy (20 Hz, 0 dropped frames, ~33 ms exec); same pattern appears in 10.1.2 and 1.0-tinygrad logs.
- **App (`DriveHudScreen.kt`):** added `laneLineAlpha(prob)` — lane lines below `0.15` probability are now hidden (previously `coerceIn(0.12, 1.0)`); confident lanes still fade with probability at `prob * 0.9`. Blue path ribbon untouched.
- **Test:** `app/src/test/java/com/kommu/companion/ui/LaneLineAlphaTest.kt` (low-prob hidden, proportional alpha/clamp).
- **Verified:** `gradle -p /Users/muhammadfaiz/CustomAPP/kommuai-app testDebugUnitTest assembleDebug` → `BUILD SUCCESSFUL`; `LaneLineAlphaTest` 2/2, `SteerLimitAlertTest` 8/8 passed; APK rebuilt at `app/build/outputs/apk/debug/app-debug.apk`.
- **Firmware:** no change this session — Option B stays (brand-based `steerSaturationThreshold` fallback already deployed); Option A capnp schema restore deferred (needs on-device scons/capnp rebuild on KA2's 3.6 GiB RAM / limited `/data`).

### Session 28 — 2026-12-25 — BLE Auto-Reconnect on Bluetooth Toggle + Saved-Device History Banner
- **Root cause:** `autoConnectLastDevice()` only ran once at app start, so launching with Bluetooth off left the app permanently disconnected; stale-address GATT connects also stalled with no scan fallback, and scanning required a manual row tap.
- **App (`ble/Ka2BleManager.kt`):** registers `BluetoothAdapter.ACTION_STATE_CHANGED` on the app context — fires auto-connect on `STATE_ON`, drops the link/cancels retries on `STATE_OFF` (permission-guarded). Auto-connect now falls back to a BLE scan after 8 s if the direct GATT connect stalls; any scan result matching the saved KA2 (address or advertised name) auto-connects. Retries bounded to 3 (direct → 8 s → 12 s scan → 5 s), then surfaces an error instead of scanning forever. Persists `last_ka2_name` next to `last_ka2_address` and exposes `savedDevice: StateFlow<SavedKa2Device?>`.
- **App (`ui/DeviceSettingsScreen.kt`):** "Last connected KA2" history banner in the BLE card (name/address + Connect, whole row tappable) when offline; "Last connected" badge on the matching scanned device row; manual "Scan KA2" now auto-connects to the saved device.
- **Verified:** `gradle assembleDebug` → `BUILD SUCCESSFUL`. Not tested against hardware/emulator (no device attached).

### Session 29 — 2026-12-25 — Terms/Training Button: Real KA2 State + Explanation + Confirmation
- **Problem:** the KA2 is Kommu's hardware, but its onboarding screen shows upstream openpilot text ("Welcome to openpilot … https://comma.ai/terms"); the app button gave no explanation, no confirmation and no visible feedback, and the true state was unreadable.
- **Firmware (`kommuai` `selfdrive/appbridged/appbridged.py`, `op10_pre_release_2`):** `send_settings_message()` now publishes `TermsAccepted` (`HasAcceptedTerms == terms_version`) and `TrainingCompleted` (`CompletedTrainingVersion == training_version`) alongside the other settings.
- **App (`ble/Ka2Repository.kt`):** `Ka2DeviceState.termsAccepted` / `trainingCompleted` (nullable — `null` means older firmware that does not report it), parsed from the settings stream.
- **App (`ui/DeviceSettingsScreen.kt`):** System & Maintenance shows the real onboarding state (green "Terms & Training accepted ✓" / "not accepted — KA2 shows its Terms & Training screen on boot" / "state unknown"); button hidden once accepted; the button opens a confirm dialog explaining that it marks KA2's Terms & Conditions (upstream openpilot agreement, comma.ai/terms) and the driver-monitoring Training Guide as complete, and that nothing leaves the device; a "Sent to KA2 — waiting for KA2 to confirm…" note appears until the state flips.
- **Verified:** `gradle assembleDebug` → `BUILD SUCCESSFUL`; `python3 -c ast.parse` on `appbridged.py` OK. Firmware change is local only — needs the `op10_pre_release_2_release` rebuild + KA2 update before the state readout appears.

### Session 30 — 2026-12-25 — Companion App: KA2 Alerts + OSM Speed Limit / Stop Sign Toggles
- **Why:** the new KA2 features from this session (green-light chime, lead-departing chime, sharp-curve alert + ceiling, OSM speed-limit controller, OSM stop-sign stops) had no UI, only `ka2_lat_tune.json` keys.
- **Device (`kommuai-op10` `op10_pre_release_2_release` `ca6b5c9e1`):** added `SharpCurveAlert` to `BOOL_KEYS` (`ka2_lat_tune.py`) and gated the sharp-curve chime on it in `selfdrived`; added `SharpCurveAlert` to the `saveConfig` accept-list in `appbridged` (it was missing, so the toggle would have silently no-op'd).
- **App (`Ka2Repository.kt`):** `Ka2DeviceState` gains `greenLightAlert`, `leadDepartingAlert`, `sharpCurveAlert`, `speedLimitControllerEnabled`, `speedLimitOffsetKph`, `stopSignStopsEnabled` + a `supportsX` capability flag per key (parsed with the existing `parseBoolParam` / `parseIntParam`, so string `"1"`/`"0"` from the fork store works).
- **App (`DeviceSettingsScreen.kt`):** new rows inside Driving & Navigation Toggles — five switches + speed-limit offset chips (-5 / 0 / +5 / +10) shown when SLC is on; each row has `OptionHelp` (ⓘ button + long-press dialog) explaining what it does and the before-off/after-on behavior. Writes go through `repo.saveConfig(mapOf(key to "1"|"0"))` because these keys live in KA2's fork JSON store, **not** the params registry (`setToggle` → `saveToggle` → `put_bool` would fail with `UnknownKeyName`). New `ForkToggleOption` private data class.
- **App (`BackupRestoreSection.kt`):** the six keys added to `KA2_PERSISTENT_BACKUP_KEYS` (shown in the export description).
- **Verified:** `gradle assembleDebug` → `BUILD SUCCESSFUL`; `gradle testDebugUnitTest` → `BUILD SUCCESSFUL`; on-device round trip of exactly what the app sends: `write_lat_tune({'SharpCurveAlert':'0','SpeedLimitOffsetKph':'25','StopSignStopsEnabled':'false'})` → `SharpCurveAlert='0'`, offset clamped `25 → 15`, `StopSignStopsEnabled='0'`, then restored to defaults; KA2 at `ca6b5c9e1`, `kommu` active.
- **Not verified:** no emulator/phone attached (`adb devices` empty), so the new rows were only type-checked/compiled — the toggles are capability-gated on the live settings snapshot, so they appear only when connected to a KA2 running `ca6b5c9e1` or newer. APK at `app/build/outputs/apk/debug/app-debug.apk`.

### Session 31 — 2026-12-26 — MADS Toggle + HUD Speed Cap + In-App Self-Test Screen
- **MADS toggle (`8e4b1765`):** `Ka2DeviceState.madsEnabled` (default **false**, unlike the other chime bools) + `supportsMadsEnabled`; new `ForkToggleOption` row "Keep Steering While Braking (MADS)" in `DeviceSettingsScreen` with ⓘ/long-press help (writes `MadsEnabled` `"1"`/`"0"` via `saveConfig`, hidden on older firmware); `MadsEnabled` added to `KA2_PERSISTENT_BACKUP_KEYS`. No UI claims steering works without ACC.
- **MADS braking indicator (`3af76839`, option 3+):** `DriveHudScreen` shows a `MADS · steering kept` chip while `madsEnabled && enabled && brakePressed` (uses the live `brakePressed` frame field from `3fdaf428b`; no firmware event change needed — `brakePressedOverride @111` still has an empty alert and never reaches `eventHistory`).
- **HUD speed limit / cap (`dadbaf10`):** `Ka2DriveState` gains `speedLimitKph`/`appliedCapKph`/`speedLimitActive`, parsed per frame in `parseSpeedLimitFrame()` and **cleared when absent** (firmware omits them when no OSM match or cap not binding). HUD centre block now shows `LIMIT <n>` + `CAP <n>` (green while capping) next to `MAX`, never implying the set speed changed.
- **Self-test screen (`5206aa83`):** new 5th bottom-nav tab **Test** (`MainActivity` → `ui/SelfTestScreen.kt`) with a live 1 Hz device snapshot (firmware commit/dirty, panda fw/faults/fault_status, safety mode, tx_blocked, controls_allowed, heartbeat, model backend + sha, models-loaded seconds, latest route) + T1–T6 cards from TOBETESTED.md (plain-language what/precondition chips/action buttons/live indicator/PASS-FAIL/notes) + report preview with **Copy report** (ClipboardManager) and **Share** (ACTION_SEND). `Ka2Repository` adds `Ka2DiagState` (`parseDiagMap`), live `controlsAllowed`/`pandaFaults`/`safetyTxBlocked`/`gasPressed`/`brakePressed`, and `runStopAnalysis()`. T1 (15 s timed pedal watch, auto-verdict) and T3 (12 s speed-cap watch) temporarily switch the BLE stream to `CHANNEL_VISUALISATION` and always switch back in `finally`. T2 toggles `MadsEnabled`, T4 checks `rknn` + sha `e075747c…`, T5 runs the stop analysis, T6 is the 6-item checklist. Results/notes/checklist persist in `kommu_selftest` SharedPreferences (`SelfTestStore.kt`) with a Reset button; every diag-dependent card degrades to an "update firmware" hint when `diag` is absent.
- **Docs (`44d7590d`):** `PROGRESS.md` §2 protocol reference + `AGENTS.md` §2 now document the fork settings store (`MadsEnabled` default `"0"`), the visualisation keys + omission rules, and the `diag` dict / `runStopAnalysis` command with their firmware commits.
- **Verified:** `gradle testDebugUnitTest assembleDebug --offline` → `BUILD SUCCESSFUL`; new `Ka2FrameParseTest` 5/5, `SelfTestReportTest` 3/3, plus existing `SteerLimitAlertTest` 8/8 and `LaneLineAlphaTest` 2/2. Release APK rebuilt without version bump (`app/build/outputs/apk/release/app-release.apk`, signed).
- **Not verified:** no KA2/phone attached in this session — the T1/T3 watches and the MADS chip were only type-checked against the documented frame shape (`3fdaf428b`), not exercised on hardware.

### Session 32 — 2026-12-26 — Parked Update Mode Pauses Offroad Shutdown (Debug Without Engine Running)
- **Why:** debugging parked required idling the engine so KA2's 12.2 V low-voltage + 5-min offroad shutdown did not power it off.
- **Firmware (`kommuai-op10` `op10_pre_release_2` `231e0e4f1`, `kommuai-rel` `op10_pre_release_2_release` `9700a3639`, deployed to KA2):** `power_monitoring.py` — `should_shutdown()` now skips all offroad shutdown causes (low voltage, `MAX_TIME_OFFROAD_S`, capacity ≤ 0) while `is_update_mode_active()` is true, but keeps `ForcePowerDown`, the normal ignition/in-car checks, and a new hard floor `PARK_HOLD_MIN_VOLTAGE_MV = 11.8e3`. `ka2_update_mode.py` — TTL bumped 15 → 30 min (`DEFAULT_TTL_S = 1800`). Hold is RAM-only (`/tmp`), auto-clears after 30 min, ~2 min after BLE disconnect (appbridged's 10 s touch loop stops), or reboot. Added `test_park_hold_pauses_shutdown` to `test_power_monitoring.py`.
- **App (`DeviceSettingsScreen.kt`):** Parked Update Mode banner + confirm dialog now state the offroad-shutdown pause and its limits (30 min / 2 min disconnect / 11.8 V floor). `DriveHudScreen.kt` also has the earlier uncommitted Drive path-offset local-state fix.
- **Firmware follow-ups (`af02435f2` / `3861f9c5d`):** the shutdown pause calls `is_update_mode_active()` without `UpdaterState` (a busy updater must not hold the device awake with no app connected — TTL + 2-min disconnect only) and logs `cloudlog.exception("park hold check failed")` instead of a silent `pass`; `test_max_time_offroad` fixed to set `car_voltage_mV = GOOD_VOLTAGE` (was failing since `ef2bd5a8e` raised the 12.2 V cutoff).
- **Verified:** pytest `test_power_monitoring.py` on the KA2 venv → **15 passed**; `py_compile` on all three firmware files; `kommu` active, no traceback; app `gradle assembleDebug` and `assembleRelease` → `BUILD SUCCESSFUL` (release APK signed, version unchanged).
- **Not verified:** the pause has not been exercised end-to-end on hardware (enter Parked Update Mode from the phone, engine off, >5 min parked) — unit-tested only.

### Session 33 — 2026-12-31 — Companion UI for the new KA2 lateral/longitudinal toggles
- **Why:** firmware additions this session introduced four new `ka2_lat_tune.json` keys with no app UI: `HighwaySmoothingLevel`, `LongJerkPct`, `LongFollowTimeS`, `LateralController`.
- **Device (`kommuai-rel` `7a87a01`):** `appbridged.py` saveConfig whitelist now pops `HighwaySmoothingLevel`, `LongJerkPct`, `LongFollowTimeS`, `LateralController` into `write_lat_tune()`; without it they fell through to Params and were dropped. `read_lat_tune()` already returned them.
- **App (`Ka2Repository.kt`):** `Ka2DeviceState` gains `highwaySmoothingLevel` (Int, default 0), `longJerkPct` (Int, default 100), `longFollowTimeS` (String, default "0" = personality default), `lateralController` (String, default "pid") + `supports*` capability flags (same `containsKey` pattern as the other fork keys).
- **App (`DeviceSettingsScreen.kt`):** new "KA2 lateral/longitudinal tuning" card below the DNGA block with four button rows: Highway Weave Smoothing (0 Off / 30 / 60 / 100), Longitudinal Jerk % (100 Stock / 50 / 150 / 200), Follow Time (Auto 0 / 1.25 / 1.45 / 1.75 s), Lateral Controller (`pid` stock / `torque` prototype, clearly marked EXPERIMENTAL). Writes go through `repo.saveConfig(mapOf(key to value))` and prompt "Reboot KA2 to apply?" (restart needed — modeld/kommu read these at start).
- **App (`BackupRestoreSection.kt`):** four keys added to `KA2_PERSISTENT_BACKUP_KEYS`.
- **Verified:** `gradle assembleDebug` → `BUILD SUCCESSFUL`; device round trip `write_lat_tune` → `HighwaySmoothingLevel=30, LongJerkPct=50, LongFollowTimeS=1.30, LateralController=torque`, clamps `/ 150→0, 999→100, 9→0, junk→pid`, then restored to defaults; KA2 at `7a87a01`, `kommu` active.
- **Not verified:** no phone/emulator attached — the new rows are only compiled/type-checked; they appear only when the KA2 reports those keys (all four are present on `7a87a01`).
