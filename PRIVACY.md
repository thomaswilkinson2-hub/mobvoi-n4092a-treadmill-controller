# Privacy

Last updated: 11 August 2026.

N4092A Treadmill Remote is designed to work locally between an Android phone and a nearby Bluetooth treadmill.

## Data collection and network access

The app:

- has no Android Internet permission;
- has no account, analytics, advertising, telemetry service, or cloud backend;
- does not upload Bluetooth data or workout estimates;
- does not run a remote or scheduled Start service; and
- disables Android application-data backup.

Bluetooth scanning, GATT inspection, command processing, and local session estimates are performed on the device. Session estimates are held in memory and are not a persistent workout history.

## Android permissions

On Android 12 and later, the app requests Nearby devices permissions to scan for and connect to Bluetooth Low Energy devices. On Android 8–11, Android requires Location permission for BLE scanning even though this app does not request or record GPS location.

## Diagnostic exports

The user can deliberately create and share a JSON diagnostics report. A report can contain:

- nearby Bluetooth device names and addresses;
- signal strength, service identifiers, manufacturer data, and raw advertisements;
- the connected treadmill's address, firmware values, GATT structure, packet bytes, and timestamps; and
- locally generated operation and error messages.

Reports are created only after the user taps an export action and are shared only through an Android app the user chooses. They may identify both the treadmill and unrelated nearby devices. Review and redact a report before attaching it to a public GitHub issue. Never publish a report simply because a maintainer asks for “logs” without first checking its contents.

## Deletion

Uninstalling the app removes its private application data. Files already exported to another app or location are controlled by that destination and must be deleted there separately.

For a general privacy question, open a GitHub issue without attaching a raw BLE report. For a security-sensitive matter, follow [SECURITY.md](SECURITY.md).
