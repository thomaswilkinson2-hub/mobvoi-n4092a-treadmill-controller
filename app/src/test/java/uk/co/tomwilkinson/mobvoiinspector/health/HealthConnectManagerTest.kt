package uk.co.tomwilkinson.mobvoiinspector.health

import android.content.Intent
import androidx.health.connect.client.records.Record
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthConnectManagerTest {
    @Test
    fun `successful sync rechecks permissions and inserts one atomic batch`() = runBlocking {
        val gateway = FakeGateway(granted = HealthConnectPermissions.writePermissions)
        val store = FakeStore(syncEnabled = true)
        val manager = HealthConnectManager(gateway, store)

        val result = manager.queueCompletedWorkout(workout())

        assertEquals(HealthConnectSyncResult.Synced("n4092a-1000"), result)
        assertTrue(gateway.permissionChecks >= 1)
        assertEquals(1, gateway.insertedBatches.size)
        assertEquals(3, gateway.insertedBatches.single().size)
        assertTrue(store.pending.isEmpty())
        assertEquals(HealthConnectOperation.SYNCED, manager.state.value.operation)
        assertEquals("n4092a-1000", manager.state.value.lastSyncedWorkoutId)
    }

    @Test
    fun `revoked permission retains pending workout without writing`() = runBlocking {
        val gateway = FakeGateway(granted = emptySet())
        val store = FakeStore(syncEnabled = true)
        val manager = HealthConnectManager(gateway, store)

        val result = manager.queueCompletedWorkout(workout())

        assertEquals(HealthConnectSyncResult.PermissionRequired, result)
        assertEquals(listOf("n4092a-1000"), store.pending.map { it.workoutId })
        assertTrue(gateway.insertedBatches.isEmpty())
        assertEquals(HealthConnectOperation.PERMISSION_REQUIRED, manager.state.value.operation)
    }

    @Test
    fun `failed insertion survives retry with the same client record IDs`() = runBlocking {
        val gateway = FakeGateway(granted = HealthConnectPermissions.writePermissions).apply {
            insertFailure = IOException("temporary Health Connect failure")
        }
        val store = FakeStore(syncEnabled = true)
        val manager = HealthConnectManager(gateway, store)

        val first = manager.queueCompletedWorkout(workout())
        val firstIds = gateway.attemptedBatches.single().map { it.metadata.clientRecordId }
        gateway.insertFailure = null
        val second = manager.retryPendingWorkout()
        val secondIds = gateway.attemptedBatches.last().map { it.metadata.clientRecordId }

        assertTrue(first is HealthConnectSyncResult.Failed)
        assertEquals(HealthConnectSyncResult.Synced("n4092a-1000"), second)
        assertEquals(firstIds, secondIds)
        assertTrue(store.pending.isEmpty())
    }

    @Test
    fun `permission activity result is not trusted without a fresh permission check`() = runBlocking {
        val gateway = FakeGateway(granted = emptySet())
        val store = FakeStore(initialPending = listOf(workout()))
        val manager = HealthConnectManager(gateway, store)

        val result = manager.handlePermissionResult(HealthConnectPermissions.writePermissions)

        assertEquals(HealthConnectSyncResult.PermissionRequired, result)
        assertTrue(store.syncEnabledValue)
        assertTrue(gateway.permissionChecks >= 1)
        assertTrue(gateway.insertedBatches.isEmpty())
        assertEquals(listOf("n4092a-1000"), store.pending.map { it.workoutId })
    }

    @Test
    fun `sync off does not persist health data merely because a workout completed`() = runBlocking {
        val gateway = FakeGateway(granted = HealthConnectPermissions.writePermissions)
        val store = FakeStore(syncEnabled = false)
        val manager = HealthConnectManager(gateway, store)

        val result = manager.queueCompletedWorkout(workout())

        assertEquals(HealthConnectSyncResult.SyncDisabled, result)
        assertTrue(store.pending.isEmpty())
        assertTrue(gateway.insertedBatches.isEmpty())
    }

    @Test
    fun `unavailable provider keeps opted in workout pending for later retry`() = runBlocking {
        val gateway = FakeGateway(
            availability = HealthConnectAvailability.INSTALL_OR_UPDATE_REQUIRED,
            granted = emptySet(),
        )
        val store = FakeStore(syncEnabled = true)
        val manager = HealthConnectManager(gateway, store)

        val result = manager.queueCompletedWorkout(workout())

        assertEquals(
            HealthConnectSyncResult.ServiceUnavailable(
                HealthConnectAvailability.INSTALL_OR_UPDATE_REQUIRED,
            ),
            result,
        )
        assertEquals(listOf("n4092a-1000"), store.pending.map { it.workoutId })
        assertTrue(gateway.insertedBatches.isEmpty())
    }

    @Test
    fun `multiple blocked workouts survive manager recreation and drain once in FIFO order`() = runBlocking {
        val first = workout(startEpochMillis = 1_000L)
        val second = workout(startEpochMillis = 2_000L)
        val gateway = FakeGateway(granted = emptySet())
        val store = FakeStore(syncEnabled = true)
        val firstManager = HealthConnectManager(gateway, store)

        assertEquals(HealthConnectSyncResult.PermissionRequired, firstManager.queueCompletedWorkout(first))
        assertEquals(HealthConnectSyncResult.PermissionRequired, firstManager.queueCompletedWorkout(second))
        assertEquals(listOf(first, second), store.pending)

        gateway.granted = HealthConnectPermissions.writePermissions
        val recreatedManager = HealthConnectManager(gateway, store)
        val result = recreatedManager.retryPendingWorkout()

        assertEquals(HealthConnectSyncResult.Synced(second.workoutId), result)
        assertEquals(
            listOf(first.workoutId, second.workoutId),
            gateway.insertedBatches.map { batch ->
                requireNotNull(batch.first().metadata.clientRecordId).substringBefore(':')
            },
        )
        assertEquals(2, gateway.insertedBatches.size)
        assertTrue(store.pending.isEmpty())
        assertEquals(0, recreatedManager.state.value.pendingWorkoutCount)
    }

    @Test
    fun `unlink clears pending data disables sync and revokes permissions`() = runBlocking {
        val gateway = FakeGateway(granted = HealthConnectPermissions.writePermissions)
        val store = FakeStore(syncEnabled = true, initialPending = listOf(workout()))
        val manager = HealthConnectManager(gateway, store)

        val result = manager.unlink()

        assertTrue(result.isSuccess)
        assertFalse(store.syncEnabledValue)
        assertTrue(store.pending.isEmpty())
        assertEquals(1, gateway.revokeCalls)
        assertFalse(manager.state.value.permissionsGranted)
        assertEquals(HealthConnectOperation.IDLE, manager.state.value.operation)
    }

    private fun workout(startEpochMillis: Long = 1_000L) = PendingHealthWorkout(
        workoutId = PendingHealthWorkout.stableWorkoutId(startEpochMillis),
        startEpochMillis = startEpochMillis,
        endEpochMillis = startEpochMillis + 60_000L,
        startZoneOffsetSeconds = 0,
        endZoneOffsetSeconds = 0,
        distanceMeters = 18.0,
        measuredSteps = 50L,
    )

    private class FakeStore(
        syncEnabled: Boolean = false,
        initialPending: List<PendingHealthWorkout> = emptyList(),
    ) : HealthConnectStore {
        var syncEnabledValue: Boolean = syncEnabled
        val pending = initialPending.toMutableList()

        override fun isSyncEnabled(): Boolean = syncEnabledValue

        override fun setSyncEnabled(enabled: Boolean) {
            syncEnabledValue = enabled
        }

        override fun loadPendingWorkouts(): List<PendingHealthWorkout> = pending.toList()

        override fun enqueuePendingWorkout(workout: PendingHealthWorkout) {
            val existing = pending.firstOrNull { it.workoutId == workout.workoutId }
            if (existing == null) pending += workout else check(existing == workout)
        }

        override fun clearPendingWorkouts(workoutId: String?) {
            if (workoutId == null) pending.clear() else pending.removeAll { it.workoutId == workoutId }
        }
    }

    private class FakeGateway(
        var availability: HealthConnectAvailability = HealthConnectAvailability.AVAILABLE,
        var granted: Set<String>,
    ) : HealthConnectGateway {
        var permissionChecks = 0
        var insertFailure: Throwable? = null
        var revokeCalls = 0
        val attemptedBatches = mutableListOf<List<Record>>()
        val insertedBatches = mutableListOf<List<Record>>()

        override fun availability(): HealthConnectAvailability = availability

        override suspend fun grantedPermissions(): Set<String> {
            permissionChecks += 1
            return granted
        }

        override suspend fun insertRecords(records: List<Record>) {
            attemptedBatches += records
            insertFailure?.let { throw it }
            insertedBatches += records
        }

        override suspend fun revokeAllPermissions() {
            revokeCalls += 1
            granted = emptySet()
        }

        override fun manageDataIntent(): Intent? = null

        override fun installOrUpdateIntent(): Intent? = null
    }
}
