# AGENTS.md

Guide for coding agents working on **SmartCraft for OsmAnd** (`com.diaznet.osmandsmartcraft`).

## What this project is

A small single-module Android app (Kotlin, ~1300 LOC) that:

1. Connects over **Bluetooth LE** to a **Mercury Marine SmartCraft gateway** (the "VesselView Mobile" / VVM module on a boat engine).
2. Decodes the engine telemetry (RPM, temperatures, voltage, fuel, pressures, gear, engine hours).
3. Derives **fuel efficiency** from engine fuel flow and the phone's **GPS speed** over ground.
4. Pushes each value as a **custom map widget into OsmAnd / OsmAnd+** through OsmAnd's public **AIDL API**.

The app has one screen (settings/status/debug) and one foreground service that does all the work. There is no backend, no network, no database. User-facing docs: `README.md`. BLE protocol reference: `PROTOCOL.md` — read it before touching anything BLE related.

```
SmartCraft gateway ──BLE notify──▶ SmartCraftService ──▶ SmartCraftParser ──▶ OsmAndBridge ──AIDL──▶ OsmAnd widgets
                                    (foreground svc)      (bytes → data)       (format + push)
Phone GPS ──LocationManager──▶ SpeedProvider ──▶ SmartCraftService efficiency loop (1 s) ──▶ OsmAndBridge.updateEfficiency
        MainActivity ◀── polls static state every 500 ms ── SmartCraftService.companion
```

## Repository map

