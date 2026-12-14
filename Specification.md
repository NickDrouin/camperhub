# CamperHub product specification

**Scope:** the levelling baseline, telemetry, and optional companion and
Android Auto levelling interfaces. Requirements describe the intended product;
[architecture and status](ARCHITECTURE.md) records what is implemented and
verified. The 1.0.1 baseline remains owner-approved as feature-complete but
not field-tested.

## Product and constraints

CamperHub is a dedicated appliance running on a permanently mounted, powered
Pixel 3 with Android 12. The camper body, not the truck chassis, is the
levelling reference. The Pixel provides a local dashboard and telemetry
server. Other devices use a browser over local Wi-Fi or the Pixel hotspot;
no companion app, account, cloud service, cellular connection, Internet, or
Google service is required for core operation. A companion phone and Android
Auto are optional alternatives for read-only levelling access.

The app must support an arbitrarily oriented mount. It should remain useful
for campsite scouting and jack adjustment and as an at-a-glance wall display.
Integrations must fit a shared telemetry framework rather than
requiring a levelling redesign.

## Levelling and calibration

- Display pitch, roll, and a clear level state. Positive pitch means nose
  high; positive roll means right side low. Apply these signs consistently.
- Provide smoothing while retaining a target response under one second.
  Accuracy, response time, and drift must be validated against a trusted
  level and physical movement.
- Support guided mount setup: begin with the screen up, parallel to the
  camper floor, and the top towards the camper front; keep the camper still
  while moving the phone to its mount. A working game rotation vector is
  required for this setup. Cancelling leaves the old calibration intact;
  finishing a new mount clears the previous level calibration.
- Separately set the current position as the desired level. Persist mount
  orientation, level calibration, and thresholds across app restarts and
  power cycles. Mount setup and level calibration are initiated on the Pixel
  only; remote browsers cannot perform them.
- Perfect and acceptable thresholds are configurable. Defaults are 0.2 and
  0.5 degrees respectively; acceptable must not be less than perfect. Report
  sensor errors, missing setup, and stale readings rather than presenting
  fabricated angles.
- Do not display compass heading or rely on magnetometer heading for
  user-facing levelling. A gravity sensor may support readings where
  available; mount setup requires the game rotation vector.

## Interface and connectivity

- `/` is the permanent dashboard; `/level` is a high-contrast, large-text
  levelling view suitable for the cab and outside the camper. The dashboard
  presents enabled solar and propane telemetry first, followed by orientation
  and relative high/low guidance. On landscape screens the normal two-tank
  telemetry display should fit without scrolling.
- A gear opens Settings. Network address, mDNS information, QR connection,
  thresholds, feature enablement, device management, and telemetry
  disclaimers belong there. Mount setup and Set level appear on the Pixel's
  Settings screen, not on the always-visible dashboard.
- On the Android host, Back from Settings or the levelling view returns to
  the dashboard. Back from the QR page returns to Settings when available.
- Allow local clients to replace the camper illustration with a top-view PNG
  or JPEG and restore the bundled default. The image and levelling overlay
  must update together; transparent images restrict the overlay to the
  silhouette, while opaque backgrounds are highlighted too. The image should
  show the camper front at the top and the driver side on the left.
- Advertise an HTTP service and a `.local` hostname via mDNS where supported.
  Supply a QR code containing the current local dashboard URL and an IP
  address as a fallback; a client may not resolve `.local`. Support both
  external Wi-Fi and the Pixel-hosted hotspot.
- Provide REST status and real-time WebSocket updates, with HTTP polling as
  fallback. A connection interruption must not replace the last displayed
  readings with zero; clearly indicate they may be outdated until data
  resumes. Sensor-reported unavailable, low-quality, or stale data must be
  distinguished from a genuine zero.
- Any device able to reach the local server may change thresholds, telemetry
  enablement, and device assignments, and request scans. There is currently
  no authentication or encryption: use a trusted network and never expose
  the server to the Internet. Remote clients cannot grant Pixel permissions.
