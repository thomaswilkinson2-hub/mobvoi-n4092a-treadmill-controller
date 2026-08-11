# Maintainer release guide

Official releases use a long-lived signing key stored outside the repository. The key, passwords, signing properties, and generated APKs must never be committed or uploaded as workflow artifacts.

## One-time signing setup

Create a release keystore in a private, backed-up location. Keep an offline backup of both the keystore and its passwords. Losing the key prevents future APKs from upgrading installed copies.

Provide the four signing values from a password manager or protected local keychain:

```bash
export MOBVOI_RELEASE_STORE_FILE=/absolute/private/path/n4092a-treadmill-remote-release.jks
export MOBVOI_RELEASE_STORE_PASSWORD='load securely; do not commit'
export MOBVOI_RELEASE_KEY_ALIAS=n4092a-remote
export MOBVOI_RELEASE_KEY_PASSWORD='load securely; do not commit'
```

The corresponding Gradle properties are `mobvoiStoreFile`, `mobvoiStorePassword`, `mobvoiKeyAlias`, and `mobvoiKeyPassword`. Environment variables are preferable to putting secrets on a command line. If signing values are absent, contributors can still build and test debug variants; an official signed release cannot be reproduced without the maintainer key.

## Release checks

1. Update `versionCode`, `versionName`, `CHANGELOG.md`, and release notes.
2. Commit the release source and create the annotated `vX.Y.Z` tag locally. Build only
   from that clean, tagged tree so the APK's version-control metadata identifies its source.
3. Run a clean verification and signed build:

   ```bash
   ./gradlew clean :app:testDebugUnitTest :app:lintDebug :app:assembleRelease
   ```

4. Verify the APK with the Android SDK tool:

   ```bash
   apksigner verify --verbose --print-certs app/build/outputs/apk/release/app-release.apk
   ```

5. Copy the APK to a temporary `dist/` directory using the public name:

   ```text
   mobvoi-n4092a-treadmill-controller-vX.Y.Z.apk
   ```

6. Generate `SHA256SUMS.txt`, install the APK on a test device, and complete the applicable acceptance steps in [../TESTING.md](../TESTING.md).
7. Push the verified commit and tag, wait for GitHub CI to pass, then create a GitHub Release containing the named APK and checksum file.
8. Put the APK SHA-256 and signer-certificate SHA-256 in the release notes.

The public GitHub Actions workflow intentionally builds only the debug variant. Repository secrets are not required and the private release key is never uploaded to GitHub.
