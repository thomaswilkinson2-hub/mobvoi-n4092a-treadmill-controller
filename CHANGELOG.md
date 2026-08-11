# Changelog

All notable changes to this project are documented here.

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
