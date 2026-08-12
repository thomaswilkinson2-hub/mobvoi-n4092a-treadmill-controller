package uk.co.tomwilkinson.mobvoiinspector.health

import android.content.Context
import android.content.SharedPreferences

interface HealthConnectStore {
    fun isSyncEnabled(): Boolean
    fun setSyncEnabled(enabled: Boolean)
    fun loadPendingWorkouts(): List<PendingHealthWorkout>
    /** Adds by stable workout ID; saving the same immutable workout twice is idempotent. */
    fun enqueuePendingWorkout(workout: PendingHealthWorkout)
    /** Removes one acknowledged workout, or the complete queue when [workoutId] is null. */
    fun clearPendingWorkouts(workoutId: String? = null)
}

/**
 * Synchronous private store for the opt-in flag and a small FIFO of final workout snapshots.
 *
 * The whole queue is rewritten in one SharedPreferences transaction. A workout is tiny and one
 * is added only after confirmed STOP, so this keeps process-death durability without introducing
 * a database or allowing a second completed walk to overwrite an earlier failed write.
 */
class SharedPreferencesHealthConnectStore(context: Context) : HealthConnectStore {
    private val preferences: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    override fun isSyncEnabled(): Boolean = preferences.getBoolean(KEY_SYNC_ENABLED, false)

    override fun setSyncEnabled(enabled: Boolean) {
        check(preferences.edit().putBoolean(KEY_SYNC_ENABLED, enabled).commit()) {
            "Could not persist the Health Connect preference."
        }
    }

    @Synchronized
    override fun loadPendingWorkouts(): List<PendingHealthWorkout> {
        migrateLegacySingleWorkoutIfNeeded()
        val count = preferences.getInt(KEY_QUEUE_COUNT, 0)
        require(count >= 0) { "The pending Health Connect queue is invalid." }
        return List(count) { index -> readWorkout(queuePrefix(index)) }
    }

    @Synchronized
    override fun enqueuePendingWorkout(workout: PendingHealthWorkout) {
        val queue = loadPendingWorkouts()
        val existing = queue.firstOrNull { it.workoutId == workout.workoutId }
        if (existing != null) {
            check(existing == workout) {
                "A different pending workout already uses ${workout.workoutId}."
            }
            return
        }
        writeQueue(queue + workout)
    }

    @Synchronized
    override fun clearPendingWorkouts(workoutId: String?) {
        val queue = loadPendingWorkouts()
        val remaining = if (workoutId == null) {
            emptyList()
        } else {
            queue.filterNot { it.workoutId == workoutId }
        }
        if (remaining.size != queue.size || workoutId == null) writeQueue(remaining)
    }

    private fun readWorkout(prefix: String) = PendingHealthWorkout(
        workoutId = requireNotNull(preferences.getString("${prefix}workout_id", null)),
        startEpochMillis = preferences.getLong("${prefix}start_epoch_millis", Long.MIN_VALUE),
        endEpochMillis = preferences.getLong("${prefix}end_epoch_millis", Long.MIN_VALUE),
        startZoneOffsetSeconds = preferences.getInt("${prefix}start_zone_offset_seconds", Int.MIN_VALUE),
        endZoneOffsetSeconds = preferences.getInt("${prefix}end_zone_offset_seconds", Int.MIN_VALUE),
        distanceMeters = Double.fromBits(preferences.getLong("${prefix}distance_bits", 0L)),
        measuredSteps = preferences.getLong("${prefix}measured_steps", 0L),
    )

    private fun SharedPreferences.Editor.putWorkout(
        prefix: String,
        workout: PendingHealthWorkout,
    ): SharedPreferences.Editor = this
        .putString("${prefix}workout_id", workout.workoutId)
        .putLong("${prefix}start_epoch_millis", workout.startEpochMillis)
        .putLong("${prefix}end_epoch_millis", workout.endEpochMillis)
        .putInt("${prefix}start_zone_offset_seconds", workout.startZoneOffsetSeconds)
        .putInt("${prefix}end_zone_offset_seconds", workout.endZoneOffsetSeconds)
        .putLong("${prefix}distance_bits", workout.distanceMeters.toBits())
        .putLong("${prefix}measured_steps", workout.measuredSteps)

