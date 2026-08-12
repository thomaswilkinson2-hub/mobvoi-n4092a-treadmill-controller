package uk.co.tomwilkinson.mobvoiinspector.health

import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Length
import java.time.Instant
import java.time.ZoneOffset

class HealthConnectRecordFactory {
    fun createRecords(workout: PendingHealthWorkout): List<Record> {
        val startTime = Instant.ofEpochMilli(workout.startEpochMillis)
        val endTime = Instant.ofEpochMilli(workout.endEpochMillis)
        val startZoneOffset = ZoneOffset.ofTotalSeconds(workout.startZoneOffsetSeconds)
        val endZoneOffset = ZoneOffset.ofTotalSeconds(workout.endZoneOffsetSeconds)
        val device = Device(
            manufacturer = "Mobvoi",
            model = "N4092A",
            // Health Connect 1.1.0 has no treadmill/fitness-machine device type.
            type = Device.TYPE_UNKNOWN,
        )

        fun metadata(kind: String) = Metadata.activelyRecorded(
            device = device,
            clientRecordId = workout.clientRecordId(kind),
            clientRecordVersion = 0L,
        )

        return buildList {
            add(
                ExerciseSessionRecord(
                    startTime = startTime,
                    startZoneOffset = startZoneOffset,
                    endTime = endTime,
                    endZoneOffset = endZoneOffset,
                    exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_WALKING,
                    title = "Mobvoi N4092A treadmill walk",
                    metadata = metadata(RECORD_KIND_EXERCISE),
                ),
            )
            if (workout.distanceMeters > 0.0) {
                add(
                    DistanceRecord(
                        startTime = startTime,
                        startZoneOffset = startZoneOffset,
                        endTime = endTime,
                        endZoneOffset = endZoneOffset,
                        distance = Length.meters(workout.distanceMeters),
                        metadata = metadata(RECORD_KIND_DISTANCE),
                    ),
                )
            }
            if (workout.measuredSteps > 0L) {
                add(
                    StepsRecord(
                        startTime = startTime,
                        startZoneOffset = startZoneOffset,
                        endTime = endTime,
                        endZoneOffset = endZoneOffset,
                        count = workout.measuredSteps,
                        metadata = metadata(RECORD_KIND_STEPS),
                    ),
                )
            }
        }
    }

    private companion object {
        const val RECORD_KIND_EXERCISE = "exercise"
        const val RECORD_KIND_DISTANCE = "distance"
        const val RECORD_KIND_STEPS = "steps"
    }
}
