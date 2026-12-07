# Doggyfree 0.1 — feature verification matrix

Status key: **I** = implemented · **T** = automated-test verified · **E** = emulator verified · **H** = physical-hardware verified · **HW?** = needs physical hardware validation · **NS** = unsupported by device/OS · **—** = not yet implemented.

Nothing in this build has been verified on the physical S24 or the motorcycle yet. Every build is installed on an Android 14 emulator, every section is opened with labelled simulation data, and screenshots are published to the `screenshots` branch. A crash fails the build.

| Area | Feature | Status |
|---|---|---|
| Build | APK builds and unit tests run in GitHub Actions | I, T |
| ECU | Read-only command gate (blocks 04 clear-codes, UDS writes, unknown) | I, T |
| ECU | ELM327 over Bluetooth Classic SPP (secure → insecure fallback) | I, HW? |
| ECU | ELM327 over BLE UART (FFE0/FFF0/18F0) | I, HW? |
| ECU | Auto protocol (ATSP0), supported-PID discovery 00–E0 | I, T (parser), HW? |
| ECU | Priority polling, PID drop after 3 no-data replies, back-off reconnect, thermal slowdown | I, HW? |
| ECU | Stored/pending codes, MIL, VIN (read-only; never clears) | I, T (parser), HW? |
| ECU | Tuareg 660 manufacturer-specific data (gear, ABS, TC, riding mode, oil pressure, wheel speeds) | Postponed — no verified read-only protocol; shown as Unavailable |
| Sensors | Universal registry: quality states, stale detection, rates, min/max/avg, simulation isolation | I, T |
| Sensors | S24 GPS, satellites, compass, barometer, IMU, lean/pitch/roll (estimated), light, battery, thermal | I, HW? |
| Sensors | BLE heart-rate driver (0x180D) | I, T (parser), HW? |
| Sensors | TPMS tyre sensors | Postponed — proprietary, needs the actual sensor model |
| Calc | Estimated torque/hp (ECU load × published torque curve; never throttle-only) | I, T |
| Calc | Fuel remaining/range/economy (needs ECU fuel level + fuel rate PIDs) | I, HW? |
| Calc | Ride distance/moving time/elevation/gradient, trip meters | I, T |
| Bluetooth | Slots (10 defaults + custom), rename/category/capabilities/priority/auto-connect, scan Classic+BLE, pair, SDP profiles, GATT inspection, battery (BLE), RSSI, history, forget | I, HW? |
| Bluetooth | Unpair from inside the app | NS (Android has no public API; opens system Bluetooth settings) |
| Dashboard | 9 default dashboards, multi-page, 14 widget types, editor (add/resize/reorder/colour/scale/decimals/visibility), motion lock, burn-in shift | I, T (layout), E pending |
| Dashboard | Free drag-and-drop placement | — (reorder with Earlier/Later buttons today) |
| Graphs | Live multi-sensor graphs, own/normalised scales, threshold bands, pause/follow, pinch zoom/pan, cursor, presets, rate/trend | I |
| Warnings | Upper/lower caution/critical, rate, persistence, hysteresis, cooldown, helmet speech, GPS + related values logged, history | I, T |
| Warnings | Manufacturer-verified limits | — (none verified; all limits labelled as user limits) |
| Rides | Auto/manual recording, crash recovery, list/search/filter, calendar grouping, weekly/monthly/annual stats, detail, route + graph playback, event → position/values, compare, notes/rename, road/off-road, CSV/JSON/GPX export | I, HW? |
| Navigation | Google Maps/Waze/Gaia launch, split screen, GPX import/export, route follow, off-route, reverse, backtrack, waypoints, start/camp distance & bearing | I, HW? |
| Navigation | Own offline map engine | Postponed — offline maps come from Gaia GPS (download inside Gaia); Doggyfree keeps its own breadcrumb view |
| Rally | Large CAP, CAP set/adjust, rally trip ±0.01/0.1/1, reset, waypoint distance/bearing, route progress, handlebar remote keys | I, HW? |
| Rally | Digital roadbook files | — |
| Media | Media sessions (Spotify, Apple Music, YouTube Music…), art, progress, volume, source select, output route | I, HW? |
| Helmet | Spoken warnings with ducking, no SCO hijack, skipped in calls | I, HW? |
| iPhone | Companion app, CarPlay-like features, ANCS notifications, calls/messages, remote music | Postponed (iPhone slot stays for standard pairing) |
| Automation | Power-on start, shutdown delay, boot start, battery-optimisation and overlay wizard | I, HW? (One UI behaviour) |
| Safety | Manual SOS (SMS draft with position) | I, HW? |
| Safety | Crash detection, inactivity detection | Postponed |
| Device Lab | ECU identification, PIDs, latency, errors, log, sensor rates, phone sensor inventory, audio test, DB integrity, crash log, simulation mode, report export | I |
| Backup | JSON backup/restore of settings, dashboards, limits, garage, slots, presets | I |

| ECU | Simulated connection failure, link drop and reconnection (fake ELM327 in unit tests) | I, T |
| Navigation | GPX write/parse round trip, route files without tracks | I, T |
| Bluetooth | Capability detection, auto-connect priority ordering | I, T |
| Gaia GPS | Launch full screen or split screen from Off-road and Road; telemetry/warnings/recording continue in the background service | I, HW? |

| Diagnostics | Passive failure log (bounded, retention setting), per-device checks, safe tests, redacted text/JSON reports | I, T (log, checks with simulated devices, redaction, JSON), E (screens), HW? |
| Graphs | Per-sensor lanes with own scales; limits drawn only on their own sensor | I, T (scale), E |
| Map | OpenFreeMap (OpenStreetMap) map behind track, cached for offline; track preview fallback | I, E pending network in CI, HW? |
