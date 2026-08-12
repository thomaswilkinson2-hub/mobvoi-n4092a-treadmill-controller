# Changelog

All notable changes to this project are documented here.

## [0.5.0] - 2026-08-12

Measured steps and optional Health Connect beta.

### Added

- Decoding of the verified N4092A's measured step counter, proven by a manually counted 50-step capture and locked behind the existing exact-device fingerprint.
- Validated treadmill-distance deltas, while retaining the phone estimate for display only.
- Opt-in, write-only Health Connect export of a Walking exercise, positive measured steps, and positive treadmill-measured distance after a fully observed and confirmed stop.
- Durable retry with stable record IDs, permission rechecks, Manage data, and Unlink controls.

### Changed

- Removed the large pink emergency header and moved the sole 72dp red STOP into a pinned central-controller region above scrollable speed/statistics content.
- Tools and Health Connect actions are unavailable whenever motion may be active; reconnect progress keeps the physical-switch warning visible.

### Safety and privacy

- Vendor step decoding requires the exact verified controller, reserved extension bit, and exact three-byte extension length; decreases and implausible jumps invalidate the metric.
- Interrupted sessions and reconnect-only running tails are never exported.
- Health Connect receives no read permission, no zero/missing metrics, and no phone-estimated distance.
- The app still has no Internet permission, account, analytics, advertising, or cloud service.

### Validation status

- Automated unit tests, Android lint, and debug assembly pass.
- Physical Health Connect/OHealth display acceptance and the detailed 1.5/2.0 km/h production workflow remain pending, so this is a beta pre-release.

## [0.4.3] - 2026-08-12

Single-STOP interface cleanup.

### Changed

- Removed the duplicate large STOP button from the scrolling controller content while the treadmill may be moving.
- Retained the fixed emergency STOP bar directly below the connected-device panel, including its assertive accessibility announcement and physical-stop confirmation flow.
- The large in-page primary control is now Start-only and is enabled only when the treadmill has fresh stationary evidence.

### Validation status

- The owner physically confirmed that 0.4.2 can reconnect to the already-running treadmill and restore control without a power cycle.
- Automated unit tests, lint, and the debug build pass after the UI cleanup.
- Detailed 1.5/2.0 km/h production-flow acceptance remains pending.

## [0.4.2] - 2026-08-12

Running-reconnect fingerprint correction.

### Fixed

- The same verified treadmill no longer becomes control-locked when the final six bytes of its 12-byte address-echo characteristic change between observed sessions.
- Fingerprinting now validates that characteristic's fixed 12-byte length and address-derived six-byte prefix while retaining the exact BLE address, name, firmware revisions, GATT layout/properties, feature/range values, second vendor value, and active-subscription checks.

### Evidence and safety

- The failed 0.4.1 capture showed fresh Manual mode and continuous 1.0 km/h telemetry, but no Request Control or motion command was sent because the changing suffix failed the overly strict profile check.
- Reconnection still sends only Request Control automatically. Start and target speed are never replayed, and −/+ remains locked until a fresh grant plus current-session running evidence and aligned speed are present.
- Supervised physical reconnect validation remains required before leaving beta.

## [0.4.1] - 2026-08-12

Reconnect-while-running beta fix.

### Changed

- A fresh connection can re-acquire FTMS control of the verified treadmill while its belt is already running; stopping and restarting the treadmill is no longer required solely to restore the app controls.
- Recovered controls align their target to the freshly observed current speed before enabling 0.5 km/h adjustments.
- The main guidance now distinguishes best-effort background Bluetooth continuity from safe recovery after Android drops the connection or app process.

### Safety

- Every reconnected GATT session must issue its own Request Control procedure and receive a correlated success response.
- Recovery never automatically sends Start and never replays the target speed from the previous connection.
- Fresh positive current-session telemetry aligned to a supported speed step plus current Running/Manual-mode evidence is required before adopting an already-running session, and adoption is forbidden after this app has attempted Start in that session; early target-speed telemetry during its own Start countdown therefore remains insufficient.
- STOP remains available whenever motion may be active, including during reconnect and control recovery.

### Validation status

- Automated regression coverage verifies fresh-session control acquisition, running-state adoption, target alignment, command gating, and the no-automatic-Start/no-target-replay invariants.
- Pending beta acceptance: the supervised reconnect-while-running procedure and the previously documented repeated 1.5/2.0 km/h production workflow.

## [0.4.0] - 2026-08-11

Public beta release.

### Added

- Focused everyday Start, STOP, increase-speed, and decrease-speed controller.
- Phone-calculated session time and estimated distance based on authoritative FTMS state and monotonic elapsed time.
- Independent, wrapping connected-device identity panel.
- Public build, privacy, security, contribution, protocol, and release documentation.
- GitHub Actions verification and Dependabot configuration.

### Safety

- Exact captured-device and firmware fingerprint gate.
- Session-bound control grant and WNR compatibility transport.
- Correlated FTMS indication handling, serialized procedures, STOP pre-emption, and recovery lock after ambiguous motion commands.
- Fresh stopped-status plus zero-speed requirement before normal stop completion.

### Validation status

- Physically proven: Request Control, target 1.0 km/h, Start, real running status, STOP, deceleration, and stopped/idle state.
- Pending beta acceptance: repeated 1.5/2.0 km/h adjustments and repeat Start through the production UI.

## [0.3.0] - 2026-08-11

- Promoted the hardware-test flow into a simplified local controller.
- Added repeated Start and speed-command support with conservative recovery behaviour.

## [0.2.0] - 2026-08-11

- Added a one-device-gated supervised Request Control and minimum-speed Start/STOP experiment.

## [0.1.0] - 2026-08-11

- Initial read-only BLE scanner, GATT inspector, packet logger, and JSON exporter.
