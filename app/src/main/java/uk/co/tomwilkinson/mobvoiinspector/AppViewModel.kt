package uk.co.tomwilkinson.mobvoiinspector

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import uk.co.tomwilkinson.mobvoiinspector.data.ExportedBleFile
import uk.co.tomwilkinson.mobvoiinspector.data.TreadmillRepository
import uk.co.tomwilkinson.mobvoiinspector.health.HealthConnectManager
import uk.co.tomwilkinson.mobvoiinspector.health.HealthConnectSyncResult
import uk.co.tomwilkinson.mobvoiinspector.health.toPendingHealthWorkout
import uk.co.tomwilkinson.mobvoiinspector.protocol.CompletedWorkoutSnapshot
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import java.time.ZoneId

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private var activeControlJob: Job? = null
    private val diagnosticJobs = mutableSetOf<Job>()
    private val healthConnectManager = HealthConnectManager(application.applicationContext)
    private var latestCompletedWorkout: CompletedWorkoutSnapshot? = null
    private var submittedHealthWorkoutId: String? = null
    private val _healthConnectLocalError = MutableStateFlow<String?>(null)
    val repository = TreadmillRepository(application.applicationContext)
    val scanState = repository.scanner.state
    val gattState = repository.connection.gattState
    val logs = repository.logger.entries
    val protocolAnalysis = repository.protocolAnalysis
    val treadmillState = repository.treadmillState
    val localSessionStats = repository.localSessionStats
    val controlUiState = repository.controlUiState
    val healthConnectState = healthConnectManager.state
    val healthConnectLocalError = _healthConnectLocalError.asStateFlow()
    val healthConnectRequiredPermissions: Set<String>
        get() = healthConnectManager.requiredPermissions

    init {
        viewModelScope.launch {
            repository.completedWorkoutReady.filterNotNull().collect { completed ->
                latestCompletedWorkout = completed
                queueForHealthConnectIfEnabled(completed)
            }
        }
        refreshHealthConnect()
    }

    fun startScan(clearPrevious: Boolean = false) = repository.startScan(clearPrevious)
    fun stopScan() = repository.stopScan()
    fun connect(address: String): Result<Unit> = repository.connect(address)
    fun disconnect() = repository.disconnect()
    fun refreshInspection() = repository.connection.refreshInspection()
    fun clearLog() = repository.logger.clear()
    fun confirmPhysicalStop() = repository.confirmPhysicalStop()
    fun readCharacteristic(serviceUuid: String, characteristicUuid: String) {
        trackDiagnosticJob {
            repository.connection.readCharacteristic(serviceUuid, characteristicUuid)
        }
    }
    fun subscribe(serviceUuid: String, characteristicUuid: String) {
        trackDiagnosticJob {
            repository.connection.enableNotifications(serviceUuid, characteristicUuid)
        }
    }

    fun requestControl() = launchControl { repository.requestControl() }
    fun startAtMinimumSpeed() {
        launchControl { repository.startAtMinimumSpeed() }
    }
    fun stopTreadmill() {
        // Set the synchronous latch before cancellation so a Start coroutine cannot send 0x07
        // in the small interval between a STOP tap and the priority STOP job starting.
        repository.signalStopIntent()
        activeControlJob?.cancel(CancellationException("STOP requested"))
        activeControlJob = null
        diagnosticJobs.toList().forEach { it.cancel(CancellationException("STOP requested")) }
        diagnosticJobs.clear()
        viewModelScope.launch { repository.stop() }
    }
    fun increaseSpeed() = launchControl { repository.adjustSpeed(0.5) }
    fun decreaseSpeed() = launchControl { repository.adjustSpeed(-0.5) }
    fun setSpeed(kmh: Double) = launchControl { repository.setSpeed(kmh) }

    fun refreshHealthConnect() {
        viewModelScope.launch {
            val state = healthConnectManager.refresh()
            if (state.syncEnabled) {
                healthConnectManager.retryPendingWorkout()
                latestCompletedWorkout?.let { queueForHealthConnectIfEnabled(it) }
            }
        }
    }

    fun onHealthConnectPermissionResult(grantedPermissions: Set<String>) {
        viewModelScope.launch {
            healthConnectManager.handlePermissionResult(grantedPermissions)
            latestCompletedWorkout?.let { queueForHealthConnectIfEnabled(it) }
        }
    }

    fun retryHealthConnect() {
        viewModelScope.launch {
            val retry = healthConnectManager.retryPendingWorkout()
            if (retry is HealthConnectSyncResult.Synced ||
                retry is HealthConnectSyncResult.NothingPending
            ) {
                latestCompletedWorkout?.let { queueForHealthConnectIfEnabled(it) }
            }
        }
    }

    fun unlinkHealthConnect() {
        viewModelScope.launch {
            healthConnectManager.unlink()
            submittedHealthWorkoutId = null
            _healthConnectLocalError.value = null
        }
    }

    fun healthConnectManageDataIntent(): Intent? = healthConnectManager.manageDataIntent()

    fun healthConnectInstallOrUpdateIntent(): Intent? =
        healthConnectManager.installOrUpdateIntent()

    fun exportCompleteReport(): Result<ExportedBleFile> = runCatching(repository::exportCompleteReport)
    fun exportPacketLog(): Result<ExportedBleFile> = runCatching(repository::exportPacketLog)

    override fun onCleared() {
        repository.close()
        super.onCleared()
    }

    private fun launchControl(operation: suspend () -> Unit) {
        if (activeControlJob?.isActive == true) return
        val job = viewModelScope.launch { operation() }
        activeControlJob = job
        job.invokeOnCompletion { if (activeControlJob === job) activeControlJob = null }
    }

    private fun trackDiagnosticJob(operation: suspend () -> Unit) {
        val job = viewModelScope.launch { operation() }
        diagnosticJobs += job
        job.invokeOnCompletion { diagnosticJobs -= job }
    }

    private suspend fun queueForHealthConnectIfEnabled(completed: CompletedWorkoutSnapshot) {
        if (!healthConnectManager.state.value.syncEnabled ||
            submittedHealthWorkoutId == completed.workoutId
        ) {
            return
        }
        val zoneRules = ZoneId.systemDefault().rules
        val pending = completed.toPendingHealthWorkout(zoneRules::getOffset).getOrElse { error ->
            _healthConnectLocalError.value =
                error.message ?: "This completed workout could not be prepared for Health Connect."
            return
        }
        val result = healthConnectManager.queueCompletedWorkout(pending)
        if (result is HealthConnectSyncResult.Synced ||
            completed.workoutId in healthConnectManager.state.value.pendingWorkoutIds
        ) {
            submittedHealthWorkoutId = completed.workoutId
            _healthConnectLocalError.value = null
        }
    }
}
