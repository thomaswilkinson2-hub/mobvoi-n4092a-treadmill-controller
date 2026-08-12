package uk.co.tomwilkinson.mobvoiinspector.health

/** Device-level availability, kept separate from the user's permission choice. */
enum class HealthConnectAvailability {
    UNAVAILABLE,
    INSTALL_OR_UPDATE_REQUIRED,
    AVAILABLE,
}

enum class HealthConnectOperation {
    IDLE,
    PERMISSION_REQUIRED,
    SYNCING,
    SYNCED,
    ERROR,
}

data class HealthConnectState(
    val availability: HealthConnectAvailability = HealthConnectAvailability.UNAVAILABLE,
    val syncEnabled: Boolean = false,
    val permissionsGranted: Boolean = false,
    val pendingWorkoutId: String? = null,
    val pendingWorkoutIds: List<String> = emptyList(),
    val pendingWorkoutCount: Int = pendingWorkoutIds.size,
    val operation: HealthConnectOperation = HealthConnectOperation.IDLE,
    val lastSyncedWorkoutId: String? = null,
    val message: String? = null,
)

/**
 * Final, immutable workout evidence waiting to be written to Health Connect.
 *
 * Epoch timestamps and their contemporaneous offsets are persisted so a retry after process
 * death produces records identical to the first attempt. A zero metric means that no record of
 * that type will be written; Health Connect advises omitting missing zero-valued measurements.
 */
data class PendingHealthWorkout(
    val workoutId: String,
    val startEpochMillis: Long,
    val endEpochMillis: Long,
    val startZoneOffsetSeconds: Int,
    val endZoneOffsetSeconds: Int,
    val distanceMeters: Double = 0.0,
    val measuredSteps: Long = 0L,
) {
    init {
        require(workoutId.isNotBlank()) { "Workout ID must not be blank." }
        require(workoutId.length <= MAX_CLIENT_RECORD_ID_LENGTH - CLIENT_RECORD_SUFFIX_RESERVE) {
            "Workout ID is too long for stable Health Connect record IDs."
        }
        require(endEpochMillis > startEpochMillis) { "Workout end must be after its start." }
        require(startZoneOffsetSeconds in MIN_ZONE_OFFSET_SECONDS..MAX_ZONE_OFFSET_SECONDS) {
            "Start zone offset is outside the supported range."
        }
        require(endZoneOffsetSeconds in MIN_ZONE_OFFSET_SECONDS..MAX_ZONE_OFFSET_SECONDS) {
            "End zone offset is outside the supported range."
        }
        require(distanceMeters.isFinite() && distanceMeters in 0.0..MAX_DISTANCE_METERS) {
            "Distance must be between 0 and $MAX_DISTANCE_METERS metres."
        }
        require(measuredSteps in 0L..MAX_STEPS) {
            "Measured steps must be between 0 and $MAX_STEPS."
        }
    }

    fun clientRecordId(recordKind: String): String = "$workoutId:$recordKind"

    companion object {
        const val MAX_DISTANCE_METERS = 1_000_000.0
        const val MAX_STEPS = 1_000_000L

        /** Stable across retries and process restarts when the same captured start time is used. */
        fun stableWorkoutId(startEpochMillis: Long): String = "n4092a-$startEpochMillis"

        private const val MAX_CLIENT_RECORD_ID_LENGTH = 256
        private const val CLIENT_RECORD_SUFFIX_RESERVE = 16
        private const val MIN_ZONE_OFFSET_SECONDS = -18 * 60 * 60
        private const val MAX_ZONE_OFFSET_SECONDS = 18 * 60 * 60
    }
}

sealed interface HealthConnectSyncResult {
    data class Synced(val workoutId: String) : HealthConnectSyncResult
    data object NothingPending : HealthConnectSyncResult
    data object SyncDisabled : HealthConnectSyncResult
    data object PermissionRequired : HealthConnectSyncResult
    data class ServiceUnavailable(val availability: HealthConnectAvailability) : HealthConnectSyncResult
    data class Failed(val message: String, val cause: Throwable? = null) : HealthConnectSyncResult
}
