# CamperHub

CamperHub is an offline-first Android appliance for a wall-mounted Pixel 3. It
shows camper levelling and experimental solar and propane telemetry locally
and serves the same information to nearby browsers without requiring a
companion app or cloud service. An optional Android companion receives
read-only levelling over Bluetooth.

## Install CamperHub

Install CamperHub on the phone mounted in your camper. A Pixel 3 running
Android 12 is the intended device; other devices need Android 12 or newer
and compatible orientation sensors. Phones and tablets used only to view the
dashboard do not need the app.

1. On the camper phone, open the
   [latest GitHub release](https://github.com/NickDrouin/camperhub/releases/latest).
   Internet access is needed to download the app, but not for normal use.
2. Expand **Assets** if needed, then download the file named
   `CamperHub-v<version>.apk`. Do not download the source-code archives or
   the `.sha256` checksum file as the app.
3. Open the downloaded APK from your browser or Downloads app. If Android
   asks, allow that app to install unknown apps, then select **Install**.
   You can turn that permission off again afterward. Download APKs only
   from the project's release page.
4. Open CamperHub. On Android 17 or newer, grant local network access when
   prompted. To use solar or propane devices, grant Nearby devices access
   on the camper phone when requested. Continue with
   [Use the appliance](#use-the-appliance) below.

For updates, download and install the newer release APK the same way;
settings should remain in place when the signing key matches. If Android
rejects an update, do not uninstall the existing app without first preserving
your settings and calibration: a debug build or an APK signed with a
different key cannot normally be updated in place.

**Status:** The `v1.1.3` tag includes the BLE levelling companion; the owner
reported live Pixel/S22 readings and stale-data indication. The Android Auto
implementation in the current source tree is newer than that tag and has not
been tested on a head unit. Version 1.1.1 was reported functionally tested,
but not field-tested; hardware and field validation remain outstanding. See
[architecture and status](ARCHITECTURE.md#feature-status) for evidence and
open work.

**Trust boundary:** the server uses unauthenticated HTTP and listens on all
interfaces. Anyone who can reach it can view data and change settings. Use a
trusted local network; do not expose port 8080 to the Internet.
Optional Bluetooth sharing also has no authentication or encryption: nearby
clients can read dashboard status, including network information, without
pairing. Select only a trusted host.

## Use the appliance

1. Open CamperHub on the Pixel. Use the gear to open Settings.
2. On the Pixel, perform **Mount setup**, then **Set level** with the camper
   in the desired position. These controls are not available remotely.
3. Join the same Wi-Fi network or Pixel hotspot from another device. Settings
   shows the IP address, mDNS hostname when available, and a QR code link.
4. Enable installed telemetry in Settings, grant Nearby devices permission on
   the Pixel if needed, then select the BT-1 or add tanks and assign sensors.
   Tap the propane area to request an updated scan.
5. Optionally upload a top-view PNG or JPEG in Settings. A transparent PNG
   confines the levelling overlay to the camper silhouette.

Readings are estimates, not safety instruments. Rover battery percentage is
not the shunt's whole-bank state of charge. Propane readings must be compared
with the tanks and Mopeka app before relying on them.

## Optional BLE companion and Android Auto

1. In Settings on the camper phone, open **Bluetooth status sharing**, grant
   Nearby devices permission and start sharing. Sharing stops when the host
   service stops.
2. Install CamperHub on the companion phone. In its Settings, select
   **Switch to companion mode**, then use the gear to **Find host** and
   select the trusted camper phone. This stops hosting on the companion phone
   without deleting its calibration or device assignments.
3. The companion displays levelling only. Its gear provides Find host,
   Disconnect or Reconnect, and Switch to host mode. Stale or disconnected
   readings remain visible in amber, without live height shading. The BLE
   link does not require the two phones to share a Wi-Fi network.
4. The current source also registers an experimental Android Auto screen
   using the same BLE connection. It shows read-only levelling and, on
   supported hosts, a shaded camper image. Its real-car availability and
   display behavior remain unverified; see the
   [Android Auto guide](DEVELOPMENT.md#android-auto).

## Documentation map

| Document | Purpose |
| --- | --- |
| [Specification](Specification.md) | Agreed product requirements and acceptance goals |
| [Architecture and status](ARCHITECTURE.md) | Current implementation, API, evidence and remaining verification |
| [Development guide](DEVELOPMENT.md) | Prerequisites, build/test commands, and contribution practices |
| [AI orientation](AGENTS.md) | Short entry point for an AI contributor; follow links for details |

The specification describes intended behavior, not proof it has been
achieved. Where behavior and documentation disagree, inspect the code and
tests and identify the discrepancy rather than assuming either is correct.

## License

CamperHub is available under the [MIT License](LICENSE). Third-party
dependencies and assets retain their respective licenses.
