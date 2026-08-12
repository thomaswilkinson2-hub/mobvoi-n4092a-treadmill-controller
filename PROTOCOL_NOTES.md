# Mobvoi N4092A protocol evidence

Evidence dates: 11–12 August 2026.

## Conclusion

Bluetooth control is physically proven on the owner's Mobvoi Home N4092A. The treadmill presents as `Mobvoi WTM` at Android address `0E:53:5A:02:38:4D` and implements the standard FTMS command opcodes through a nonconforming Control Point transport: characteristic `2AD9` advertises Write Without Response + Indicate (`0x24`) instead of the FTMS-required Write + Indicate (`0x28`).

The firmware accepts commands written without response and returns correctly correlated FTMS indications. No vendor-specific motor packet is required or used.

## Evidence provenance

Private passive discovery captures:

- `mobvoi-ble-report-20260811-154543.json`
- `mobvoi-ble-report-20260811-154616.json`

Private control-session captures:

- `mobvoi-ble-report-20260811-164255.json` — prefix captured before the commands
- `mobvoi-ble-report-20260811-164522.json` — cumulative complete session and authoritative control record

These pairs are cumulative prefixes/supersets rather than independent replications.

The raw JSON is deliberately not published: each scan also records names, addresses, and raw advertisements from unrelated nearby Bluetooth devices. The command bytes, timing, state transitions, and compatibility fingerprint needed to audit this controller are transcribed below.

## Exact command evidence

All timestamps below are from the complete `164522` report.

| Procedure | TX | Successful indication | TX-to-indication |
|---|---|---|---:|
| Request Control | `00` | `80 00 01` | 94 ms |
| Target 1.00 km/h | `02 64 00` | `80 02 01` | 91 ms |
| Start / Resume | `07` | `80 07 01` | 86 ms |
| STOP | `08 01` | `80 08 01` | 92 ms |
| Redundant STOP while idle | `08 01` | `80 08 01` | 85 ms |

The protocol did not send Start until the target-speed success indication arrived.

Independent treadmill-state evidence confirms physical execution:

- Treadmill Data reported 1.00 km/h immediately after Start was transmitted.
- Fitness Machine Status later emitted `04 00 00` (Started/Resumed).
- Training Status changed to Manual mode.
- After STOP, Training Status changed to Post-workout.
- Speed decelerated `1.0 → 0.8 → 0.7 → 0.5 → 0.4 → 0.2 → 0.0 km/h`.
- Fitness Machine Status emitted `02 01 00` (Stopped) and Training Status returned to Idle.
- No control timeout, rejection, non-zero GATT status, or failed inspection operation occurred.

STOP acknowledgement preceded Stopped status by about 3.5 seconds and zero-speed telemetry by about 3.8 seconds. The controller therefore treats the acknowledgement as command acceptance only and waits for fresh stopped plus zero-speed evidence before declaring normal completion.

## Identity and controller gate

The production WNR controller path is enabled only when the current GATT session has matched all captured evidence:

- Address `0E:53:5A:02:38:4D` and name `Mobvoi WTM`.
- Exact 13-characteristic FTMS layout and property masks, including `2AD9 = 0x24`.
- Hardware `1.0.1`, firmware `2.6.4`, and software `1.0.4`.
- Fitness Machine Feature `44 12 00 00 01 00 00 00`, including Speed Target Setting.
- Supported Speed Range `64 00 58 02 32 00` = 1.0–6.0 km/h in 0.5 steps.
- Vendor read `a580… = 00`.
- Address-echo read `62b8… = 4D 38 02 5A 53 0E 30 30 30 30 30 30`.
- Active Treadmill Data, Fitness Machine Status, and Control Point subscriptions.

The model/manufacturer BLE strings themselves are placeholders, so the N4092A model designation comes from the owner's physical label and isolated device context. The unusually strict fingerprint prevents a related or changed Mobvoi product from inheriting this owner-unit exception.

## Telemetry, measured steps, and local estimates