| Path | Purpose |
|---|---|
| `app/src/main/java/com/diaznet/osmandsmartcraft/MainActivity.kt` | Only UI. Start/stop button, auto-start, simulator toggle, OsmAnd target spinner (Auto/OsmAnd/OsmAnd+), unit buttons (with captions), tank capacity field, collapsible Diagnostics section (header click → `setDiagnosticsExpanded`, which also gates the 500 ms log refresh; it replaced the old "Show debug" switch) holding the file-logging toggle and the debug log with category filters, version + GitHub link. Handles runtime permissions. |
| `.../SmartCraftService.kt` | Foreground service (`connectedDevice|location` types). BLE scan → GATT connect → enable stream → subscribe notifications → parse → push to OsmAnd. Also: fuel-efficiency loop, simulator, staleness monitor, reconnect/backoff, wake lock, RSSI polling, notification, and the global debug logger. |
| `.../SmartCraftParser.kt` | `SmartCraftData` (immutable data class holding all metrics in SI-ish base units) and `SmartCraftParser` (UUID constants + stateful per-characteristic decode). Pure JVM — unit-testable. |
| `.../OsmAndBridge.kt` | Binds to OsmAnd's AIDL service, registers the 15 widgets, formats values with `UnitPrefs`, updates widgets, handles `DeadObjectException` by rebinding. Holds widget definitions (IDs, titles, icons). |
| `.../UnitPrefs.kt` | Thin wrapper over `SharedPreferences("smartcraft")` for units and OsmAnd target, plus the tank capacity, and `formatTemp/formatPressure/formatFlow/formatEfficiency/formatVolume/formatDistance` → `Pair<value, unitLabel>`. |
| `.../SpeedProvider.kt` | GPS speed over ground via `LocationManager.GPS_PROVIDER` (1 s updates, main looper, `LocationListenerCompat`). `currentSpeedKmh()` returns null if the last fix is older than 5 s. |
| `.../FuelEfficiency.kt` | Pure math: `kmPerLiter(flowLph, speedKmh)` (null below `MIN_SPEED_KMH` = 4 km/h or flow ≤ 0) and `convert(kmPerL, EfficiencyUnit)`. Unit-testable. |
| `.../FuelRange.kt` | Pure math: `litresRemaining(tankCapacityL, fuelLevelPct)` (null when capacity ≤ 0 or level < `MIN_LEVEL_PCT`), `rangeKm(litres, kmPerL)`, plus volume/distance conversions. Unit-testable. |
| `.../RollingAverage.kt` | Time-windowed mean used to smooth fuel flow and speed. Not thread-safe (only touched from the efficiency coroutine). Unit-testable. |
| `app/src/main/aidl/net/osmand/aidl/**` | Minimal hand-written copy of OsmAnd's AIDL interface (only what we need). |
| `app/src/main/java/net/osmand/aidl/mapwidget/*.java` | Hand-written Parcelables matching OsmAnd's wire format (`AMapWidget`, `Add/Update/RemoveMapWidgetParams`). |
| `app/src/main/res/layout/activity_main.xml` | Single screen: root `ScrollView` → vertical `LinearLayout` of panels (Status, Connection, Boat, Units, Diagnostics) backed by `res/drawable/section_bg.xml`, with the `SectionHeader`/`UnitCaption` styles from `res/values/themes.xml`. Dark theme colors hardcoded. **No child may use `layout_weight` for its height** (it is inside a `ScrollView`), which is why `debug_scroll` has a fixed 260dp height. Unit buttons set `textAllCaps="false"` so they read `kPa`/`L/h`, not `KPA`/`L/H`. |
| `app/src/test/.../SmartCraftParserTest.kt` | JUnit4 tests for parser decoding and state accumulation. |
| `app/src/test/.../UnitConversionTest.kt` | Checks conversion *formulas* only (duplicates math; does not call `UnitPrefs`). |
| `app/src/test/.../FuelEfficiencyTest.kt`, `FuelRangeTest.kt`, `RollingAverageTest.kt` | Efficiency calculation/conversions, fuel remaining/range, and averaging window. |
| `IDEAS.md` | Feature/metric backlog with code pointers. Not a roadmap; update the status table when an item ships. |
| `app/lint-baseline.xml` | Lint baseline; existing warnings are accepted. |
| `.github/workflows/ci.yml` | On push to `releasecandidate/**` and PRs to `main`: test → lint → assembleDebug → upload APK. |
| `.github/workflows/release.yml` | On tag `v*`: test → assembleRelease → sign (if secrets) → verify signing changed no zip offsets → GitHub Release. |
| `.github/dependabot.yml` | Monthly grouped updates for GitHub Actions only. The `gradle` ecosystem is deliberately excluded — see `IDEAS.md` item 30. |
| `assets/` | README media only (not Android assets). |
| `fastlane/metadata/android/en-US/` | F-Droid store listing: title, descriptions, icon, screenshots, `changelogs/<versionCode>.txt`. |
| `LICENSE`, `NOTICE` | Apache-2.0; NOTICE carries the required attribution, OsmAnd AIDL interop note and trademark disclaimer. |
| `.trail/` | Code-context graph for the `trail` tool: `learnings/` is committed, `cache/` is gitignored (rebuild with `trail build`). See "Agent tooling" below. |
| `opencode.json` | Registers trail's MCP server for OpenCode. |
| `icons_list.txt`, `local.properties` (gitignored) | Leftover investigation output / local SDK path. Not part of the build. |

## Build, test, run

- Toolchain: Gradle 8.11 wrapper, AGP 8.7.3, Kotlin 2.0.21, Java/Kotlin target 17 (CI runs JDK 21). `compileSdk`/`targetSdk` 34, `minSdk` 26.
- Commands (use `./gradlew` on bash, `.\gradlew.bat` on Windows PowerShell):
  - `./gradlew test` — unit tests (JVM only, no device needed).
  - `./gradlew lint` — non-fatal (`abortOnError = false`), but keep it clean vs. the baseline.
  - `./gradlew assembleDebug` — APK in `app/build/outputs/apk/debug/`.
  - `./gradlew assembleRelease` — minified (R8) unsigned APK; signing happens only in CI.
