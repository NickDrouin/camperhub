# AI contributor orientation

CamperHub is an offline-first Android appliance on a wall-mounted Pixel 3.
Kotlin, an Android foreground service, Ktor and bundled HTML/JavaScript serve
the Pixel WebView and local browsers. An optional phone companion receives
read-only levelling over BLE; Android Auto projection is unverified.
Version 1.1.1 was functionally tested, but not field-tested.

Read only the sections needed for the task:

- [Specification.md](Specification.md): agreed requirements; not proof of
  implementation.
- [ARCHITECTURE.md](ARCHITECTURE.md): modules, API, current feature status,
  hardware evidence and open verification.
- [DEVELOPMENT.md](DEVELOPMENT.md): prerequisites, commands, device safety
  and contributor practices.

Key constraints: levelling, read-only Rover solar, and Mopeka propane use
typed telemetry modules. Unavailable or stale data is not zero. The
unauthenticated HTTP server is for trusted local networks only. BLE sharing
is also unauthenticated and exposes full status to nearby clients.
Mount and level calibration are Pixel-only; other settings are available to
local clients. Do not hardcode BLE addresses or turn off Bluetooth globally.

The Pixel may be in active use. Ask before installing, restarting, changing
settings or running device tests; preserve calibration and device assignments.
`connectedAndroidTest` can uninstall the app and erase data. Separate
automated results from actual hardware and field verification.
