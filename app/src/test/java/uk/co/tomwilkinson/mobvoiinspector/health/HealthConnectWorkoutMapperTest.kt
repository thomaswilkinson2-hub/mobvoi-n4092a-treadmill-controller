package uk.co.tomwilkinson.mobvoiinspector.health

import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.co.tomwilkinson.mobvoiinspector.protocol.CompletedWorkoutSnapshot

class HealthConnectWorkoutMapperTest {
    @Test
    fun `maps authoritative metrics and resolves each boundary offset independently`() {
        val snapshot = workout(
            phoneEstimatedDistanceKm = 0.08,
            treadmillDistanceKm = 0.05,
            measuredSteps = 50L,
        )
        val resolvedInstants = mutableListOf<Instant>()

        val result = snapshot.toPendingHealthWorkout { instant ->
            resolvedInstants += instant
            if (instant.toEpochMilli() == snapshot.startTimeEpochMs) {
                ZoneOffset.ofHours(1)
            } else {
                ZoneOffset.UTC
            }
        }

        assertTrue(result.isSuccess)
        val pending = result.getOrThrow()
        assertEquals(snapshot.workoutId, pending.workoutId)
        assertEquals(snapshot.startTimeEpochMs, pending.startEpochMillis)
        assertEquals(snapshot.endTimeEpochMs, pending.endEpochMillis)
        assertEquals(3_600, pending.startZoneOffsetSeconds)
        assertEquals(0, pending.endZoneOffsetSeconds)
        assertEquals(50.0, pending.distanceMeters, 0.0)
        assertEquals(50L, pending.measuredSteps)
        assertEquals(
            listOf(
                Instant.ofEpochMilli(snapshot.startTimeEpochMs),
                Instant.ofEpochMilli(snapshot.endTimeEpochMs),
            ),
            resolvedInstants,
        )
    }

    @Test
    fun `omits phone estimated distance and unavailable step measurement`() {
        val pending = workout(
            phoneEstimatedDistanceKm = 0.125,
            treadmillDistanceKm = null,
            measuredSteps = null,
        ).toPendingHealthWorkout { ZoneOffset.UTC }.getOrThrow()

        assertEquals(0.0, pending.distanceMeters, 0.0)
        assertEquals(0L, pending.measuredSteps)
    }

    @Test
    fun `rejects zero active duration without resolving offsets`() {
        var resolverCalled = false
        val result = workout(activeDurationMillis = 0L).toPendingHealthWorkout {
            resolverCalled = true
            ZoneOffset.UTC
        }

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        assertTrue(!resolverCalled)
    }

    @Test
    fun `rejects a non-positive timestamp interval safely`() {
        val result = workout(
            startTimeEpochMs = 20_000L,
            endTimeEpochMs = 20_000L,
        ).toPendingHealthWorkout { ZoneOffset.UTC }

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun `rejects invalid treadmill measurements safely`() {
        val invalidDistance = workout(
            phoneEstimatedDistanceKm = 0.1,
            treadmillDistanceKm = Double.NaN,
        ).toPendingHealthWorkout { ZoneOffset.UTC }
        val invalidSteps = workout(measuredSteps = -1L)
            .toPendingHealthWorkout { ZoneOffset.UTC }

        assertTrue(invalidDistance.isFailure)
        assertTrue(invalidSteps.isFailure)
    }

    private fun workout(
        startTimeEpochMs: Long = 10_000L,
        endTimeEpochMs: Long = 70_000L,
        activeDurationMillis: Long = 60_000L,
        phoneEstimatedDistanceKm: Double = 0.1,
        treadmillDistanceKm: Double? = 0.09,
        measuredSteps: Long? = 40L,
    ) = CompletedWorkoutSnapshot(
        workoutId = "workout-123",
        startTimeEpochMs = startTimeEpochMs,
        endTimeEpochMs = endTimeEpochMs,
        activeDurationMillis = activeDurationMillis,
        phoneEstimatedDistanceKm = phoneEstimatedDistanceKm,
        treadmillDistanceKm = treadmillDistanceKm,
        measuredSteps = measuredSteps,
    )
}
