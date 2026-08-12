package uk.co.tomwilkinson.mobvoiinspector.health

import java.time.Instant
import java.time.ZoneOffset
import uk.co.tomwilkinson.mobvoiinspector.protocol.CompletedWorkoutSnapshot

/**
 * Converts an authoritative completed session into the durable Health Connect snapshot.
 *
 * [zoneOffsetAt] is injected so callers can resolve each boundary with the device's current
 * [java.time.ZoneId] rules while this mapper remains deterministic and straightforward to test.
 * A [Result] is returned because protocol snapshots can also be constructed outside the normal
 * accumulator path; invalid input must not crash a Bluetooth/session coroutine.
 */
fun CompletedWorkoutSnapshot.toPendingHealthWorkout(
    zoneOffsetAt: (Instant) -> ZoneOffset,
): Result<PendingHealthWorkout> = runCatching {
    require(activeDurationMillis > 0L) { "A zero-duration workout cannot be saved." }
    require(endTimeEpochMs > startTimeEpochMs) {
        "Workout end must be after its start."
    }

    // Health Connect has no field for marking a DistanceRecord as an estimate. Omit distance
    // unless the verified treadmill supplied a monotonic measured delta for the full session.
    val distanceKm = treadmillDistanceKm
    require(distanceKm == null || (distanceKm.isFinite() && distanceKm >= 0.0)) {
        "Treadmill distance must be a finite, non-negative value."
    }
    val distanceMeters = (distanceKm ?: 0.0) * METRES_PER_KILOMETRE
    require(distanceMeters.isFinite()) { "Workout distance is too large." }

    val startTime = Instant.ofEpochMilli(startTimeEpochMs)
    val endTime = Instant.ofEpochMilli(endTimeEpochMs)
    PendingHealthWorkout(
        workoutId = workoutId,
        startEpochMillis = startTimeEpochMs,
        endEpochMillis = endTimeEpochMs,
        startZoneOffsetSeconds = zoneOffsetAt(startTime).totalSeconds,
        endZoneOffsetSeconds = zoneOffsetAt(endTime).totalSeconds,
        distanceMeters = distanceMeters,
        measuredSteps = measuredSteps ?: 0L,
    )
}

private const val METRES_PER_KILOMETRE = 1_000.0