- No instrumented tests exist (`androidTest` deps are declared but there is no source set).
- To exercise the app without a boat, enable **Simulator mode** in the UI: it generates sine-wave data (including a simulated 10–40 km/h speed for the efficiency widget; GPS is not used) once per second and pushes it to OsmAnd (still needs OsmAnd installed; data is only pushed once OsmAnd is bound).
- Device testing: `./gradlew installDebug` installs on the connected device/emulator (Gradle finds `adb` via `local.properties`; `adb` is at `<sdk>/platform-tools/adb` and may not be on PATH). Launch with `adb shell am start -n com.diaznet.osmandsmartcraft/.MainActivity`. Then in the app: Simulator mode → Start; in OsmAnd: Menu → Configure Screen → enable the SmartCraft widgets.
  - `[AIDL] OsmAnd accepted 0/15 widgets … retrying` means OsmAnd rejected registration; it is retried every 5 s and normally succeeds once OsmAnd's map screen has been opened at least once for that app ID. Persistent `updateWidget(...)=false` after `Registered 15 widgets` means OsmAnd isn't fully initialized (e.g. it is crash-looping) — check that OsmAnd runs on its own before debugging this app.
  - A debug build installs as `com.diaznet.osmandsmartcraft.debug` (`applicationIdSuffix`, label "SmartCraft (debug)") so it can sit next to a release-signed install; without it, `installDebug` fails with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`. OsmAnd treats it as a separate connected app, so the first registration needs OsmAnd's map open. Run only one of the two builds at a time — they share widget IDs.
  - **OsmAnd is unreliable on emulators.** Observed on a Pixel Tablet API 35 AVD with `ro.hardware.egl=emulation`: OsmAnd 5.4.6 crashes with SIGSEGV in `OpenGLThread` (unbounded recursion in `GPUAPI_OpenGL::ProgramVariablesLookupContext::lookupLocation`), and OsmAnd+ with SIGILL at startup — both with this app stopped. Prefer a physical phone (also required for BLE), or change the AVD graphics mode / use a phone API 34 image. Crash logs: `adb logcat -b crash`.
  - An older build with a different app ID (`com.smartcraft.osmand`) may exist on test devices; it also pushes widgets to OsmAnd — uninstall it to avoid confusion. It shows the label "SmartCraft OsmAnd"; the current app is labelled "SmartCraft for OsmAnd" and shows `v<versionName>` at the bottom of its screen.
  - Real GPS without a boat: disable simulator; efficiency stays `--` without engine data (expected), but the log should show `GPS speed updates started`. Emulator location routes (Extended controls → Location) can feed speed.
- Diagnostics: the in-app debug panel shows the last 200 log lines; "Log to file" writes `smartcraft_log_<ts>.txt` into `getExternalFilesDir(null)` (`/sdcard/Android/data/com.diaznet.osmandsmartcraft/files/`). Logcat tag: `SmartCraftService`.

### Versioning (important)

The release version lives in **`gradle.properties`** (`appVersionName=X.Y.Z`, `appVersionCode` = X×10000 + Y×100 + Z). It must be a literal there because F-Droid's update checker reads it with a regex (`UpdateCheckData`), it can't run Gradle code.
- `versionCode` = `appVersionCode`, always.
- `versionName` = `appVersionName` on the exact tag `vX.Y.Z` or a detached checkout (F-Droid builds, CI tag builds); otherwise a suffix from the branch: `release*` (incl. `releasecandidate/`) → `-rc`, `hotfix*` → `-fix`, anything else → `-dev`.
- `release.yml` fails if the tag doesn't equal `v$appVersionName` or `appVersionCode` doesn't match the formula.
- When starting a release, bump both properties and add `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`. Don't compute versions from commit count again.

### Branching / release flow

- Work happens on `releasecandidate/vX.Y.Z` branches (CI runs on push), merged into `main` via PR.
- Release = bump `gradle.properties` + changelog, then push tag `vX.Y.Z` on `main`. Existing tags: v1.0.1–v1.0.3 (they used commit-count versionCodes ≤ 6; 1.0.4 = 10004).
- **F-Droid submission pending.** Submitted 2026-12-22 as [fdroiddata!63661](https://gitlab.com/fdroid/fdroiddata/-/merge_requests/63661) (`metadata/com.diaznet.osmandsmartcraft.yml`, reproducible build against our own signing key, `UpdateCheckMode: HTTP` reading `gradle.properties`). Labelled `New App` / `reproducible-builds` / `review-requested` and queued for testing; the maintainers warn the queue is long. Until it is merged, releases reach users as signed APKs from GitHub Releases. Keep the build free of proprietary dependencies and network access so inclusion stays possible.
  - **While the MR is open, every new release must also be pushed to the MR** (maintainer request): update `versionName`, `versionCode`, the full `commit` hash, `CurrentVersion` and `CurrentVersionCode` in the fork branch `com.diaznet.osmandsmartcraft` of `gitlab.com/diaznet/fdroiddata`, then trigger a pipeline (`glab api --method POST "projects/36528/merge_requests/63661/pipelines"`). Only the latest version may be listed. After it is merged, `AutoUpdateMode: Version v%v` picks up new tags by itself and no MR is needed.
  - Two traps when editing that metadata: **do not run `fdroid rewritemeta` from the pip release** — it is older than the version fdroiddata CI pins and *unfolds* the long `Binaries` and `UpdateCheckData` values, which CI then rejects; they must stay folded onto an indented continuation line, trailing space after the colon included (`fdroid lint` warns about that trailing space, harmlessly). And `git push` to the fork needs glab's credentials: `git config credential."https://gitlab.com".helper "!glab auth git-credential"`.
- Release signing uses secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_PASSWORD` and variable `KEY_ALIAS`; if absent, only the unsigned APK is released.
- **Never sign without `--alignment-preserved true`.** `apksigner sign --out` otherwise re-aligns the zip (every entry shifts 8–12 bytes), so the published APK differs from a source build by more than the signature and F-Droid's reproducible-build check fails with `CHUNKED_SHA256 digest mismatch` — this is what broke the 1.1.0 submission. `release.yml` has a guard step that compares the signed APK's entry offsets against the unsigned one and fails the release if signing ever changes the layout again. To reproduce F-Droid's check locally: `pip install fdroidserver apksigcopier`, then `apksigcopier.do_copy(signed, unsigned, out, v1_only=None, exclude=apksigcopier.exclude_meta)` followed by `apksigner verify out`.

