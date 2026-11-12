# Bluetooth Radar

An Android app that discovers nearby Bluetooth Low Energy (BLE) devices, collects everything they
advertise, estimates their distance from signal strength, and tracks how their signal behaves over
time. It never pairs or connects to anything; it only listens to advertisements.

Built with Kotlin, Jetpack Compose, `BluetoothLeScanner`, Room and StateFlow.

## Features

### Discovery
- Continuous BLE scanning while the app is on screen (stops in the background to save battery).
- Collects device name, address, address type, manufacturer IDs and data, service UUIDs, service
  data, TX power, flags, PHY / extended-advertising info and the raw advertisement, decoded into
  AD structures. iBeacon, Eddystone and Apple Continuity message types are decoded where present.
- Tracks first seen, last seen and observation count across sessions.
- Each device is **Active** (heard within the active timeout), **Inactive** (heard this session,
  silent since) or **Previously detected** (known only from an earlier session). Newly discovered
  devices are flagged.
- One entry per advertiser address. Devices are never merged across addresses: without bonding,
  BLE gives no reliable way to link rotating private addresses, and merging on similar payloads
  would combine unrelated devices. Rotating addresses are labelled instead.

### Distance estimation
- **Filtering:** a rolling median over recent raw RSSI readings (rejects spikes from reflections
  and bodies) followed by an exponential moving average.
- **Model:** log-distance path loss, `RSSI = A − 10·n·log10(d)`, where `A` is the RSSI at 1 m and
  `n` the path-loss exponent. `A` comes from, in order of preference: a calibration of that
  device, iBeacon measured power, advertised TX power − 41 dB, or a phone-wide default.
- **Calibration:** record a reference device at known distances (0.5, 1, 2, 3, 5, 10 m). With two
  or more distances, both `A` and `n` are fitted by least squares and the fit is rated
  Good / Fair / Poor; physically implausible fits are rejected. A device's calibration applies to
  it automatically and can also be applied phone-wide (environment exponent plus a receiver offset
  or a default 1 m power). All parameters can also be adjusted by hand.
- **Confidence:** High / Medium / Low / Insufficient, from signal stability, number of readings,
  calibration quality and signal strength. Each estimate lists its reasons.
- **Honest display:** high confidence shows `≈2.4 m est.`; medium and low show a range
  (`1.5–3.9 m est.`); with insufficient signal only proximity is shown (Immediate / Near /
  Medium / Far / Edge of range).
- Signal and estimated-distance history charts, signal stability (σ) and trend per device.

## Limitations

- **Distances are estimates, never measurements.** Walls, bodies, antenna orientation and
  multipath routinely shift real distance by 2× or more, even after calibration.
- **No direction.** A single BLE receiver cannot determine bearing from RSSI, so the app does not
  show any.
- The uncertainty values per reference source (≈3 dB calibrated up to 8 dB default) are reasoned
  defaults for indoor BLE, not empirically validated; see `DistanceModel.referenceFor`.
- Calibration is keyed by address, so it stops applying to a device that rotates its address.
  Use a beacon, tag or other device with a stable address as the reference.
- Devices connected to another phone (e.g. paired headphones) often stop advertising and won't
  appear.

## Requirements

- Android 8.0 (API 26) or newer with Bluetooth LE. Tested on a Galaxy S23 Ultra (Android 16).
- Permissions: Nearby devices (`BLUETOOTH_SCAN`, optional `BLUETOOTH_CONNECT`) and location.
  Location is required because the app does not declare `neverForLocation`; with that flag,
  Android filters out beacon-style advertisements.
- System location services should be on; some Android versions return no scan results otherwise.

## Building

Requires JDK 17 and the Android SDK (platform 34).

```sh
./gradlew assembleDebug        # build app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug         # build and install on a connected device
./gradlew testDebugUnitTest    # unit tests (filtering, distance model, calibration, decoding)
```

Create `local.properties` with `sdk.dir=...` if the SDK isn't found automatically. Test on real
hardware; emulators have no usable BLE radio.

## Using calibration

1. Open **Calibrate** and choose a nearby advertising device.
2. Place it at a measured distance from the phone, at the same height, with clear line of sight.
3. Hold still and tap **Record** (12 s; scanning switches to low latency while recording).
4. Repeat at 1, 2, 3 and 5 m. Check the fit quality and chart, then optionally
   **Apply to phone** to use the fitted environment for all devices.

## Architecture

```
app/src/main/java/dev/btradar/
├── domain/   Pure Kotlin, unit tested: device model, AD decoding, signal maths,
│             distance model, calibration fitting, confidence, trend
├── ble/      Scanner (start throttling, periodic restart, retry), scan coordinator,
│             ScanResult parsing, Bluetooth/location state, permissions
├── data/     DeviceTracker (in-memory state + median/EMA filter), repository,
│             calibration capture, settings, Room database (v2)
└── ui/       Compose screens: device list, device details, calibration, settings
```

Scan callbacks only update in-memory records; the UI is refreshed a few times per second and Room
writes are batched every 5 s (at most one RSSI observation per device per second, pruned after a
configurable retention period).
