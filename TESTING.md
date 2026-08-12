# Testing and physical validation

## Automated verification

With JDK 17 and Android SDK 36 configured, run:

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

The JVM suite covers FTMS parsing and commands, exact fingerprinting, session-bound grants, safe Start/STOP ordering, timeout locks, reconnect adoption, measured step/distance validation, full-session Health export eligibility, Health Connect records, permission changes, durable retry, and de-duplication.

An emulator can validate layout, permissions, navigation, export, and lifecycle behaviour. It cannot validate Android GATT timing or physical motion.

## Completed physical validation

The supervised 11 August 2026 proof run conclusively established this sequence on the owner's unit:

1. Request Control `00` succeeded with `80 00 01`.
2. Set Target Speed `02 64 00` succeeded with `80 02 01`.
3. Start `07` succeeded with `80 07 01`.
4. Fitness Machine Status reported Started and Treadmill Data reported 1.0 km/h.
5. STOP `08 01` succeeded with `80 08 01`.
6. Telemetry decelerated through 0.8, 0.7, 0.5, 0.4, 0.2, and 0.0 km/h; status reported Stopped and training returned to Idle.
7. A redundant STOP while idle also succeeded.

The private source capture is `mobvoi-ble-report-20260811-164522.json`. It is not committed because it also contains identifiers and advertisements from nearby Bluetooth devices. Its relevant command/state evidence is transcribed in [PROTOCOL_NOTES.md](PROTOCOL_NOTES.md).

## Version 0.4.2+ reconnect-while-running acceptance

This supervised check verifies the new recovery path. It is specifically testing safe re-acquisition after Android loses the Bluetooth connection; it is not testing uninterrupted background operation. The app does not run a foreground service, so retaining the original connection while backgrounded is best-effort.

Preparation:

- Clear the area and use the treadmill as normal.
- Keep the physical power switch immediately reachable throughout the test.
- Keep the phone close to the treadmill and begin at 1.5 km/h or another speed that is exactly on a reported 0.5 km/h step.
- Stop immediately if the independent device panel does not show the verified `Mobvoi WTM` name and address.

Procedure:

1. Install the current beta, connect, start at 1.0 km/h, wait for **RUNNING**, then increase to 1.5 km/h.
2. With the belt still running and the physical switch in reach, leave the app long enough for the Bluetooth connection to be lost. If Android preserves the connection, use the app's **DISCONNECT** control to exercise the same recovery path; do not power-cycle the treadmill.
3. Return to the app and reconnect to the verified `Mobvoi WTM`.
4. Confirm the app performs a fresh Request Control procedure for the new Bluetooth session. It must not send Start (`07`) and must not replay the previous target-speed command during reconnection.
5. Wait for the app to adopt the current running session from fresh running/manual-mode evidence and live telemetry. Confirm its target is aligned to the current 1.5 km/h reading before either speed button becomes available.
6. Tap **+ 0.5** once and confirm the treadmill/display reaches 2.0 km/h.
7. Tap **− 0.5** once and confirm the treadmill/display returns to 1.5 km/h.
8. Tap the central **STOP TREADMILL** button and wait for fresh Stopped status plus post-STOP 0.0 km/h telemetry.
9. Open **Tools**, export the complete report, and retain it privately with the build record.

Expected post-reconnect command history:

```text
00
02 C8 00
02 96 00
08 01
```

The reconnect portion must begin with Request Control (`00`). There must be no Start (`07`) or unsolicited Set Target Speed (`02 ...`) between reconnect and the user's first ± tap. If the app cannot prove the current session is running, −/+ must stay disabled while STOP remains available; use the physical switch rather than restarting the belt to unlock the app.

## Existing production-control acceptance run

The remaining hardware acceptance item is the everyday speed-adjustment and repeat-Start workflow. The target-speed opcode and Write Without Response/indication transport are physically proven at 1.0 km/h; this short run verifies the production UI and repeated targets without testing the 6.0 km/h ceiling.

Preparation:

- Clear the area and use the treadmill as normal.
- Keep the physical power switch immediately reachable.
- Keep the phone awake and close to the treadmill.
- Stop if the connected device panel does not show the verified `Mobvoi WTM` identity.

Procedure:

