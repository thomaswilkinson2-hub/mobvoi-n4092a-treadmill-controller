# Privacy

Last updated: 12 August 2026.

N4092A Treadmill Remote is designed to work locally between an Android phone and a nearby Bluetooth treadmill.

## Data collection and network access

The app:

- has no Android Internet permission;
- has no account, analytics, advertising, telemetry service, or cloud backend;
- does not upload Bluetooth data or workout measurements to this project or any cloud service;
- does not run a remote or scheduled Start service; and
- disables Android application-data backup.

Bluetooth scanning, GATT inspection, command processing, and session calculations are performed on the device. Session display values are held in memory rather than forming an app-managed workout history.

## Android permissions

On Android 12 and later, the app requests Nearby devices permissions to scan for and connect to Bluetooth Low Energy devices. On Android 8–11, Android requires Location permission for BLE scanning even though this app does not request or record GPS location.

## Optional Health Connect integration

Health Connect is off until the user explicitly connects it. The app requests write-only access to Exercise, Steps, and Distance. It does not request permission to read health history, routes, heart rate, calories, location, or background health data.

After a fully observed treadmill session ends with a confirmed Bluetooth STOP, fresh stopped status, and 0.0 km/h telemetry, the app can write:

- one Walking exercise session;
- the treadmill-measured step total, when validated and positive; and
- the treadmill-measured distance delta, when validated and positive.

Phone-estimated distance, interrupted sessions, reconnect-only partial sessions, invalid/reset counters, and absent or zero measurements are not written. Completed workouts waiting for Health Connect are queued privately on the phone so temporary failures can be retried with the same record identifiers instead of creating duplicates. Each is deleted after successful insertion; the full queue is deleted when the user unlinks Health Connect.

Health Connect stores the records on the device and controls which other connected apps can read them. Use **Manage data** to inspect or delete written records. Unlinking revokes this app's permissions and clears unsent local data, but does not automatically delete records already accepted by Health Connect.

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
