# Architecture and status

This document describes the current implementation and its evidence, not
new requirements. See [Specification.md](Specification.md) for product
intent and [DEVELOPMENT.md](DEVELOPMENT.md) for development and tests.

## Current structure

```text
Pixel host
  Android sensors -> LevellingEngine -> LevellingModule --+
  Rover / BT-1 -> BLE GATT / Modbus -> SolarModule       +-> TelemetryHub
  Mopeka broadcasts -> BLE scanner -> PropaneModule -------+       |
                                                                 v
  MainActivity <-> foreground CamperHubService -> Ktor :8080 -> local browsers
       |                    |                      HTTP / WebSocket
  local WebView             +-> JmDNS + QR
                            |
        LevellingEngine ----+-> optional StatusGattServer
        TelemetryHub -------+   compact levelling + legacy paged status
                                          |
                                   BLE (read-only data)
                                          v
Companion phone                    StatusReceiver
                                          |
                                 CompanionConnection
                                  /               \
                   CompanionActivity          CamperCarService
                    local WebView             CarLevelScreen
                                                    |
                                             Android Auto host
```

- This diagram describes version 1.1.5 and the current source tree. The
  `v1.1.3` tag contains the BLE companion but predates the Android Auto
  implementation.
- [`MainActivity`](app/src/main/kotlin/com/camperhub/app/MainActivity.kt)
  hosts the WebView, starts/binds the service, and exposes native mount,
  level and permission actions on the Pixel.
- [`CamperHubService`](app/src/main/kotlin/com/camperhub/app/server/CamperHubService.kt)
  owns the foreground service, modules, Ktor server, and discovery.
- [`TelemetryHub`](app/src/main/kotlin/com/camperhub/app/state/TelemetryHub.kt)
  registers typed modules with unique shared keys before startup, starts and
  stops them, and reads their `StateFlow` values into a snapshot. Snapshot
  values are sampled independently; they are not a cross-sensor atomic read.
  [`TelemetryModule`](app/src/main/kotlin/com/camperhub/app/state/TelemetryModule.kt)
  defines `state`, `start`, and `stop`.
- [`LevellingEngine`](app/src/main/kotlin/com/camperhub/app/state/LevellingEngine.kt)
  prefers the game rotation vector, falls back to gravity, smooths gravity,
  applies mount and level calibration, and exposes state and nullable angles.
  Mount setup requires the game rotation vector; persisted thresholds default
  to 0.2/0.5 degrees.
- [`SolarModule`](app/src/main/kotlin/com/camperhub/app/solar/SolarModule.kt)
  manages BLE GATT and a read-only Rover Modbus request every 30 seconds.
  [`RoverProtocol`](app/src/main/kotlin/com/camperhub/app/solar/RoverProtocol.kt)
  validates and decodes responses. Unsupported, stale and disconnected data
  are not shown as live values.
- [`PropaneModule`](app/src/main/kotlin/com/camperhub/app/propane/PropaneModule.kt)
  scans filtered BLE advertisements on a one-minute/30-minute schedule, with
  a partial wake lock during the window and an inexact wakeup alarm between
  windows. Android may defer wakeups. [`ScanSchedule`](app/src/main/kotlin/com/camperhub/app/propane/ScanSchedule.kt),
  [`PropaneTracker`](app/src/main/kotlin/com/camperhub/app/propane/PropaneTracker.kt),
  and [`MopekaProtocol`](app/src/main/kotlin/com/camperhub/app/propane/MopekaProtocol.kt)
  separate timing, assignments/freshness, and decoding. The 20 lb vertical
  calculation uses 38 mm empty and 254 mm full, with minimum quality 2/3.
- [`LocalDiscovery`](app/src/main/kotlin/com/camperhub/app/server/LocalDiscovery.kt)
  advertises via JmDNS on the selected Wi-Fi or Pixel/AOSP-style hotspot
  interface. QR uses the selected IP address, not mDNS.
