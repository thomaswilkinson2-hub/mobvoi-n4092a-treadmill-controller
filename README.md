# N4092A Treadmill Remote

[![Android CI](https://github.com/thomaswilkinson2-hub/mobvoi-n4092a-treadmill-controller/actions/workflows/android.yml/badge.svg)](https://github.com/thomaswilkinson2-hub/mobvoi-n4092a-treadmill-controller/actions/workflows/android.yml)
[![Release](https://img.shields.io/github/v/release/thomaswilkinson2-hub/mobvoi-n4092a-treadmill-controller?include_prereleases)](https://github.com/thomaswilkinson2-hub/mobvoi-n4092a-treadmill-controller/releases)
[![License](https://img.shields.io/github/license/thomaswilkinson2-hub/mobvoi-n4092a-treadmill-controller)](LICENSE)

An unofficial, safety-conscious Android Bluetooth remote for one verified Mobvoi Home N4092A walking treadmill. It provides a clear Start/STOP control, 0.5 km/h speed steps, live speed, measured treadmill steps, session totals, and optional Health Connect export.

<img src="docs/images/controller-home.png" width="360" alt="N4092A Treadmill Remote home screen with a separate readable connection panel and Find Treadmill button">

> **Motorised-equipment warning:** stay beside the treadmill, be ready to walk before pressing Start, and keep its physical power switch within reach. A Bluetooth STOP acknowledgement means the command was accepted; it does not prove the belt is stationary. Never use this app for unattended or remote operation.

## Current release status

Version **0.5.0 beta** is intentionally fail-closed and currently unlocks motor commands only for the single treadmill fingerprint used during development. It is not a general N4092A controller.

The 1.0 km/h Request Control, Start, real running state, STOP, deceleration, stopped state, corrected reconnect/recontrol path, and measured step counter were physically proven on the owner's treadmill. Version 0.5.0 adds optional write-only Health Connect export and places the sole STOP centrally in the main controller. The detailed 1.5/2.0 km/h and Health Connect consumer acceptance runs remain in [TESTING.md](TESTING.md), so this remains a pre-release.

## What it does

- Finds and connects to the verified `Mobvoi WTM` treadmill.
- Acquires Bluetooth FTMS control automatically without moving the belt.
- Starts only after an explicit confirmation and always begins at 1.0 km/h.
- Increases or decreases the target in the treadmill's reported 0.5 km/h steps, from 1.0 to 6.0 km/h.
- Re-acquires control after a disconnect while the verified treadmill is already running, then aligns the controls to its freshly observed speed.
- Keeps STOP available during Starting, Running, speed changes, control ambiguity, and recovery states.
- Waits for fresh stopped status plus zero-speed telemetry before declaring a normal stop complete.
- Shows treadmill-measured steps and validated treadmill distance when available, with phone-estimated distance as an on-screen fallback.
- Optionally writes a completed walking workout, treadmill-measured steps, and validated treadmill distance to Health Connect after a fully observed, confirmed stop.
- Keeps BLE scanning, GATT inspection, packet logging, and JSON export under **Tools**.

There is no Internet permission, account, cloud service, advertising, analytics, background start, scheduled start, or external remote-start intent. The app makes a best-effort to keep its Bluetooth connection while it is in the background, but it does not run a foreground service and Android may end the connection or app process. Reconnection recovery is therefore a safety feature, not a promise of an uninterrupted background connection.

## Exact compatibility

| Check | Verified value |
|---|---|
| Physical product label | Mobvoi Home N4092A |
| BLE name | `Mobvoi WTM` |
| BLE address | `0E:53:5A:02:38:4D` |
| Hardware / firmware / software | `1.0.1` / `2.6.4` / `1.0.4` |
| Speed range | 1.0–6.0 km/h in 0.5 km/h steps |
| Control Point properties | Write Without Response + Indicate (`0x24`) |
| Minimum Android version | Android 8.0 (API 26) |

The app also checks the exact FTMS characteristic layout, properties, feature/range bytes, stable vendor-value fields, and active subscriptions. One 12-byte vendor value has a proven dynamic six-byte suffix, so only its fixed length and address-derived prefix are used. A different address, firmware, layout, or stable captured value can still connect for diagnostics but remains **control-locked**. This protects against silently applying a proven quirk to a different motor controller.

The address is a unique identifier for the development treadmill and is deliberately present because it is part of the safety gate. It is not a password or authentication secret.

## Download and install

1. Open the [v0.5.0 GitHub release](https://github.com/thomaswilkinson2-hub/mobvoi-n4092a-treadmill-controller/releases/tag/v0.5.0).
2. Download `mobvoi-n4092a-treadmill-controller-v0.5.0.apk` and `SHA256SUMS.txt`.
3. On Android, allow your browser or file manager to install unknown apps when prompted, then open the APK.
4. Android may show a Play Protect warning because this independently distributed app is not from Google Play. Review this repository and checksum before proceeding.

The public release uses application ID `uk.co.tomwilkinson.n4092aremote` and a long-lived release certificate. It can coexist with the earlier local debug build, but removing that debug build avoids two similarly named apps. GitHub sideloads do **not** update automatically; check the [Releases page](https://github.com/thomaswilkinson2-hub/mobvoi-n4092a-treadmill-controller/releases) for future versions.

To verify the downloaded file on macOS or Linux:

```bash
shasum -a 256 -c SHA256SUMS.txt
```

The release notes publish both the APK checksum and signing-certificate SHA-256 fingerprint.

## Normal use

1. Switch on the treadmill and open **N4092A Treadmill Remote**.
2. Grant Bluetooth access and tap **Find treadmill**.
3. Connect to `Mobvoi WTM` and verify the independent device panel shows the expected name and address.
4. Wait for **Treadmill ready**.
5. Tap **Start at 1.0 km/h**, read the confirmation, and tap **Start**.
6. Wait until the app shows **RUNNING** before using **− 0.5** or **+ 0.5**.
7. Tap the large red **STOP TREADMILL** button in the central controller and wait for stopped status plus 0.0 km/h.

If the app is backgrounded, Android may keep the Bluetooth link, but this is best-effort because the app does not use a foreground service. If the link is lost while the treadmill is running, return to the app and reconnect to the same verified device. The app must obtain a fresh Request Control grant, confirm current-session running/manual-mode evidence, and align the displayed target to the freshly observed speed before enabling −/+; it never sends Start or replays the previous target automatically. STOP remains the priority control whenever motion may be active.

If reconnection does not reach the recovered-running state, a procedure times out, or STOP is not visibly effective, use the treadmill's physical switch immediately. Do not stop and restart the belt merely to satisfy the app.

## Session measurements

Session time starts only when authoritative FTMS Machine Status reports Running, pauses on Pause, includes deceleration, and freezes on Stopped or disconnect. The first loaded walking capture proved that the treadmill's standard distance field advances; the app uses a monotonic validated delta when available. Its phone-integrated estimate remains an on-screen fallback and is never written to Health Connect as measured distance.

These are in-memory convenience estimates, not treadmill-certified measurements or workout history. They can reset when a new confirmed run begins or the app process ends.

## Measured steps and Health Connect

The supervised 50-step capture proved that bytes 14–15 of this verified N4092A's 17-byte Treadmill Data packet are a little-endian treadmill step counter: the baseline was 2 and later reached 52 exactly after 50 counted steps. The parser remains locked behind the exact-device fingerprint and rejects resets or implausible jumps; it is not treated as generic FTMS.

Health Connect is optional and requires Android 9 or later with Google Play services. The app requests only write permissions for Exercise, Steps, and Distance; it never reads health history. After a run started by this app, observed through authoritative Running, and ended by a confirmed STOP, one Walking exercise plus positive measured steps and positive validated treadmill distance are written atomically. Interrupted/reconnected tails, missing values, and zero values are omitted. A durable on-device retry queue and stable IDs keep multiple pending workouts safe without duplicate records.

Whether another app displays those records depends on that app's Health Connect support and data-source settings. Verify the result in Health Connect first; import into Huawei Health is not promised by this project.

## How this was built

This project started as a read-only BLE inspector because motor control had not yet been proven. Development followed an evidence-first sequence:

1. Passive scans identified the treadmill and captured its complete GATT structure.
2. The standard Fitness Machine Service and FTMS command opcodes were identified.
3. The firmware's nonconforming detail was isolated: Control Point `2AD9` advertises **Write Without Response + Indicate** rather than the standard Write + Indicate combination.
4. A supervised one-shot build sent only Request Control and logged the correlated indication.
5. A second supervised test proved target 1.0 km/h, Start, real running telemetry/status, STOP, deceleration, and stopped status.
6. The diagnostic build was promoted into this focused controller with session-bound permission, strict fingerprinting, serialized command/indication matching, STOP pre-emption, recovery locks, and automated protocol tests.

No guessed proprietary motor packet is used. The vendor characteristics are read only for fingerprinting; every motion command is a standard FTMS opcode sent with the write mode proven on this firmware. See [PROTOCOL_NOTES.md](PROTOCOL_NOTES.md) for the exact evidence.

## Build from source

Requirements:

- JDK 17
- Android SDK 36 and Build Tools 36.0.0
- Git

```bash
git clone https://github.com/thomaswilkinson2-hub/mobvoi-n4092a-treadmill-controller.git
cd mobvoi-n4092a-treadmill-controller
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

The Gradle wrapper pins Gradle 9.1.0. The project pins Android Gradle Plugin 9.0.1, Kotlin/Compose compiler 2.2.10, and Compose BOM 2026.03.01.

The debug APK is written under `app/build/outputs/apk/debug/`. Creating an upgrade-compatible public release also requires the private release key; maintainers should follow [docs/RELEASING.md](docs/RELEASING.md). Signing credentials and APK binaries are never committed.

## Privacy, security, and contributions

Bluetooth work happens entirely on-device. Diagnostics exports are created only when requested, but can contain nearby devices' names, addresses, raw advertisements, and the connected treadmill's traffic. Review and redact them before posting publicly. Read [PRIVACY.md](PRIVACY.md) for details.

- Report vulnerabilities privately as described in [SECURITY.md](SECURITY.md).
- Read [CONTRIBUTING.md](CONTRIBUTING.md) before proposing protocol or motor-control changes.
- See [CHANGELOG.md](CHANGELOG.md) for release history.

## Licence and trademark

Source code is licensed under the [Apache License 2.0](LICENSE). Mobvoi is a trademark of its respective owner. This independent project is not affiliated with, sponsored by, or endorsed by Mobvoi.
