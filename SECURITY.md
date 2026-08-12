# Security policy

## Supported versions

| Version | Supported |
|---|---|
| 0.4.2 beta | Yes |
| 0.4.1 beta and earlier builds | No |

## Report a vulnerability privately

Do not open a public issue for a vulnerability. Use this repository's **Security** tab and choose **Report a vulnerability** to create a private GitHub Security Advisory. Include the affected version, Android version, reproduction steps, and impact. Do not attach unredacted BLE reports unless the private report genuinely requires them.

The maintainer will acknowledge a valid report as soon as practical, investigate it, and coordinate a fix or disclosure. This is a small independent project, so no guaranteed response-time service level is offered.

## Motor-control safety

A behaviour that can issue an unintended motion command, hide or delay STOP, accept a stale response, bypass the exact-device gate, or continue after ambiguous control state should be treated as security- and safety-sensitive.

Do not test a suspected motor-control vulnerability on an occupied or unattended treadmill. Keep the physical power switch in reach and describe the issue privately first.

## Release authenticity

Official binaries are attached to this repository's GitHub Releases and include an APK SHA-256 checksum plus the signing-certificate SHA-256 fingerprint. A differently signed APK is a separate build and will not receive compatible upgrades from this project.