## How it works (runtime flow)

### Startup
1. `MainActivity.onCreate` loads prefs, wires UI; if *auto-start* is on and permissions are granted, starts the service. Permissions requested: `ACCESS_FINE_LOCATION`, plus `BLUETOOTH_SCAN`/`BLUETOOTH_CONNECT` (API 31+) and `POST_NOTIFICATIONS` (API 33+).
2. `SmartCraftService.onStartCommand` → `startForegroundWithTypes()` (`connectedDevice`, plus `location` only if `ACCESS_FINE_LOCATION` is granted — claiming it without permission throws on API 34) → `OsmAndBridge.connect()` → launches a 1 s loop mirroring `osmAndBridge.isOsmAndConnected()` into the static `osmAndConnected`. Returns `START_STICKY`.
3. Simulator mode → `startSimulator()`. Otherwise → wake lock, `speedProvider.start()`, `startBleScan()`, `startStalenessMonitor()`. In both modes → `startEfficiencyMonitor()`.

### BLE pipeline (`SmartCraftService`)
1. **Scan** unfiltered, `SCAN_MODE_LOW_LATENCY`. Match device whose name equals `"VVM_" + address without colons`. Stop scan, record RSSI, `connectGatt(autoConnect = true)`.
2. **Connected** → `discoverServices()`.
3. **Services discovered** → write `0x0D 0x01` to Module Service char `00000001-…-ec55f9f5b963` to enable the data stream.
4. **onCharacteristicWrite** (for that char) → start subscription chain.
5. **Subscription chain**: for each of the 12 data UUIDs in `dataCharUuids`, `setCharacteristicNotification` + write CCCD `0x2902`; the next one is triggered from `onDescriptorWrite` (Android allows only one outstanding GATT op). When done → status `Receiving`, start RSSI polling every 5 s.
6. **onCharacteristicChanged** → update `lastDataTimestamp`, log hex under `[DATA]`, `parser.parseCharacteristic(uuid, bytes)`, `osmAndBridge.updateData(parsed)` (every notification pushes all 12 engine widgets; the efficiency, fuel-remaining and range widgets have their own 1 s loop).
7. **Staleness**: every 2 s, if no data for 10 s → `pushStale()` sets all widgets to `--`.
8. **Disconnect**: `scheduleReconnect` — for status `0` (success), `8` (timeout) or `19` (remote terminated) with a known device, rely on GATT `autoConnect` ("Waiting for gateway"). Otherwise close GATT and rescan with exponential backoff 3s → 6s → 12s → 24s (cap 30 s); `reconnectAttempt` resets on connect.