- Optionally share levelling with a companion phone over BLE after explicitly
  selecting a host. Show only levelling on the companion and its Android Auto
  screen; host selection and permissions are handled on the phone when safe.
  Keep the last angles visibly outdated on disconnection or stale data,
  rather than replacing them with zero. BLE does not authenticate the host;
  select only a trusted device. Android Auto must not control jacks or perform
  calibration. Where supported, display the camper with high/low quadrants;
  clear the shading when data is not fresh. The car display should remain
  available while scouting slowly, without requiring the vehicle to be
  parked. A one-second refresh is the initial target; actual displayed
  latency must be verified. Availability is subject to platform and
  distribution rules.

## Solar and battery telemetry

The target installation has two 200 W panels, a Renogy Rover 40 A MPPT, and
an unpaired BT-1. It also has three LFP100SH 100 Ah batteries, an RBM500
shunt and display, an MSLFPS battery display, a Renogy 12-to-12 V 40 A
DC-DC charger, and an R-INVT-PCL1-30111S inverter-charger. The shunt and
battery display have no additional data output available to CamperHub.
The BT-1 is the only available telemetry connection in this installation.

- Use the BT-1 for **read-only** Rover telemetry: solar power, Rover charging
  current, battery voltage, and the Rover's battery percentage when reported.
  Do not change controller configuration or load outputs.
- Label the Rover percentage as an estimate, not the shunt's whole-bank state
  of charge. Rover charging current is not net camper current, total
  consumption, or the sum of all charging sources.
- Let the user enable solar, discover and select the BT-1 without hardcoding
  an address, and remove or replace it. Disabling solar hides its section and
  stops monitoring without forgetting the selection.
- Clearly show disconnected, unavailable, and stale readings. Validate
  compatibility and values against the controller or a trusted instrument
  before relying on them.
- On the dashboard, use a blue Bluetooth symbol for live solar readings and
  grey for other states; show non-live status text as well. Avoid
  hardware-specific names in dashboard labels.

## Propane telemetry

The target installation has two 20 lb vertical tanks, each with a Mopeka Pro
sensor. Sensors broadcast passively over BLE; do not require pairing, change
their broadcast interval, or hardcode device addresses.

- Support a user-managed list of zero or more tanks, all 20 lb vertical for
  now, without a fixed count limit. Discover sensors and assign a distinct
  device to each tank. Save the list and assignments; disabling propane hides
  its section and stops monitoring without forgetting them. The host grants
  Nearby devices permission. Removing a tank removes its assignment.
- Display estimated tank percentage, sensor battery estimate and low-battery
  indication at 20% or less, temperature, reading quality/availability and
  age. Low-quality, invalid, and stale level readings must not be displayed
  as zero. Explain that estimates depend on tank geometry, placement and
  contact.
- For configured sensors, scan for one minute every 30 minutes. Tapping the
  propane dashboard area starts or extends a one-minute scan and resets the
  cadence. Sensors may broadcast every 30 seconds; retain the latest reading
  between windows and make it stale after 31 minutes without a new broadcast.
  Android may delay background wakeups. Do not turn off Bluetooth globally:
  the solar connection and other uses need it.
- Compare estimates against the tanks and official Mopeka app. A reading is
  not a substitute for an independent safety or refill decision.

## Reliability, scope and acceptance

The appliance should handle charging interruptions, maintain or recover its
server and local connection, and recover after reboot; automatic launch at
boot is optional. Verify recovery, fully offline operation, readability,
sensor accuracy and response, and long-duration behavior on the target
hardware. Owner approval of 1.0.1 does not establish these checks.

The 1.0.1 baseline did not require solar, propane, or battery monitoring.
Solar and propane are included in 1.1.1. Cloud services,
accounts, subscriptions, remote Internet access,
weather, automatic jack control, and direct inverter or shunt integration
remain outside the agreed scope.

Success means a mounted Pixel provides trustworthy levelling and the enabled
local telemetry, nearby browsers can find and use it, it works offline, and
further telemetry can be added without redesigning levelling. Field and
hardware validation remains necessary before claiming these goals are met.