The treadmill reports target speed 1.0 km/h during its normal countdown, roughly 3.5 seconds before the authoritative Started status. Positive Treadmill Data therefore means motion may be possible and exposes STOP, but it does not enable speed changes. Only Fitness Machine Status opcode `04` promotes the controller to Running.

During the unloaded proof run, elapsed time, total distance, energy, and the non-standard three-byte extension stayed at zero. The 12 August loaded walk proved that the standard FTMS distance and elapsed-time fields advance during use and that the extension carries steps for this verified controller.

In private capture `mobvoi-ble-report-20260812-113641.json`, all 165 Treadmill Data packets were 17 bytes with flags `0x2484`. Standard fields ended at offset 13. Bytes 14–15 formed a monotonic UInt16 little-endian counter through every integer from 0 to 53; byte 16 remained zero. At the manual-count baseline the raw counter was 2, and after exactly 50 counted footfalls it was 52. It reached 53 after one extra footfall before export. The feature value also advertises Step Count support.

Because FTMS assigns no standard Treadmill Data step field and bit 13 is reserved, this remains an N4092A vendor extension. Decoding requires the full production fingerprint, bit 13, and exactly three trailing bytes. Session totals use monotonic deltas; a decrease or physically implausible forward jump invalidates the metric. The same rules validate treadmill distance. The phone integrates observed speed for on-screen fallback only; estimated distance is not written as measured Health Connect data.

Health export is armed only after this app successfully completes its explicit Start sequence, then begins on the authoritative Running event. Reconnected, interrupted, console-started, or pause-resume tail sessions therefore cannot be written as full workouts.

## Production safety invariants

- Request Control is performed automatically once per verified GATT session and cannot move the belt.
- Start is always explicit and always sends/acknowledges target 1.0 before opcode `07`.
- Speed changes use only 0.5 km/h steps inside 1.0–6.0 and update the confirmed target only after `80 02 01`.
- Control Point procedures are serialized and indications are matched by service, characteristic, GATT session, and request opcode.
- A failed/ambiguous WNR target or Start procedure taints that session for further motion commands because FTMS has no transaction ID. Reconnect is required; STOP remains usable.
- STOP intent is latched synchronously before cancelling an active Start/speed job, preventing opcode `07` or a queued adjustment from being sent after the user taps STOP.
- The WNR STOP transport is latched to the verified GATT session and cannot disappear because a later diagnostic refresh temporarily changes live analysis.
- Connection loss never proves stopping; physical-switch guidance remains visible whenever motion may be active.
- Vendor-specific characteristics are read/logged for fingerprinting but never written blindly.

## Running reconnect fingerprint correction

The first version 0.4.1 reconnect capture found that the 12-byte vendor characteristic
`62b817cb-47db-c59e-b675-1a66e37a5196` is not entirely static:

- stopped capture: `4D 38 02 5A 53 0E 30 30 30 30 30 30`
- running reconnect: `4D 38 02 5A 53 0E 9D 2A D3 04 0F D4`

The first six bytes remain the exact treadmill address in reverse order; the final six are
observed changing between sessions. Version 0.4.2 therefore checks the fixed 12-byte length and exact address
prefix, but does not use the volatile suffix as identity. All other exact address, name,
firmware, GATT-layout, feature/range, stable vendor-value, and subscription gates remain.

The failed 0.4.1 report also proved why control did not recover: it contained fresh `2AD3`
Manual mode and repeated `2ACD` 1.00 km/h telemetry, but no `2AD9` Request Control write.
The overly strict suffix comparison prevented the controller profile from becoming ready.

## FTMS command reference

| Operation | TX | Success response |
|---|---|---|
| Request Control | `00` | `80 00 01` |
| Set 1.00 km/h | `02 64 00` | `80 02 01` |
| Set 1.50 km/h | `02 96 00` | `80 02 01` |
| Set 2.00 km/h | `02 C8 00` | `80 02 01` |
| Start / Resume | `07` | `80 07 01` |
| STOP | `08 01` | `80 08 01` |

The Android characteristic-write callback confirms only local GATT write completion. Only the correlated `2AD9` indication completes the FTMS procedure. Fitness Machine Status `2ADA` is operational state evidence, not a command acknowledgement.