### Fuel efficiency (derived metric)
- `startEfficiencyMonitor()` runs every 1 s: if engine data is fresh (simulator, or last BLE data ≤ 10 s ago) it samples `latestData.fuelFlowLph` into a 10 s `RollingAverage`; it samples the GPS speed (or `simSpeedKmh` in simulator) into another. Then `FuelEfficiency.kmPerLiter(avgFlow, avgSpeed)` → `osmAndBridge.updateEfficiency()`. Logs a `[DATA] Efficiency: …` line every 10 s.
- Sampling on a timer (not per notification) keeps the average valid if the gateway only notifies on value change, and lets values age out naturally when BLE or GPS drops.
- Result is `null` → widget shows `--` when speed < 4 km/h (~2 kn), no GPS fix within 5 s, or flow ≤ 0.
- Base unit km/L; display unit from `UnitPrefs.efficiencyUnit` (default **km/L**; also L/100km, NM/L, L/NM, US mpg), cycled by the efficiency button in `MainActivity`.
- `latestData` is set from `parser.parseCharacteristic` in BLE mode and from the generated data in simulator mode. Efficiency is not part of `SmartCraftData` and is not pushed by `updateData()`.
- Accuracy depends on the fuel flow conversion (`raw / 100000 m³/h`), which has not been validated against a reference gauge. This affects the range widget too.

### Fuel remaining and range (derived metrics)
- Pushed from the same 1 s loop via `osmAndBridge.updateFuelRemainingAndRange(fuelLevelPct, cruiseAvgKmPerL)`, not from `updateData()` — they are derived, and `updateData` fires on every notification (~12/s).
- `UnitPrefs.tankCapacityL` (pref `tank_capacity_l`, litres, 0 = unset) is entered in the UI. Capacity 0 or a tank level below `FuelRange.MIN_LEVEL_PCT` (0.1 %) → `--`; 0 % is treated as "no reading yet" rather than an empty tank, because every `SmartCraftData` field defaults to 0.
- The fuel level is only passed when engine data is fresh (same `STALE_TIMEOUT_MS` check as the efficiency), otherwise `--`.
- Range uses a **separate 5 min `RollingAverage` (`CRUISE_WINDOW_MS`) of valid km/L samples**, not the instantaneous efficiency, so it does not blank out every time speed drops below `MIN_SPEED_KMH`.
- **Volume and distance units are derived, not stored**: `UnitPrefs.volumeUnit` follows `flowUnit` (GPH → US gal) and `UnitPrefs.distanceUnit` follows `efficiencyUnit` (NM/L & L/NM → NM, mpg → mi, else km). Adding a dedicated pref would need new UI; this keeps the units row unchanged.
- The tank capacity field in `MainActivity` stores litres but displays gallons when the flow unit does, so `renderTankCapacity()` re-runs from `updateUnitButtonLabels()`; `suppressTankWatcher` prevents the `TextWatcher` from writing back while the field is being re-rendered.

### Protocol decoding (`SmartCraftParser`)
Every characteristic value is **UInt16 little-endian at byte offset 2**; payloads shorter than 4 bytes decode to 0. The parser keeps a running `SmartCraftData` and returns a `copy()` with one field updated. Unknown UUIDs leave state unchanged. UUID comparison is on the lowercased string.

| Field | UUID suffix | Conversion |
|---|---|---|
| `rpm` | `0102` | raw |
| `coolantTempC` | `0103` | raw °C |
| `voltageV` | `0104` | raw / 1000 |
| `fuelUsed` | `0105` | raw (unit unknown) |
| `runtimeMin` | `0106` | raw minutes |
| `fuelFlowLph` | `0107` | raw / 100000 m³/h × 1000 → L/h |
| `fuelLevelPct` | `0108` | raw / 100 |
| `gear` | `0109` | raw (encoding uncertain; 0=N,1=F,2=R assumed in UI) |
| `oilPressureKpa` | `010a` | raw / 100 |
| `blockPressureKpa` | `010b` | raw / 100 |
| `oilTempC` | `010c` | raw °C |
| `seawaterTempC` | `010d` | raw °C |

