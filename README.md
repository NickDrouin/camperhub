# CamperHub

CamperHub is an offline-first Android appliance for a wall-mounted Pixel 3. It
shows camper levelling and experimental solar and propane telemetry locally
and serves the same information to nearby browsers without a companion app
or cloud service.

**Status:** Version 1.1.1 is functionally tested, but not field-tested.
Levelling, the telemetry framework, Rover/BT-1 solar and Mopeka propane
monitoring are implemented, with hardware and field validation still
outstanding. Version 1.0.1 was owner-approved as feature-complete, not
field-tested. See
[architecture and status](ARCHITECTURE.md#feature-status) for evidence and
open work.

**Trust boundary:** the server uses unauthenticated HTTP and listens on all
interfaces. Anyone who can reach it can view data and change settings. Use a
trusted local network; do not expose port 8080 to the Internet.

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
