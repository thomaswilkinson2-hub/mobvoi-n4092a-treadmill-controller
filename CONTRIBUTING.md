# Contributing

Thanks for helping improve this project. Changes are welcome, but motor-control code has a higher evidence and review bar than a normal Android UI.

## Before opening a change

1. Search existing issues and pull requests.
2. For a bug, state the app version, Android version, connection state, expected result, and actual result.
3. Redact Bluetooth reports before sharing them. They can contain addresses and raw advertisements from unrelated nearby devices.
4. Discuss broad compatibility or protocol changes in an issue before implementation.

## Development setup

Use JDK 17 and Android SDK 36, then run:

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

Do not add local SDK paths, signing properties, APKs, keystores, or raw capture JSON to a commit.

## Motor-control rules

- Never guess or bulk-probe motor commands.
- Keep Start explicit; do not add automatic, scheduled, background, network, or external-intent Start.
- Preserve STOP priority and physical-switch guidance for every ambiguous state.
- Treat an Android write callback as transport completion only. A command completes only on its correlated FTMS Control Point indication.
- Keep control grants, quirks, response waiters, and recovery state bound to the current GATT session.
- Do not broaden the exact-device gate without passive evidence, a supervised minimum-speed validation, and tests.
- A new treadmill fingerprint belongs behind its own explicit compatibility profile; it must not weaken the existing profile.
- Vendor characteristics must not be written without documented evidence and deliberate review.

Protocol changes should include command bytes, characteristic properties, response bytes, state evidence, failure behaviour, and a reproducible test. Physical validation must be supervised beside an unloaded treadmill with its power switch in reach.

## Pull requests

Keep changes focused and explain why the chosen design is safe. Include unit tests for state/protocol changes and screenshots for visible UI changes. Confirm the full Gradle verification command passes.

By contributing, you agree that your contribution is licensed under the Apache License 2.0.