Full UUID pattern: `0000XXXX-0000-1000-8000-ec55f9f5b963`. Channels `010e`–`0110` are unknown and not subscribed. See `PROTOCOL.md` for services, RE notes, and open questions.

### OsmAnd integration (`OsmAndBridge`)
- Target package: `net.osmand` (free) or `net.osmand.plus`; **Auto** prefers OsmAnd+ if installed. Resolved at `connect()` time only — changing the spinner while running takes effect on the next service start. `MainActivity` duplicates the same resolution logic for the "Open OsmAnd" link and labels.
- Binds explicitly to component `<pkg>/net.osmand.aidl.OsmandAidlService`, falling back to implicit action `net.osmand.aidl.OsmandAidlService` + `setPackage`. The manifest `<queries>` block is required for package visibility on API 30+.
- On bind: for each widget, `removeMapWidget` then `addMapWidget` with text `--` and `order = index + 1`. Users must still enable widgets in OsmAnd (Configure Screen).
- **Registration is retried.** `registerWidgets()` returns whether OsmAnd accepted all of them and sets `widgetsRegistered`; the service calls `ensureWidgetsRegistered()` every 5 s (`REGISTRATION_RETRY_TICKS`) until it sticks. OsmAnd rejects registration from a package it has not registered as a connected app yet, and binding with `BIND_AUTO_CREATE` only spawns its process — so without the retry, a service started before OsmAnd's map was ever opened stays broken for the whole session and every `updateMapWidget` returns false. `widgetsRegistered` resets in `connect()`, `disconnect()`, `onServiceDisconnected` and on `DeadObjectException`.
- `updateData` formats values via `UnitPrefs` (read live from prefs each call, so unit changes apply immediately) and calls `updateMapWidget` for the 12 engine widgets (the efficiency widget, order 13, via `updateEfficiency`, and fuel remaining + range, orders 14–15, via `updateFuelRemainingAndRange`, are pushed separately from the 1 s loop). The unit label is sent in the widget `description` field. Runtime is shown as integer hours (`runtimeMin / 60`).
- `DeadObjectException` on update → mark disconnected, unbind, `connect()` again.
- On service destroy → remove widgets and unbind.
- Icons are OsmAnd's built-in OBD drawables (`widget_obd_*_day/_night`), referenced by name — they must exist inside OsmAnd, not this app.
- **Derived flag.** `WidgetDef.derived` (default `false`) is `true` for exactly `smartcraft_fuel_efficiency`, `smartcraft_fuel_remaining` and `smartcraft_range`. Both places that build an `AMapWidget` (`registerWidgets()` and `updateWidget()`) pass the title through `OsmAndBridge.menuTitle(title, derived)` (adds ` (est.)`) and the text through `OsmAndBridge.displayText(text, derived)` (adds a `·` middle-dot prefix, U+00B7). `displayText` never prefixes `--` or blank text, so stale/unavailable shows `--`, never `·--`. Both helpers are pure companion functions (tested in `OsmAndBridgeFormattingTest`). Titles are not persisted keys, so this does not affect widget IDs; the `description` (unit label) is unchanged. Mark any new calculated widget `derived = true`.
- `connectAndRun()` and `clearAllWidgets()` are currently unused.

Widget IDs (stable — OsmAnd persists user widget visibility by ID, so **do not rename**):
`smartcraft_rpm, smartcraft_temp, smartcraft_voltage, smartcraft_fuel_flow, smartcraft_fuel_level, smartcraft_oil_pressure, smartcraft_runtime, smartcraft_fuel_used, smartcraft_gear, smartcraft_block_pressure, smartcraft_oil_temp, smartcraft_seawater_temp, smartcraft_fuel_efficiency, smartcraft_fuel_remaining, smartcraft_range`.

Always **append** new widgets: `order` is derived from the position in `widgetDefs`, so inserting in the middle renumbers existing widgets.

