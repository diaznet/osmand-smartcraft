# Ideas / backlog

Feature and metric backlog for SmartCraft for OsmAnd. Not a roadmap — nothing here is
committed to. Items are grouped by value-per-effort and carry pointers into the code so
they can be picked up without re-deriving the context.

Status legend: **planned** = agreed and scheduled, **open** = idea only.

## Planned

| # | Item | Status |
|---|---|---|
| A | Fuel remaining (litres) + range remaining | **done, v1.1.0** (`FuelRange.kt`) |
| B | Trip computer (fuel, distance, averages, maxima) | planned, **v1.2.0** — design below |
| C | Channel discovery mode + raw payload logging | planned, v1.3.0 — needs the boat to validate |

Phase B is specified below. Everything after it is still open.

## Phase B — Trip computer (v1.2.0, planned)

Version bookkeeping: `appVersionName=1.2.0`, `appVersionCode=10200`, changelog
`fastlane/metadata/android/en-US/changelogs/10200.txt`. Assumes v1.1.0 is committed first.

### `TripRecorder.kt` — pure Kotlin, no Android imports

```kotlin
class TripRecorder {
    data class Trip(
        val startedAtMs: Long, val engineRunMs: Long, val movingMs: Long,
        val fuelL: Float, val distanceKm: Float,
        val avgFlowLph: Float?, val avgSpeedKmh: Float?, val avgKmPerL: Float?,
        val maxRpm: Int, val maxCoolantC: Float, val maxSpeedKmh: Float,
    )
    fun sample(nowMs: Long, flowLph: Float?, speedKmh: Float?, rpm: Int?, coolantC: Float?)
    fun snapshot(): Trip
    fun reset(nowMs: Long)
    fun state(): TripState          // plain longs/floats, for persistence
    fun restore(state: TripState)
}
```

- Rectangular integration over the 1 s ticks: `fuelL += flow·dt`, `distanceKm += speed·dt`.
  Integrating the flow channel sidesteps the unknown-unit `fuelUsed` channel (item 14).
- Averages are derived on read from the totals (`avgKmPerL = distanceKm / fuelL`), so there
  are no extra accumulators and the figures cannot drift apart.
- **`dt` must be clamped** (`MAX_SAMPLE_GAP_MS`, 10 s, matching `STALE_TIMEOUT_MS`). The loop
  samples `SystemClock.elapsedRealtime()`, which keeps running through doze, and the service
  can be killed and restarted — without the clamp one overnight gap adds a phantom leg at the
  last known speed. This is the one detail that makes or breaks the numbers.
- `engineRunMs` accrues only while `rpm > 0`; `movingMs` only above
  `FuelEfficiency.MIN_SPEED_KMH`, so duration means engine hours and the average speed is not
  dragged down by drifting at anchor.

### Wiring

Hooks into the **existing 1 s loop** in `SmartCraftService.startEfficiencyMonitor()` — no new
timer, no new GPS listener, everything it needs is already in scope:

```kotlin
trip.sample(now,
    flowLph  = if (engineFresh) latestData.fuelFlowLph else null,
    speedKmh = speed,                       // raw tick speed, not the 10 s average
    rpm      = if (engineFresh) latestData.rpm else null,
    coolantC = if (engineFresh) latestData.coolantTempC else null)
```

Raw per-tick speed on purpose: integrating an already-smoothed average double-filters the
distance.

Persistence lives in a thin `TripStore(context)` so `TripRecorder` stays pure — `trip_*` keys
in the same `"smartcraft"` prefs, flushed every 10 s from the loop and in `onDestroy()`. Worst
case a kill loses 10 s of integration.

### Widgets — 3, appended (orders 16–18)

| Order | ID | Title |
|---|---|---|
| 16 | `smartcraft_trip_distance` | Trip Distance (est.) |
| 17 | `smartcraft_trip_fuel` | Trip Fuel (est.) |
| 18 | `smartcraft_trip_efficiency` | Trip Efficiency (est.) |

