## Summary

Describe the problem, the chosen solution, and why it is appropriate.

## Verification

- [ ] `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` passes.
- [ ] Visible changes were checked at narrow width and enlarged text.
- [ ] No local paths, raw BLE captures, APKs, signing files, or credentials are included.

## Motor-control safety (if applicable)

- [ ] Start remains explicit and begins at the minimum speed.
- [ ] STOP remains prioritized and visible through ambiguous states.
- [ ] Command completion requires the correlated FTMS indication.
- [ ] Session/fingerprint/recovery gates are preserved or strengthened.
- [ ] New protocol behaviour includes evidence and automated tests.

Use “Not applicable” with a short explanation when this change cannot affect motor control.