### Shared state between Activity and Service
There is no binding/IPC between them. `SmartCraftService.companion` holds `@Volatile` static fields (`isRunning`, `simulatorMode`, `osmAndConnected`, `bleStatus`, `bleDeviceName`, `bleRssi`, `fileLogging`) and the `debugLog` list (guard with `synchronized(debugLog)`). `MainActivity` polls these every 500 ms while resumed. `bleStatus` strings (`Receiving`, `Connected`, `Scanning`, `Connecting`, …) are matched literally in `MainActivity.updateUi()` for coloring — keep them in sync.

Logging: always use `SmartCraftService.log(category, msg)` with one of the categories **`BLE`, `AIDL`, `SIM`, `DATA`** — the UI filters rely on the `[CATEGORY]` substring.

### Preferences (`SharedPreferences` file `"smartcraft"`)
| Key | Values | Owner |
|---|---|---|
| `auto_start` | bool | MainActivity |
| `simulator` | bool | MainActivity (mirrored into `SmartCraftService.simulatorMode`) |
| `temp_unit` | `"C"` / `"F"` | UnitPrefs |
| `pressure_unit` | `"kPa"` / `"bar"` / `"PSI"` | UnitPrefs |
| `flow_unit` | `"Lph"` / `"GPH"` | UnitPrefs |
| `osmand_target` | `"auto"` / `"osmand"` / `"osmand_plus"` | UnitPrefs |
| `efficiency_unit` | `"km/L"` (default) / `"L/100km"` / `"NM/L"` / `"L/NM"` / `"mpg"` (= `EfficiencyUnit.label`) | UnitPrefs |
| `tank_capacity_l` | float litres, `0f` = unset | UnitPrefs |

Changing stored string values breaks existing installs — add migration if needed.

## Critical invariants / gotchas

- **AIDL method order is the wire protocol.** `IOsmAndAidlInterface.aidl` must declare methods in the same order as OsmAnd's real interface, because transaction codes are sequential. The first three (`addMapMarker`, `removeMapMarker`, `updateMapMarker`) are placeholders that reuse widget param types just to occupy codes 1–3 — **never call them**. To use another OsmAnd API method, you must add every preceding method from OsmAnd's `IOsmAndAidlInterface` in exact order.
- **Parcelable field order must match OsmAnd's** `AMapWidget` exactly (`id, menuIconName, menuTitle, lightIconName, darkIconName, text, description, order, intentOnClick`). Package names `net.osmand.aidl.*` must not change. ProGuard keeps `net.osmand.aidl.**` — keep that rule.
- **GATT operations must be serialized.** Don't issue a new write/read while another is pending; chain via callbacks as done now. Known weakness: if a data characteristic or its CCCD is missing, `subscribeNext` writes nothing, so no `onDescriptorWrite` arrives and the chain stalls silently.
- `startRssiPolling()` launches a new coroutine every time the subscription chain completes (i.e. on each reconnect) without cancelling the previous one.
- Deprecated BLE APIs are used (`characteristic.value =`, `writeCharacteristic(char)`, `writeDescriptor(desc)`, `onCharacteristicChanged(gatt, char)`), fine at targetSdk 34 but would need the API 33 overloads when modernized. The service is `@SuppressLint("MissingPermission")`; permissions are checked in the Activity.
- Staleness monitor, wake lock and GPS only run in BLE mode, not simulator mode. `pushStale()` also blanks the efficiency widget; the efficiency loop then keeps it `--` once the 10 s flow window empties.
- Manifest declares `FOREGROUND_SERVICE_LOCATION` and `android.hardware.location.gps` (`required=false`). No background-location permission is needed because the service is started from the foreground activity after `ACCESS_FINE_LOCATION` is granted.
- Renaming an `EfficiencyUnit.label` changes the stored pref value — treat labels as persisted data.
- Parser reads only 16 bits; `PROTOCOL.md` notes gear may be a larger/3-byte payload and fuel-used unit is unknown. Update `PROTOCOL.md` together with parser changes.
- UI strings are hardcoded in Kotlin/XML (no `strings.xml` localization, no ViewBinding, framework `Switch` widgets) — match this style unless doing a deliberate refactor.
- `README.md` widget table, `PROTOCOL.md` status column, `widgetDefs` in `OsmAndBridge`, `dataCharUuids` in the service, and the simulator's `SmartCraftData` must all be updated together when adding a metric.