Duration and the maxima stay in-app only — OsmAnd has its own trip recording for time, and at
18 widgets the Configure Screen list is the real constraint (see item 18, widget picker).

Fold in a **`derived: Boolean` flag on `WidgetDef`** in the same release: one flag drives both
the `(est.)` title suffix and a `·` prefix on the value, covering efficiency, fuel remaining,
range and the three trip widgets. Widget titles are not persisted keys (IDs are), so renaming
them is safe.

### In-app

`@Volatile var tripSnapshot` on `SmartCraftService.companion`, rendered by the existing 500 ms
`MainActivity` poll:

> Trip: 12.4 NM · 8.3 L · 1.49 NM/L · 1h 48m
> max 4200 rpm · 84 °C · 23.4 kn

Plus a **Reset trip** button with a confirmation dialog (plain `AlertDialog`, no new deps) —
one stray tap otherwise wipes a season.

### Tests — `TripRecorderTest`

1 h at 10 L/h and 20 km/h → 10 L / 20 km / 2 km/L; gaps beyond the clamp ignored; null flow or
speed skipped; `engineRunMs` only while RPM > 0; maxima; `state()`/`restore()` round-trip;
`reset()`.

### Open decisions

1. **Distance from speed integration** (recommended — no second listener, immune to position
   jitter, consistent with the efficiency widget) vs. `Location.distanceTo` deltas. Integration
   under-reads when GPS drops; document rather than fix.
2. **Simulator mode does not persist the trip** (recommended) — accumulate in memory so the
   widgets show something, but never write `trip_*`, so couch testing cannot corrupt real
   numbers.
3. 3 widgets as above, 4 with duration, or build the widget picker first.
4. **Manual reset only** — auto-detecting a refuel from a fuel-level jump is fragile; stays an
   idea, not scope.

### Order of work

`derived` flag → `TripRecorder` + tests → `TripStore` + service wiring → UI + reset → docs
(`README.md`, `AGENTS.md`, changelog, `gradle.properties`) → build, install, verify in
simulator on a device.

## Derived metrics (no protocol risk)

These need no new BLE channels — only data already received plus GPS. All of them fit the
existing pure-math pattern (`FuelEfficiency.kt`, `RollingAverage.kt`) and stay unit-testable.

### 1. Efficiency advisor / best-cruise finder — *high value*
Bin km/L by RPM (e.g. 200-RPM buckets) over a run, keep a rolling best, and show
"best NM/L at ~3200 RPM" plus a live ↑/↓ delta against the best bucket. Finding the most
economical cruise RPM is the headline feature of commercial engine displays, and both
inputs (fuel flow, GPS speed) are already sampled once per second in
`SmartCraftService.startEfficiencyMonitor()`.

### 2. Alarm thresholds + notification — *safety relevant*
User-settable limits for coolant/oil temperature high, oil pressure low, voltage low/high,
fuel level low. AIDL widgets carry text only (no colour), so signal alarms as a `!!` prefix
in the widget text plus a high-priority notification with vibration. Add an `ALARM` log
category (the debug panel filters on the `[CATEGORY]` substring, so this needs a new filter
switch in `MainActivity`).

### 3. Maintenance counters
Store "engine hours at last service" plus an interval (e.g. 100 h) → "service due in X h".
Pure prefs + arithmetic on `runtimeMin`. Blocked in practice by idea 12 (engine-hours width).

### 4. Session maxima / post-run summary
Peak RPM, max coolant temp, max speed, idle time, time in gear. Mostly covered by the
planned trip computer (B); the remainder is presentation.

### 5. Alternator / charging health
Compare voltage at idle vs. under way (and vs. RPM) to flag a failing alternator or a
battery that is not taking charge. Cheap heuristic over data already present.

### 6. Engine load proxy
Fuel flow at a given RPM relative to the observed maximum gives a rough load percentage.
Needs a learned per-engine baseline, so it pairs naturally with idea 1.

## Logging and export

### 7. Run logging (GPX / CSV) — *high value, F-Droid friendly*
Write each run to `getExternalFilesDir(null)` as GPX with `<extensions>` (rpm, flow, temps,
voltage) or CSV. No network, no dependencies. Doubles as diagnostics users can send in.