1. Install the current beta and connect through the main screen.
2. Wait for **Treadmill ready**.
3. Tap **START AT 1.0 KM/H**, confirm Start, and wait for **RUNNING**.
4. Tap **+ 0.5** once and confirm the treadmill/display reaches 1.5 km/h.
5. Tap **+ 0.5** again and confirm 2.0 km/h.
6. Tap **− 0.5** and confirm 1.5 km/h.
7. Tap the central **STOP TREADMILL** button and wait for the app to return to **STOPPED**.
8. Confirm the phone-calculated time and estimated distance are non-zero and plausible.
9. Start again in the same Bluetooth connection, wait for **RUNNING**, then tap STOP.
10. Open **Tools**, export the complete report, and retain it privately with the build record.

Expected command history:

```text
00
02 64 00, 07
02 96 00
02 C8 00
02 96 00
08 01
02 64 00, 07
08 01
```

Every command must use the captured firmware's Write Without Response mode, and each must receive its correlated successful Control Point indication before the next motion command.

## Completed measured-step proof

The supervised 12 August 2026 walk proved the extension on the owner's treadmill:

1. The two-byte little-endian value at packet offsets 14–15 began at 2.
2. After exactly 50 counted footfalls it reached 52.
3. It reached 53 after one additional footfall before export.
4. Every observed value from 0 through 53 was monotonic; the third extension byte stayed 0.

The private capture is `mobvoi-ble-report-20260812-113641.json`; it is not committed because it contains nearby-device identifiers. Production decoding requires the exact fingerprint, reserved bit 13, and exactly three extension bytes. A counter decrease or implausible jump invalidates Health export.

## Health Connect acceptance

Use Android 9 or later with Health Connect available. Complete these settings steps only while the belt is stopped.

1. Tap **CONNECT** in the Health Connect card and grant Exercise, Steps, and Distance write access.
2. Confirm the app requests no read permissions.
3. Run from fresh 0.0 telemetry, count at least 50 steps, then tap **STOP TREADMILL**.
4. Wait for fresh Stopped status and 0.0 telemetry; confirm the app reports the workout saved.
5. In Health Connect, verify one Walking exercise with matching times, measured steps, and treadmill distance. A zero or missing metric must be absent.
6. Relaunch or retry repeatedly and confirm no duplicate workout appears.
7. Revoke a permission before a completed run, confirm the pending workout is retained, re-grant, then tap **RETRY SAVE**.
8. Reconnect while already running, then STOP; confirm the partial reattached tail is not exported.
9. Tap **UNLINK** and confirm future walks are not written. Delete existing records separately in Health Connect if desired.
10. If testing OHealth, enable its Health Connect access and see whether that installed version imports Walking/Steps/Distance. Downstream display is consumer-specific and not guaranteed.

## Layout acceptance

Check both light and dark theme at:

- 320 dp portrait width.
- Short landscape height.
- 200% font scale.
- A deliberately long device name.

The device panel must wrap without clipping. Whenever motion may be active, exactly one large red STOP must remain pinned at the top of the central controller above scrollable speed/statistics content; the rejected pink warning header must not return. Tools and Health Connect actions must be hidden during motion. When stopped, one central Start button is enabled only after fresh stationary evidence.

## Safety and failure expectations

- Start is never automatic and always resets the target to 1.0 km/h before opcode `07`.
- The ± buttons stay disabled until Fitness Machine Status reports Started; an early 1.0 telemetry packet during countdown is insufficient.
- After reconnecting to a belt that is already running, ± stays disabled until a fresh Request Control success, current Running/Manual-mode evidence, and positive current-session telemetry aligned to a supported speed step are all present. The adopted target is aligned to the current reported speed.
- Reconnection never sends Start and never replays a target-speed command automatically.
- STOP becomes available before either motion-stage Start command and remains available after control loss or an ambiguous response.
- A target/Start timeout locks further Start and speed commands until reconnect, but does not lock STOP.
- STOP acknowledgement means the command was accepted, not that the belt is stationary. Normal completion needs a fresh Stopped status plus post-STOP 0.0 telemetry.
- If Bluetooth STOP fails or the connection is lost while motion is possible, use the physical switch immediately.
- A different address, firmware value, characteristic layout/property, stable fingerprint field, address-derived vendor prefix, or missing subscription keeps all motor controls locked.