## Adding a new metric (checklist)

For a BLE-sourced metric (for a derived one, follow the fuel-efficiency pattern instead: pure calc object + own update method in `OsmAndBridge` + loop in the service):

1. `SmartCraftParser`: add UUID constant, field on `SmartCraftData` (base unit), `when` branch with conversion.
2. `SmartCraftService.dataCharUuids`: add the UUID (subscription order).
3. `SmartCraftService.startSimulator`: generate a plausible value.
4. `OsmAndBridge.widgetDefs`: add `WidgetDef` (new stable ID, title, OsmAnd `widget_obd_*` icon names) and an `updateWidget(...)` line in `updateData`. The `order` passed there must equal the def's position in `widgetDefs` + 1 (that's what `registerWidgets`/`pushStale` use). Appending after `smartcraft_range` gives 16; add unit formatting to `UnitPrefs` if applicable.
5. Tests in `SmartCraftParserTest`; update `README.md` and `PROTOCOL.md`.
6. `./gradlew test lint assembleDebug`.

## Agent tooling (trail)

The repo is indexed by [trail](https://www.npmjs.com/package/@trailhq/trail-code) (formerly published as `graft`): the graph cache lives in `.trail/cache/` (gitignored, rebuild with `trail build`), and `.trail/learnings/` (committed) records what past sessions decided or ruled out. OpenCode starts its MCP server from `opencode.json` (`trail mcp`). Commands are in the "Trail" section at the end of this file.

The codebase is small enough (8 Kotlin files) that reading files directly is also fine.

## Conventions

- Kotlin, 4-space indent, compact one-line functions are common; comments are sparse. Java only for the AIDL Parcelables.
- Commit messages: short imperative summaries (e.g. "Add OsmAnd+ support with auto-detect, version display, GitHub link").
- Keep changes dependency-light (currently only core-ktx, appcompat, coroutines).

<!-- trail:start -->
## Trail — repo context graph

This repo is indexed in `.trail/cache/`: small linked markdown nodes that explain each
system and carry exact file:line spans, kept in sync with the code through git.

For ANY task here — understanding how something works, finding where code lives,
or scoping a change — get context from the graph before grepping or opening
source files. Re-ask freely (it's cheap) and reuse literal identifiers you
already have (symbol, error string, file name) as the query. New to this repo?
Run `trail map` first — a token-budgeted orientation (dir clusters, hubs,
hotspots), no LLM, no key.

- Run `trail ask "<your question>" --source` → ranked nodes with the relevant
  code spans inlined (each hit's ≤8-line crux by default; `--full` for whole
  definitions when the crux isn't enough). Match the tool to the task shape:
  for understanding or editing, the top node IS the answer — cite its
  `covers:` file:line spans and edit straight from `--source`. For
  exhaustive tasks ("every occurrence / every caller of this pattern"), ranked
  results are top-N, not complete — run `trail grep "<literal>"` instead
  (exhaustive over indexed files, grouped by enclosing symbol), falling back
  to raw `grep -rn` only for unindexed files.
- `trail skeleton <file>` → every definition's signature + span, ~10× cheaper
  than reading the file; use it to skim an API surface.
- `trail callers <symbol>` gives precomputed, exact edges — who calls this.
  Add `--direction out` for what it calls, or `--depth N` to walk
  transitively for the full blast radius. For structural questions, skip
  ranking and use this directly.
- Or browse: `.trail/cache/INDEX.md` lists every node; follow the links.
- Monorepos and folders of multiple repos rank fairly across sub-projects —
  hits carry `[scope/]` labels naming which one they're from. Narrow with
  `trail ask "<task>" --in <scope>/` once you know where you're working.

If a returned span is truncated ("+N more lines"), open the file at that exact
range before finalizing. Only open source files when a node genuinely lacks a
needed detail, and then at the exact file:line the node points to — never
re-read whole files.

After big code changes, refresh the graph with `trail build` (deterministic,
no API key, $0).
<!-- trail:end -->