### 8. Log replay simulator — *cheap, unblocks development*
Feed a recorded log (from idea 7 or the existing "Log to file") back through
`SmartCraftParser` as a third mode alongside live BLE and the sine-wave simulator. Makes
protocol work possible without being on the water.

### 9. Local NMEA 0183 / Signal K output — *optional, lower priority*
Broadcast engine data on the local network (UDP) so chartplotter apps can consume it.
Keep strictly local and opt-in; anything that phones home affects the F-Droid listing.

## Protocol expansion

### 10. Fault Service `00000200-0000-1000-8000-ec55f9f5b963` — *entirely unused*
Real engine fault alerts, which is what a gauge replacement actually needs. Requires the
same VesselView Mobile APK / embedded-JSON reverse engineering route documented in
`PROTOCOL.md`. Only ever subscribe (notify); never write. Never touch the Reflash
(`0x0300`) or Security (`0x0400`) services.

### 11. Unknown channels `010e`–`0110` and protocol version `0101`
`0101` is a readable protocol version that is currently never read. `010e`–`0110` have
never been observed. Covered by the planned discovery mode (C).

### 12. Engine hours very likely overflows — *suspected bug*
`runtimeMin` is decoded as UInt16 (`SmartCraftParser.kt:51`), which maxes out at 65535
minutes ≈ **1092 h**. Plenty of engines exceed that, so the channel is probably wider or
scaled differently. Needs a reading from a real engine with known hours to confirm.

### 13. Gear is being truncated — *suspected bug*
`PROTOCOL.md` records raw values like 102701/102700, which do not fit in 16 bits, so
`readValue()` is cutting the payload. Decode-candidate logging (C) should settle the real
width and encoding; `gearText()` in `OsmAndBridge.kt:220` assumes 0=N, 1=F, 2=R.

### 14. `fuelUsed` unit is unknown, and may also wrap
Observed ~17384 with no known unit. If it is millilitres it wraps at ~65 L. Auto-calibration
idea: over a run, compare ∫`fuelFlowLph`·dt (litres) against the delta in raw `fuelUsed` to
derive raw-units-per-litre. The same comparison cross-checks the
`raw / 100000 m³/h` flow conversion, which has never been validated against a reference
gauge.

### 15. Multi-engine / dual gateway
Channel 2 is named "Starboard Coolant Temp" upstream, which hints that port/starboard
variants exist on other gateways. Supporting two gateways means two GATT connections and
a widget-ID suffix scheme — a substantial change, and unverifiable without a twin-engine
boat.

## Deeper OsmAnd integration

`IOsmAndAidlInterface.aidl` is deliberately truncated to 6 methods. **AIDL transaction codes
are positional**, so reaching any further method requires declaring every preceding method
of OsmAnd's real interface in exact order (see the invariant in `AGENTS.md`). Worth paying
only for genuine map interaction:

### 16. Auto start/stop OsmAnd GPX recording
Engine on (RPM crosses 0) → start recording; engine off → stop. Makes OsmAnd record the
track without the user remembering to.

### 17. Drop a marker / favourite where an alarm fired
"Overheat here", "debris here". Needs the real `addMapMarker` (codes 1–3 are currently
placeholders that must never be called).

## App and UX

### 18. Widget picker — *grows more necessary with every metric*
13 widgets already clutter OsmAnd's Configure Screen; the planned trip widgets push that
toward 19. Let users enable a subset and register only those. Careful: `order` is derived
from the position in `widgetDefs` (`registerWidgets`/`pushStale` rely on `index + 1`), and
widget IDs are persisted by OsmAnd, so IDs must stay stable.

### 19. One combined widget
A single compact widget like `3200 · 12.4 L/h · 1.8 NM/L` for small screens, as an
alternative to enabling many individual widgets.

### 20. Quick Settings tile / home-screen widget
Start and stop the service without opening the app.

### 21. In-app dashboard
Gauges in the app itself for when OsmAnd is not in the foreground. No AIDL involved.

