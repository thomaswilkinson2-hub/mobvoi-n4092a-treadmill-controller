# Google Play and Health Connect submission notes

This file records the declarations for the current `uk.co.tomwilkinson.n4092aremote` build. It is guidance for Play Console submission, not legal advice.

## App category and health declaration

- App category: Health & fitness.
- Health feature: Activity and fitness.
- Health Connect access: write only.
- Declared data types: Exercise sessions, Steps, and Distance.

Suggested Health apps form explanations:

- **Exercise:** “After the user starts and stops the verified treadmill in the app, the app writes one Walking exercise session so the completed walk appears in the user's chosen Health Connect-compatible apps.”
- **Steps:** “The verified treadmill sends a measured hardware step counter. After a fully observed completed walk, the app writes the positive measured step delta. Missing, reset, implausible, interrupted, or reconnect-only data is not written.”
- **Distance:** “The verified treadmill sends total distance. After a fully observed completed walk, the app writes a positive monotonic treadmill-distance delta. Phone-estimated distance is never written to Health Connect.”

Do not declare read access, background health access, location routes, heart rate, calories, medical data, or any other data type.

## Data safety summary

- The app has no Internet permission, account, ads, analytics, or cloud backend.
- Bluetooth data and Health Connect preparation are processed on-device.
- Health records are written only to the user's on-device Health Connect store after opt-in.
- No health data is collected by or shared with the developer.
- Completed workouts may be queued in private app preferences until insertion succeeds; each is cleared after success and the full queue is cleared on Unlink.
- Users can revoke permissions or delete records in Health Connect, and uninstalling removes private app data.

The Play listing privacy-policy URL and Health Connect rationale must both point to:

`https://github.com/thomaswilkinson2-hub/mobvoi-n4092a-treadmill-controller/blob/main/PRIVACY.md`

## Submission checklist

1. Create/upload the signed Android App Bundle from the same long-lived release key. GitHub APK users signed with that key remain on the same identity, although Play App Signing setup must be chosen carefully.
2. Complete **App content → Health apps** with the three explanations above.
3. Complete Data safety consistently with [../PRIVACY.md](../PRIVACY.md).
4. Supply the public privacy URL and complete the store listing, content rating, target audience, screenshots, and testing instructions.
5. Use an internal/closed testing track before production. Test permission grant/denial/revocation, retry, no duplicates, and record visibility in Health Connect.
6. Make clear in review notes that motor controls unlock only for the single owner-unit fingerprint; Health Connect can be reviewed without moving hardware by inspecting the permission/rationale UI.

Health Connect data-type access is allow-listed for the package through the Play declaration. Submitting a build without the required declaration can make the permissions unavailable to published users.
