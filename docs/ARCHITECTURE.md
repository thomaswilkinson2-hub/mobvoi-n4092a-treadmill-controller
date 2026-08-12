# Architecture

## Product boundary

The app is a local Android BLE controller. It has no server and no Internet permission. The only public launcher flow is the on-device UI; no external component can request Start.

## Layers

- `ble/` owns Android scanning, one active GATT session, serialized ATT operations, subscriptions, stale-callback rejection, and packet logging.
- `protocol/` parses FTMS values, encodes standard commands, matches Control Point indications, owns session-scoped permission/recovery state, and calculates local session estimates.
- `data/` fingerprints the verified treadmill, applies controller safety policy, coordinates Start/speed/STOP procedures, and exports diagnostics.
- `health/` maps final full-session snapshots into write-only Health Connect records, persists a FIFO of pending retries, rechecks permissions, and inserts each workout atomically with stable IDs.
- `ui/` presents the simple controller first and keeps scanner/GATT/log tools behind **Tools**.

## Control flow

1. Scan and connect.
2. Inspect all services and read the exact compatibility fingerprint.
3. Subscribe to Treadmill Data, Fitness Machine Status, and Control Point.
4. Request FTMS control. This is non-motion preparation.
5. For Start, set and confirm 1.0 km/h before sending Start.
6. Enable ± controls only after authoritative Machine Status reports Running.
7. Serialize each target change and require its matching success indication.
8. On STOP, cancel queued motion work, prioritize opcode `08 01`, then wait for fresh Stopped status and post-STOP zero speed.

The captured firmware uses standard FTMS opcodes but exposes Control Point as Write Without Response + Indicate. That transport is enabled only by the exact compatibility profile and is latched to the current session so a later diagnostics refresh cannot remove the emergency STOP route.

## Session measurements and Health Connect

The raw treadmill counters remain available in diagnostics. A separate accumulator starts only at authoritative Running, uses monotonic time, integrates observed speed, validates exact-device step and distance deltas, retains display totals through Pause/Stopped, and marks active work interrupted on disconnect. It never influences motor-control decisions.

Health export has a stricter boundary: it is armed only by this app's successfully accepted Start sequence and finalized only after the app's STOP plus fresh Stopped and zero-speed evidence. Reattached or interrupted tails cannot be exported. Health Connect receives a Walking exercise and only positive validated treadmill measurements; phone estimates remain display-only. The integration has no read permissions and remains independent of BLE safety/control.