### 22. Saved device / device picker
Scanning is unfiltered and matches any `VVM_<address>` device
(`SmartCraftService.kt:286`). Remembering a chosen MAC would speed up reconnection and
disambiguate marinas with several boats in range.

### 23. OsmAnd target changes need a restart — *papercut*
`resolvedPackage` is fixed at `connect()` time, so switching the Auto/OsmAnd/OsmAnd+
spinner while running silently does nothing until the service is restarted. Either apply it
live or tell the user in the UI.

### 24. Localisation
UI strings are hardcoded in Kotlin and XML. Extracting `strings.xml` would allow
translations (and Weblate, which F-Droid users expect).

## Code health that unlocks features

### 25. GATT operation queue
Operations are serialised by chaining callbacks. If a characteristic or its CCCD is missing,
`subscribeNext` (`SmartCraftService.kt:392`) writes nothing, no `onDescriptorWrite` arrives,
and the subscription chain stalls silently. A real op queue with a per-op timeout fixes this
and is a prerequisite for dynamic channel discovery (C).

### 26. RSSI polling coroutine leak
`startRssiPolling()` launches a new coroutine every time the subscription chain completes,
i.e. on every reconnect, without cancelling the previous one
(`SmartCraftService.kt:381`).

### 27. Shared state between Activity and Service
`MainActivity` polls `@Volatile` statics on `SmartCraftService.companion` every 500 ms.
A bound service or a `StateFlow` would be cleaner, and the status-string matching in
`updateUi()` (literal `"Receiving"`, `"Connected"`, …) would stop being a hidden coupling.

### 28. Modernise the deprecated BLE APIs
`characteristic.value =`, `writeCharacteristic(char)`, `writeDescriptor(desc)` and the
two-argument `onCharacteristicChanged` are all deprecated. Fine at `targetSdk 34`, but they
need the API 33 overloads whenever the target is raised.


## Project infrastructure

### 29. Install badges in the README
Between the screenshot and the one-line description, add the official
**"Get it on F-Droid"** badge linking to `https://f-droid.org/packages/com.diaznet.osmandsmartcraft/`
(use the badge from `https://fdroid.gitlab.io/artwork/badge/get-it-on.png`, or host a copy in
`assets/` so the README does not depend on an external host). Only add it once
[fdroiddata!63661](https://gitlab.com/fdroid/fdroiddata/-/merge_requests/63661) is merged and the
package page exists - a badge pointing at a 404 is worse than no badge.

Next to it, a second button for installing straight from this repository. Two options:
- **Direct APK** - badge linking to `https://github.com/diaznet/osmand-smartcraft/releases/latest`.
  Simple, but users get no update notifications and have to allow unknown sources.
- **Obtainium** (FOSS, the usual answer for this) - a badge with an
  `obtainium://add/https://github.com/diaznet/osmand-smartcraft` link, which adds the repo to
  Obtainium and gives users automatic updates from GitHub Releases. Worth having even after
  F-Droid inclusion, because F-Droid's build queue lags a release by days.

Keep the badges in a single centred `<p>` so they sit on one line, matching the existing
centred screenshot block.

### 30. Dependabot
Not enabled. The case for it is **GitHub Actions**, not libraries: `actions/setup-java@v4` is
already deprecated and four actions still run on Node 20 (visible as annotations on every
release run). A `github-actions` ecosystem entry on a monthly schedule fixes that with almost
no noise.

The `gradle` ecosystem is the awkward one. `androidx.core:core-ktx` cannot go past 1.13.x
while `compileSdk` is 34 (1.15 needs 35, 1.16 needs 36), so Dependabot would keep opening PRs
that do not compile unless they are pinned with an `ignore` rule. AGP and Kotlin bumps also
change the generated bytecode, and this app's F-Droid listing depends on the published APK
reproducing byte-for-byte from source - a toolchain bump that breaks that is only discovered
when F-Droid builds the next release. Those should stay deliberate, not automatic.
Also note Dependabot never updates the Gradle wrapper itself (`./gradlew wrapper` is manual).