- [`StatusGattServer`](app/src/main/kotlin/com/camperhub/app/ble/StatusGattServer.kt)
  serves compact levelling and legacy paged status over optional BLE sharing.
  The phone's [`StatusReceiver`](app/src/main/kotlin/com/camperhub/app/ble/StatusReceiver.kt)
  is shared through [`CompanionConnection`](app/src/main/kotlin/com/camperhub/app/ble/CompanionConnection.kt)
  by [`CompanionActivity`](app/src/main/kotlin/com/camperhub/app/CompanionActivity.kt)
  and [`CarLevelScreen`](app/src/main/kotlin/com/camperhub/app/car/CarLevelScreen.kt).
  [`CamperCarService`](app/src/main/kotlin/com/camperhub/app/car/CamperCarService.kt)
  provides the Android Auto session; the phone WebView is not projected.
- [`dashboard.html`](app/src/main/assets/dashboard.html) serves `/` and
  `/level`; [`settings.html`](app/src/main/assets/settings.html) and
  [`qr.html`](app/src/main/assets/qr.html) are also bundled assets. The
  dashboard puts compact solar, battery and propane telemetry ahead of
  levelling; the dedicated levelling view omits the telemetry. The solar
  Bluetooth icon is blue only for live readings, and non-live states retain
  explanatory text. Tank cards show reading age with a clock and sensor
  battery estimates with a filled gauge; stale and low-battery warnings
  remain explicit. No separate frontend build is required.

Mount calibration, thresholds, feature enablement and device assignments use
Android shared preferences. Disabling solar or propane stops its monitoring
and hides its UI without removing its assigned device. Readings are not
persisted across service restarts.

Propane tanks are a user-managed list with stable numeric IDs, persisted
independently of live readings. New installations start with no tanks; add
them in Settings and assign distinct discovered sensors. The earlier fixed
Tank A/B settings are not migrated and must be re-entered after updating.
The list has no fixed application-level tank-count limit.
Tank labels use their current list position, so removing a tank renumbers
later tanks without changing their IDs or sensor assignments.

The optional custom camper image is validated and atomically stored in
private app storage. PNG and JPEG uploads are limited to 8 MB, 4096 pixels per
side and 16 megapixels; Settings can restore the bundled image. The
dashboard uses the same image as its overlay mask. Transparent PNGs follow
the silhouette; opaque images highlight the background too. Status carries
an image version so connected clients reload both image and mask after changes.

Experimental Bluetooth status sharing can be started from Settings on the
host device. It advertises a read-only GATT service and serves paged
`/api/status` snapshots to nearby clients without pairing or authentication;
the snapshot includes network information. Sharing is off after a service
restart and requires Nearby devices permission. This work is incomplete:
Settings on the phone can switch to companion mode, stopping its local host
service without deleting calibration or assignments. The companion scans for
the service, connects to a user-selected host, and shows only a read-only
levelling view. It reads a versioned 18-byte binary characteristic in one
GATT operation, waiting 250 ms after each response before the next request;
actual update rates depend on the connection. Pitch and roll retain their last
values in amber when disconnected or after three seconds without a fresh
reading, and the height overlay is cleared. The companion retries the selected
device while open. Its selected host and last readings are retained in memory
after the last listener closes; reopening reconnects unless explicitly
disconnected. A process restart requires selecting the host again. Its camper
image is the bundled default, not the host's custom image. Find host,
disconnect or reconnect, and switch to host mode are available from the
companion's gear menu. BLE does not authenticate the host, so only select a
trusted device.
The previous full-status GATT characteristics remain available
for older clients and still expose network information. The user reported
successful live updates and amber stale readings on the Pixel/S22 connection;
the update rate has not been measured. Simultaneous solar and propane operation
with the compact transport remains to be verified.

The Android Auto projection registers a read-only IoT-category Car App
Library service and shows pitch, roll, levelling state, high/low direction and
connection in a pane. On Car API 4+ it includes the bundled camper image with
high/low quadrants using the phone's threshold and sign rules; older hosts show
text. The image clears its shading when readings are unavailable or stale. The
screen requests updates once per second; the host may throttle what is
actually displayed. The phone and car screen share the companion receiver
while either is open; select a host and grant permissions on the phone when
safe. The selection is not persisted across process death. The car screen
marks old values and does not display a stale level state as current. Host
mode displays setup instructions rather than starting host telemetry in the
car. Only Android Auto projection is registered, not Android
Automotive OS. The IoT category is provisional: eligibility for this read-only
use and Google Play distribution have not been established. Desktop Head Unit,
real head unit and field behavior have not been verified.

