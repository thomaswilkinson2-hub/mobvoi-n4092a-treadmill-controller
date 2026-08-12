package uk.co.tomwilkinson.mobvoiinspector.health

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class HealthConnectManager(
    private val gateway: HealthConnectGateway,
    private val store: HealthConnectStore,
    private val recordFactory: HealthConnectRecordFactory = HealthConnectRecordFactory(),
) {
    constructor(context: Context) : this(
        gateway = AndroidHealthConnectGateway(context.applicationContext),
        store = SharedPreferencesHealthConnectStore(context.applicationContext),
    )

    private val mutex = Mutex()
    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<HealthConnectState> = _state.asStateFlow()

    val requiredPermissions: Set<String>
        get() = HealthConnectPermissions.writePermissions

    suspend fun refresh(): HealthConnectState = mutex.withLock {
        val availability = gateway.availability()
        val permissionsGranted = if (availability == HealthConnectAvailability.AVAILABLE) {
            runCatching { hasAllPermissions() }.getOrElse { error ->
                _state.value = currentState(
                    availability = availability,
                    permissionsGranted = false,
                    operation = HealthConnectOperation.ERROR,
                    message = error.message ?: "Could not check Health Connect permissions.",
                )
                return@withLock _state.value
            }
        } else {
            false
        }
        _state.value = currentState(
            availability = availability,
            permissionsGranted = permissionsGranted,
            operation = when {
                store.isSyncEnabled() && !permissionsGranted &&
                    availability == HealthConnectAvailability.AVAILABLE ->
                    HealthConnectOperation.PERMISSION_REQUIRED
                else -> HealthConnectOperation.IDLE
            },
            message = null,
        )
        _state.value
    }

    /** Called with the result returned by Health Connect's permission ActivityResultContract. */
    suspend fun handlePermissionResult(grantedPermissions: Set<String>): HealthConnectSyncResult =
        mutex.withLock {
            val granted = grantedPermissions.containsAll(requiredPermissions)
            return@withLock runCatching { store.setSyncEnabled(granted) }
                .fold(
                    onSuccess = {
                        if (!granted) {
                            _state.value = currentState(
                                permissionsGranted = false,
                                operation = HealthConnectOperation.PERMISSION_REQUIRED,
                                message = "Health Connect needs permission to write workouts, distance, and steps.",
                            )
                            HealthConnectSyncResult.PermissionRequired
                        } else {
                            syncPendingLocked()
                        }
                    },
                    onFailure = ::failedResult,
                )
        }

    /**
     * Persists the immutable final snapshot before its first IPC write. Multiple failed or
     * permission-blocked workouts queue in FIFO order instead of overwriting one another.
     */
    suspend fun queueCompletedWorkout(workout: PendingHealthWorkout): HealthConnectSyncResult =
        mutex.withLock {
            if (!store.isSyncEnabled()) {
                _state.value = currentState(
                    operation = HealthConnectOperation.IDLE,
                    message = "Health Connect sync is off.",
                )
                return@withLock HealthConnectSyncResult.SyncDisabled
            }

            runCatching { store.enqueuePendingWorkout(workout) }.getOrElse {
                return@withLock failedResult(it)
            }
            _state.value = currentState(message = null)
            syncPendingLocked()
        }

    suspend fun retryPendingWorkout(): HealthConnectSyncResult = mutex.withLock {
        if (!store.isSyncEnabled()) return@withLock HealthConnectSyncResult.SyncDisabled
        syncPendingLocked()
    }

    /** Stops future sync, removes all unsent local health data, and revokes permissions. */
    suspend fun unlink(): Result<Unit> = mutex.withLock {
        val localResult = runCatching {
            store.setSyncEnabled(false)
            store.clearPendingWorkouts()
        }
        if (localResult.isFailure) {
            val error = requireNotNull(localResult.exceptionOrNull())
            failedResult(error)
            return@withLock Result.failure(error)
        }

        val revokeResult = if (gateway.availability() == HealthConnectAvailability.AVAILABLE) {
            runCatching { gateway.revokeAllPermissions() }
        } else {
            Result.success(Unit)
        }
        _state.value = if (revokeResult.isSuccess) {
            currentState(
                syncEnabled = false,
                permissionsGranted = false,
                operation = HealthConnectOperation.IDLE,
                message = "Health Connect is unlinked.",
            )
        } else {
            currentState(
                syncEnabled = false,
                permissionsGranted = false,
                operation = HealthConnectOperation.ERROR,
                message = revokeResult.exceptionOrNull()?.message
                    ?: "Health Connect could not revoke its permissions.",
            )
        }
        revokeResult
    }

    fun manageDataIntent(): Intent? = gateway.manageDataIntent()

    fun installOrUpdateIntent(): Intent? = gateway.installOrUpdateIntent()

    private suspend fun syncPendingLocked(): HealthConnectSyncResult {
        var queue = runCatching(store::loadPendingWorkouts).getOrElse {
            return failedResult(it)
        }
        if (queue.isEmpty()) {
            val permissionsGranted = gateway.availability() == HealthConnectAvailability.AVAILABLE &&
                runCatching { hasAllPermissions() }.getOrDefault(false)
            _state.value = currentState(
                permissionsGranted = permissionsGranted,
                operation = HealthConnectOperation.IDLE,
                message = null,
            )
            return HealthConnectSyncResult.NothingPending
        }

        var lastSyncedWorkoutId: String? = null
        var syncedCount = 0
        while (queue.isNotEmpty()) {
            val pending = queue.first()
            val availability = gateway.availability()
            if (availability != HealthConnectAvailability.AVAILABLE) {
                _state.value = currentState(
                    availability = availability,
                    permissionsGranted = false,
                    pendingWorkouts = queue,
                    operation = HealthConnectOperation.ERROR,
                    message = when (availability) {
                        HealthConnectAvailability.INSTALL_OR_UPDATE_REQUIRED ->
                            "Install or update Health Connect to save ${workoutNoun(queue.size)}."
                        else -> "Health Connect is unavailable; ${workoutNoun(queue.size)} remain on this phone."
                    },
                )
                return HealthConnectSyncResult.ServiceUnavailable(availability)
            }

            // Permissions can be revoked between queued inserts, so recheck before every batch.
            val hasPermissions = runCatching { hasAllPermissions() }.getOrElse {
                return failedResult(it)
            }
            if (!hasPermissions) {
                _state.value = currentState(
                    availability = availability,
                    permissionsGranted = false,
                    pendingWorkouts = queue,
                    operation = HealthConnectOperation.PERMISSION_REQUIRED,
                    message = "Allow Health Connect access to save ${workoutNoun(queue.size)}.",
                )
                return HealthConnectSyncResult.PermissionRequired
            }

            _state.value = currentState(
                availability = availability,
                permissionsGranted = true,
                pendingWorkouts = queue,
                operation = HealthConnectOperation.SYNCING,
                message = "Saving ${workoutNoun(queue.size)} to Health Connect…",
            )
            val writeResult = runCatching {
                val records = recordFactory.createRecords(pending)
                // Each workout's record batch is atomic: every record is inserted or none is.
                gateway.insertRecords(records)
                // If queue cleanup fails after a successful insert, stable Health Connect client
                // IDs make the next retry idempotent rather than creating duplicate records.
                store.clearPendingWorkouts(pending.workoutId)
            }
            if (writeResult.isFailure) {
                return failedResult(requireNotNull(writeResult.exceptionOrNull()))
            }
            lastSyncedWorkoutId = pending.workoutId
            syncedCount += 1
            queue = runCatching(store::loadPendingWorkouts).getOrElse {
                return failedResult(it)
            }
        }

        val lastId = requireNotNull(lastSyncedWorkoutId)
        _state.value = currentState(
            availability = HealthConnectAvailability.AVAILABLE,
            permissionsGranted = true,
            pendingWorkouts = emptyList(),
            operation = HealthConnectOperation.SYNCED,
            lastSyncedWorkoutId = lastId,
            message = if (syncedCount == 1) {
                "Workout saved to Health Connect."
            } else {
                "$syncedCount workouts saved to Health Connect."
            },
        )
        return HealthConnectSyncResult.Synced(lastId)
    }

    private suspend fun hasAllPermissions(): Boolean =
        gateway.grantedPermissions().containsAll(requiredPermissions)

    private fun initialState(): HealthConnectState {
        val pending = runCatching(store::loadPendingWorkouts).getOrDefault(emptyList())
        return HealthConnectState(
            availability = gateway.availability(),
            syncEnabled = runCatching(store::isSyncEnabled).getOrDefault(false),
            pendingWorkoutId = pending.firstOrNull()?.workoutId,
            pendingWorkoutIds = pending.map(PendingHealthWorkout::workoutId),
            pendingWorkoutCount = pending.size,
            operation = HealthConnectOperation.IDLE,
        )
    }

    private fun currentState(
        availability: HealthConnectAvailability = gateway.availability(),
        syncEnabled: Boolean = runCatching(store::isSyncEnabled).getOrDefault(false),
        permissionsGranted: Boolean = _state.value.permissionsGranted,
        pendingWorkouts: List<PendingHealthWorkout> =
            runCatching(store::loadPendingWorkouts).getOrDefault(emptyList()),
        operation: HealthConnectOperation = _state.value.operation,
        lastSyncedWorkoutId: String? = _state.value.lastSyncedWorkoutId,
        message: String? = _state.value.message,
    ) = HealthConnectState(
        availability = availability,
        syncEnabled = syncEnabled,
        permissionsGranted = permissionsGranted,
        pendingWorkoutId = pendingWorkouts.firstOrNull()?.workoutId,
        pendingWorkoutIds = pendingWorkouts.map(PendingHealthWorkout::workoutId),
        pendingWorkoutCount = pendingWorkouts.size,
        operation = operation,
        lastSyncedWorkoutId = lastSyncedWorkoutId,
        message = message,
    )

    private fun failedResult(error: Throwable): HealthConnectSyncResult.Failed {
        val message = error.message ?: "Health Connect operation failed."
        _state.value = currentState(
            operation = HealthConnectOperation.ERROR,
            message = message,
        )
        return HealthConnectSyncResult.Failed(message, error)
    }

    private fun workoutNoun(count: Int): String =
        if (count == 1) "1 workout" else "$count workouts"
}