    private fun writeQueue(queue: List<PendingHealthWorkout>) {
        val oldCount = preferences.getInt(KEY_QUEUE_COUNT, 0).coerceAtLeast(0)
        val editor = preferences.edit()
        repeat(maxOf(oldCount, queue.size)) { index ->
            QUEUE_FIELD_SUFFIXES.forEach { suffix -> editor.remove("${queuePrefix(index)}$suffix") }
        }
        queue.forEachIndexed { index, workout ->
            editor.putWorkout(queuePrefix(index), workout)
        }
        editor.putInt(KEY_QUEUE_COUNT, queue.size)
        check(editor.commit()) {
            "Could not persist the completed Health Connect workout queue."
        }
    }

    /** Migrates the unreleased single-slot development schema, if it exists. */
    private fun migrateLegacySingleWorkoutIfNeeded() {
        if (preferences.contains(KEY_QUEUE_COUNT) ||
            !preferences.getBoolean(LEGACY_PENDING_PRESENT, false)
        ) {
            return
        }
        val legacy = PendingHealthWorkout(
            workoutId = requireNotNull(preferences.getString(LEGACY_WORKOUT_ID, null)),
            startEpochMillis = preferences.getLong(LEGACY_START_EPOCH_MILLIS, Long.MIN_VALUE),
            endEpochMillis = preferences.getLong(LEGACY_END_EPOCH_MILLIS, Long.MIN_VALUE),
            startZoneOffsetSeconds = preferences.getInt(LEGACY_START_ZONE_OFFSET_SECONDS, Int.MIN_VALUE),
            endZoneOffsetSeconds = preferences.getInt(LEGACY_END_ZONE_OFFSET_SECONDS, Int.MIN_VALUE),
            distanceMeters = Double.fromBits(preferences.getLong(LEGACY_DISTANCE_BITS, 0L)),
            measuredSteps = preferences.getLong(LEGACY_MEASURED_STEPS, 0L),
        )
        val editor = preferences.edit().putInt(KEY_QUEUE_COUNT, 1)
            .putWorkout(queuePrefix(0), legacy)
            .remove(LEGACY_PENDING_PRESENT)
            .remove(LEGACY_WORKOUT_ID)
            .remove(LEGACY_START_EPOCH_MILLIS)
            .remove(LEGACY_END_EPOCH_MILLIS)
            .remove(LEGACY_START_ZONE_OFFSET_SECONDS)
            .remove(LEGACY_END_ZONE_OFFSET_SECONDS)
            .remove(LEGACY_DISTANCE_BITS)
            .remove(LEGACY_MEASURED_STEPS)
        check(editor.commit()) { "Could not migrate pending Health Connect workout data." }
    }

    private companion object {
        const val PREFERENCES_NAME = "health_connect"
        const val KEY_SYNC_ENABLED = "sync_enabled"
        const val KEY_QUEUE_COUNT = "pending_queue_count"

        fun queuePrefix(index: Int) = "pending_${index}_"

        val QUEUE_FIELD_SUFFIXES = listOf(
            "workout_id",
            "start_epoch_millis",
            "end_epoch_millis",
            "start_zone_offset_seconds",
            "end_zone_offset_seconds",
            "distance_bits",
            "measured_steps",
        )

        const val LEGACY_PENDING_PRESENT = "pending_present"
        const val LEGACY_WORKOUT_ID = "pending_workout_id"
        const val LEGACY_START_EPOCH_MILLIS = "pending_start_epoch_millis"
        const val LEGACY_END_EPOCH_MILLIS = "pending_end_epoch_millis"
        const val LEGACY_START_ZONE_OFFSET_SECONDS = "pending_start_zone_offset_seconds"
        const val LEGACY_END_ZONE_OFFSET_SECONDS = "pending_end_zone_offset_seconds"
        const val LEGACY_DISTANCE_BITS = "pending_distance_bits"
        const val LEGACY_MEASURED_STEPS = "pending_measured_steps"
    }
}
