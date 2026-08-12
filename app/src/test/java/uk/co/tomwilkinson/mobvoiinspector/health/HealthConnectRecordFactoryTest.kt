package uk.co.tomwilkinson.mobvoiinspector.health

import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthConnectRecordFactoryTest {
    private val factory = HealthConnectRecordFactory()

    @Test
    fun `creates one walking session with associated distance and measured steps`() {
        val workout = workout(distanceMeters = 18.25, measuredSteps = 50L)

        val records = factory.createRecords(workout)

        assertEquals(3, records.size)
        val exercise = records[0] as ExerciseSessionRecord
        val distance = records[1] as DistanceRecord
        val steps = records[2] as StepsRecord

        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_WALKING, exercise.exerciseType)
        assertEquals("Mobvoi N4092A treadmill walk", exercise.title)
        assertEquals(18.25, distance.distance.inMeters, 0.0)
        assertEquals(50L, steps.count)

        val expectedStart = Instant.ofEpochMilli(workout.startEpochMillis)
        val expectedEnd = Instant.ofEpochMilli(workout.endEpochMillis)
        val expectedStartOffset = ZoneOffset.ofHours(1)
        val expectedEndOffset = ZoneOffset.ofHours(1)
        records.forEach { record ->
            val interval = when (record) {
                is ExerciseSessionRecord -> listOf(
                    record.startTime,
                    record.endTime,
                    record.startZoneOffset,
                    record.endZoneOffset,
                )
                is DistanceRecord -> listOf(
                    record.startTime,
                    record.endTime,
                    record.startZoneOffset,
                    record.endZoneOffset,
                )
                is StepsRecord -> listOf(
                    record.startTime,
                    record.endTime,
                    record.startZoneOffset,
                    record.endZoneOffset,
                )
                else -> error("Unexpected record ${record::class}")
            }
            assertEquals(
                listOf(expectedStart, expectedEnd, expectedStartOffset, expectedEndOffset),
                interval,
            )
            assertEquals(Metadata.RECORDING_METHOD_ACTIVELY_RECORDED, record.metadata.recordingMethod)
            assertEquals("Mobvoi", record.metadata.device?.manufacturer)
            assertEquals("N4092A", record.metadata.device?.model)
            assertEquals(Device.TYPE_UNKNOWN, record.metadata.device?.type)
        }
        assertEquals("n4092a-1000000:exercise", exercise.metadata.clientRecordId)
        assertEquals("n4092a-1000000:distance", distance.metadata.clientRecordId)
        assertEquals("n4092a-1000000:steps", steps.metadata.clientRecordId)
    }

    @Test
    fun `omits zero metrics instead of writing misleading zero records`() {
        val records = factory.createRecords(workout(distanceMeters = 0.0, measuredSteps = 0L))

        assertEquals(1, records.size)
        assertTrue(records.single() is ExerciseSessionRecord)
        assertFalse(records.any { it is DistanceRecord })
        assertFalse(records.any { it is StepsRecord })
        assertEquals(Device.TYPE_UNKNOWN, records.single().metadata.device?.type)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects an interval whose end does not follow its start`() {
        PendingHealthWorkout(
            workoutId = "bad",
            startEpochMillis = 2_000L,
            endEpochMillis = 2_000L,
            startZoneOffsetSeconds = 0,
            endZoneOffsetSeconds = 0,
        )
    }

    private fun workout(
        distanceMeters: Double,
        measuredSteps: Long,
    ) = PendingHealthWorkout(
        workoutId = PendingHealthWorkout.stableWorkoutId(1_000_000L),
        startEpochMillis = 1_000_000L,
        endEpochMillis = 1_066_000L,
        startZoneOffsetSeconds = 3_600,
        endZoneOffsetSeconds = 3_600,
        distanceMeters = distanceMeters,
        measuredSteps = measuredSteps,
    )
}