Car App Library 1.8.0-rc01 is deliberately used rather than stable 1.7.0
because its [release notes](https://developer.android.com/jetpack/androidx/releases/car-app)
include a security fix; it is a release candidate. The car host validator uses
the library's signature allowlist, not the unrestricted development validator.

Community protocol references: [renogy-bt](https://github.com/cyrils/renogy-bt)
and [ESPHome Mopeka Pro](https://esphome.io/components/sensor/mopeka_pro_check/).
Their descriptions do not establish compatibility or accuracy for this
particular installation.

## Local interfaces and trust

| Route | Purpose |
| --- | --- |
| `/`, `/level`, `/settings`, `/qr` | Dashboard, levelling, settings and connection pages |
| `/overlay.js`, `/Camper.png` | Levelling overlay script and current camper image |
| `/health` | Plain-text server health |
| `/api/status` | Levelling, network, solar, propane and enablement snapshot |
| `/ws` | Read-only status stream, normally every 250 ms |
| `/api/settings` | Current settings, selected and discovered devices, connection details |
| `POST /api/command` | JSON settings, device-selection and scan commands |
| `POST /api/camper-image` | Validated PNG/JPEG image upload |
| `/qr.png` | Current IP-based QR image; validates the requested address |

The dashboard falls back to HTTP polling if WebSocket updates stop. On
connection loss, the last readings remain visible with an outdated-data
warning; a later sensor status can still mark individual readings stale.
Settings commands run on the Android main thread. The endpoint checks JSON
content type, declared length and browser Origin; it does **not** authenticate
clients. The server binds to all interfaces and uses unencrypted HTTP. These
checks do not make an untrusted network safe.

## Feature status

| Area | Implemented and observed | Still to verify or implement |
| --- | --- | --- |
| Levelling | Sensor engine, mount/level calibration, thresholds and high/low overlay; automated tests and initial Pixel mounting/direction checks. | Reference-level accuracy, different orientations, drift, under-one-second response and field readability. |
| Local access | Dashboard, levelling view, Settings, QR, mDNS, WebSocket and polling. QR/mDNS were checked over shared Wi-Fi and the Pixel hotspot; basic remote viewing works. | Full offline operation, other hotspot/network transitions, hostname conflicts, sustained recovery and real-world viewing. |
| Solar | Read-only Rover/BT-1 communication, discovery/selection, enablement and reconnection. The Pixel received live values from the unpaired BT-1. | Compare fields and percentage with the controller or an instrument; confirm range, other-client coexistence, model compatibility and field behavior. |
| Propane | Passive Mopeka decoding, configurable tank list, scheduled/manual scans, quality, battery estimate, freshness and enablement. On the earlier fixed-slot implementation, Tank A was received at an estimated 85%, including alongside solar and after restart; a one-minute window stopped and retained its reading. | Verify the new list with actual sensors, a second sensor, comparison with the official app/tanks, reception through the camper, missed broadcasts and long-term sleeping-device alarm timing. |
| Appliance lifecycle | Foreground service and persisted configuration; service/app restart and initial connectivity checks. | Power loss, reboot, sustained running, recovery and fully offline field tests. No boot receiver is implemented; auto-start is optional. |
| BLE companion | User reported live Pixel/S22 levelling and amber stale readings with the 1.1.3 companion. | Compact transport update rate, coexistence with solar and propane, and the current shared-receiver lifecycle and reconnection changes on hardware. |
| Android Auto | Projected read-only companion levelling interface and registration. | IoT-category eligibility, DHU and actual vehicle behavior, freshness presentation and phone/car lifecycle on hardware. |

Version 1.0.1 was owner-approved as feature-complete, not field-tested.
Version 1.1.1 is owner-reported as functionally tested, but not field-tested.
Hardware observations are not proof of accuracy or field readiness.
