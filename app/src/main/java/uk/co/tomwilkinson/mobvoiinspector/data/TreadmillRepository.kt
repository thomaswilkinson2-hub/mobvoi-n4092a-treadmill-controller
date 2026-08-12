package uk.co.tomwilkinson.mobvoiinspector.data

import android.content.Context
import uk.co.tomwilkinson.mobvoiinspector.ble.BleConnectionManager
import uk.co.tomwilkinson.mobvoiinspector.ble.BleLogger
import uk.co.tomwilkinson.mobvoiinspector.ble.BleScanner
import uk.co.tomwilkinson.mobvoiinspector.ble.GattConnectionState
import uk.co.tomwilkinson.mobvoiinspector.ble.PacketDirection
import uk.co.tomwilkinson.mobvoiinspector.protocol.FtmsCommands
import uk.co.tomwilkinson.mobvoiinspector.protocol.FtmsProtocol
import uk.co.tomwilkinson.mobvoiinspector.protocol.FtmsUuids
import uk.co.tomwilkinson.mobvoiinspector.protocol.CompletedWorkoutSnapshot
import uk.co.tomwilkinson.mobvoiinspector.protocol.ProtocolAnalysis
import uk.co.tomwilkinson.mobvoiinspector.protocol.ProtocolDetector
import uk.co.tomwilkinson.mobvoiinspector.protocol.TreadmillState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

enum class ControlOperation {
    NONE,
    PREPARING,
    STARTING,
    CHANGING_SPEED,
    STOPPING,
}

data class ControlUiState(
    val controlGranted: Boolean = false,
    val operationInProgress: Boolean = false,
    val activeOperation: ControlOperation = ControlOperation.NONE,
    val lastMessage: String = "Connect to the treadmill to get ready.",
    val targetSpeedKmh: Double = FtmsCommands.HARD_MINIMUM_SPEED_KMH,
    val emergencyStopVisible: Boolean = false,
    val physicalStopConfirmationAllowed: Boolean = false,
    val stopAttemptCompleted: Boolean = false,
    val controllerPreparationAttempted: Boolean = false,
    val noResponseStopTransportLatched: Boolean = false,
    val recoveryRequired: Boolean = false,
    /** Fresh current-session evidence that this app attached while the belt was already moving. */
    val runningControlRecovered: Boolean = false,
    /** True only when targetSpeedKmh was established in this GATT session. */
    val targetSpeedSynchronized: Boolean = false,
)

class TreadmillRepository(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controlMutex = Mutex()
    @Volatile
    private var stopIntentLatched = false
    @Volatile
    private var stopProcedureActive = false
    @Volatile
    private var stopRequestedAtEpochMs: Long? = null
    @Volatile
    private var localStartSequenceAttemptedSessionId: Long? = null
    val logger = BleLogger()
    val scanner = BleScanner(context, logger)
    val connection = BleConnectionManager(context, logger)

    val protocolAnalysis: StateFlow<ProtocolAnalysis> = connection.gattState
        .map(ProtocolDetector::analyse)
        .stateIn(
            scope,
            SharingStarted.Eagerly,
            ProtocolDetector.analyse(connection.gattState.value),
        )

    private val ftmsProtocol = FtmsProtocol(
        connection,
        isVerifiedN4092aController = {
            protocolAnalysis.value.productionControllerReady
        },
    )

    val treadmillState: StateFlow<TreadmillState> = ftmsProtocol.observeState()
        .stateIn(scope, SharingStarted.Eagerly, TreadmillState())

    val localSessionStats = ftmsProtocol.localSessionStats

    private val _completedWorkoutReady = MutableStateFlow<CompletedWorkoutSnapshot?>(null)
    /**
     * A workout appears here only after this app's STOP is accepted and fresh machine-status
     * plus zero-speed evidence confirm that the belt has stopped. Interrupted sessions and a
     * manual dismissal never become health records.
     */
    val completedWorkoutReady: StateFlow<CompletedWorkoutSnapshot?> =
        _completedWorkoutReady.asStateFlow()

    private val _controlUiState = MutableStateFlow(ControlUiState())
    val controlUiState: StateFlow<ControlUiState> = _controlUiState.asStateFlow()

    init {
        scope.launch {
            connection.gattState.collect { gatt ->
                if (gatt.connectionState == GattConnectionState.DISCONNECTED ||
                    gatt.connectionState == GattConnectionState.ERROR
                ) {
                    val motionMayBeActive = _controlUiState.value.emergencyStopVisible
                    _controlUiState.value = _controlUiState.value.copy(
                        controlGranted = false,
                        operationInProgress = false,
                        activeOperation = ControlOperation.NONE,
                        physicalStopConfirmationAllowed = motionMayBeActive,
                        recoveryRequired = _controlUiState.value.recoveryRequired || motionMayBeActive,
                        runningControlRecovered = false,
                        targetSpeedSynchronized = false,
                        lastMessage = "Connection ended. Never assume the treadmill stopped; use its physical power switch if needed.",
                    )
                }
            }
        }
        scope.launch {
            treadmillState.collect { treadmill ->
                val recoveredControlMustBeRevoked = _controlUiState.value.runningControlRecovered &&
                    (treadmill.machineStatusRunState ==
                        uk.co.tomwilkinson.mobvoiinspector.protocol.TreadmillRunState.STOPPED ||
                        treadmill.machineStatusRunState ==
                        uk.co.tomwilkinson.mobvoiinspector.protocol.TreadmillRunState.PAUSED ||
                        (treadmill.telemetryTimestampEpochMs != null &&
                            (treadmill.speedKmh ?: 0.0) <= 0.0))
                if (recoveredControlMustBeRevoked) {
                    _controlUiState.value = _controlUiState.value.copy(
                        runningControlRecovered = false,
                        targetSpeedSynchronized = false,
                        lastMessage = "Running control paused until fresh motion is confirmed.",
                    )
                }
                if (treadmill.motionDetected ||
                    treadmill.machineStatusRunState ==
                    uk.co.tomwilkinson.mobvoiinspector.protocol.TreadmillRunState.RUNNING
                ) {
                    _controlUiState.value = _controlUiState.value.copy(
                        emergencyStopVisible = true,
                        physicalStopConfirmationAllowed = false,
                    )
                }
                if (_controlUiState.value.stopAttemptCompleted) {
                    completeStopIfConfirmed(treadmill)
                }
                refreshReconnectedRunningControl(treadmill)
            }
        }
        scope.launch {
            ftmsProtocol.controlGranted.collect { granted ->
                val previouslyGranted = _controlUiState.value.controlGranted
                _controlUiState.value = _controlUiState.value.copy(controlGranted = granted)
                if (previouslyGranted && !granted) {
                    _controlUiState.value = _controlUiState.value.copy(
                        recoveryRequired = true,
                        lastMessage = "FTMS control permission was lost. If the belt may be moving, use the physical power switch.",
                    )
                }
                if (granted) refreshReconnectedRunningControl(treadmillState.value)
            }
        }
        scope.launch {
            ftmsProtocol.controlChannelRecoveryRequired.collect { required ->
                if (required) {
                    _controlUiState.value = _controlUiState.value.copy(
                        recoveryRequired = true,
                        lastMessage = "Reconnect before another Start or speed change. STOP remains available.",
                    )
                }
            }
        }
        scope.launch {
            protocolAnalysis.collect { analysis ->
                // Snapshot the proven STOP write mode as soon as this exact controller is
                // fingerprinted. A later read refresh must never remove the emergency route.
                if (analysis.productionControllerReady &&
                    !_controlUiState.value.noResponseStopTransportLatched
                ) {
                    _controlUiState.value = _controlUiState.value.copy(
                        noResponseStopTransportLatched = true,
                    )
                }
                refreshReconnectedRunningControl(treadmillState.value)
            }
        }
    }

    fun startScan(clearPrevious: Boolean = false) = scanner.start(clearPrevious)

    fun stopScan() = scanner.stop()

    fun connect(address: String): Result<Unit> {
        val device = scanner.deviceFor(address)
            ?: return Result.failure(IllegalArgumentException("The selected scan result is no longer available. Scan again."))
        val advertisement = scanner.state.value.devices.firstOrNull { it.address == address }
        scanner.stop()
        val motionMayBeActive = _controlUiState.value.emergencyStopVisible
        stopIntentLatched = false
        stopProcedureActive = false
        stopRequestedAtEpochMs = null
        localStartSequenceAttemptedSessionId = null
        _controlUiState.value = ReconnectedRunningControl.beginNewGattSession(
            _controlUiState.value.copy(emergencyStopVisible = motionMayBeActive),
        )
        connection.connect(device, advertisement?.name)
        return Result.success(Unit)
    }

    fun disconnect() = connection.disconnect()

    suspend fun requestControl(): Result<Unit> {
        if (_controlUiState.value.controlGranted) return Result.success(Unit)
        val initialAnalysis = protocolAnalysis.value
        if (!initialAnalysis.productionControllerReady) {
            return Result.failure(
                IllegalStateException(
                    "Motor commands are locked: this is not the exact verified N4092A controller profile.",
                ),
            )
        }
        if (_controlUiState.value.controllerPreparationAttempted) {
            return Result.failure(
                IllegalStateException("Reconnect to prepare the treadmill again."),
            )
        }
        _controlUiState.value = _controlUiState.value.copy(
            controllerPreparationAttempted = true,
            noResponseStopTransportLatched = true,
        )
        val result = performControlOperation(
            pendingMessage = "Getting treadmill controls ready…",
            activeOperation = ControlOperation.PREPARING,
        ) {
            val analysis = protocolAnalysis.value
            if (!analysis.productionControllerReady) {
                return@performControlOperation Result.failure(
                    IllegalStateException(
                        "This is not the verified treadmill controller, or its Bluetooth setup is incomplete.",
                    ),
                )
            }
            for (uuid in listOf(
                FtmsUuids.TREADMILL_DATA,
                FtmsUuids.FITNESS_MACHINE_STATUS,
                FtmsUuids.CONTROL_POINT,
            )) {
                val subscription = connection.enableNotifications(FtmsUuids.SERVICE, uuid)
                if (subscription.isFailure) return@performControlOperation subscription
            }
            logger.log(
                PacketDirection.LOCAL,
                "N4092A_REQUEST_CONTROL",
                connection.gattState.value.deviceAddress,
                FtmsUuids.SERVICE,
                FtmsUuids.CONTROL_POINT,
                bytes = FtmsCommands.requestControl(),
                parsedValue = "Preparing the verified controller; no movement command",
            )
            ftmsProtocol.requestControlWithoutResponseProbe()
        }
        if (result.isSuccess) {
            _controlUiState.value = _controlUiState.value.copy(
                controlGranted = ftmsProtocol.controlGranted.value,
                recoveryRequired = false,
                lastMessage = "Treadmill ready.",
            )
            refreshReconnectedRunningControl(treadmillState.value)
        } else {
            _controlUiState.value = _controlUiState.value.copy(
                recoveryRequired = true,
                lastMessage = "Could not prepare the controls. Reconnect before trying again.",
            )
        }
        return result
    }

    suspend fun startAtMinimumSpeed(): Result<Unit> {
        val usingCapturedController = protocolAnalysis.value.productionControllerReady
        if (connection.gattState.value.connectionState != GattConnectionState.READY) {
            return Result.failure(IllegalStateException("Connect to the treadmill first."))
        }
        if (!_controlUiState.value.controlGranted) {
            return Result.failure(IllegalStateException("The treadmill has not granted control."))
        }
        if (_controlUiState.value.recoveryRequired) {
            return Result.failure(IllegalStateException("Reconnect before starting again."))
        }
        if (_controlUiState.value.emergencyStopVisible || treadmillState.value.motionDetected ||
            treadmillState.value.machineStatusRunState ==
            uk.co.tomwilkinson.mobvoiinspector.protocol.TreadmillRunState.RUNNING
        ) {
            return Result.failure(IllegalStateException("STOP the treadmill before starting a new session."))
        }
        val treadmill = treadmillState.value
        if (treadmill.telemetryTimestampEpochMs == null || treadmill.speedKmh != 0.0) {
            return Result.failure(
                IllegalStateException("Wait for fresh 0.0 km/h telemetry before starting."),
            )
        }
        validateMotorControl(FtmsCommands.HARD_MINIMUM_SPEED_KMH).getOrElse {
            return Result.failure(it)
        }
        stopIntentLatched = false
        stopRequestedAtEpochMs = null
        localStartSequenceAttemptedSessionId = connection.gattState.value.sessionId
        if (usingCapturedController) {
            _controlUiState.value = _controlUiState.value.copy(noResponseStopTransportLatched = true)
        }
        val result = performControlOperation(
            pendingMessage = "Starting at 1.0 km/h…",
            activeOperation = ControlOperation.STARTING,
        ) {
            if (!protocolAnalysis.value.productionControllerReady) {
                return@performControlOperation Result.failure(
                    IllegalStateException("The exact verified controller profile is no longer active."),
                )
            }
            // Expose STOP before the target-speed procedure. The captured unit behaved,
            // but a controller must remain safe even if another FTMS server moves early.
            _controlUiState.value = _controlUiState.value.copy(
                emergencyStopVisible = true,
                physicalStopConfirmationAllowed = false,
                stopAttemptCompleted = false,
            )
            if (usingCapturedController) {
                logger.log(
                    PacketDirection.LOCAL,
                    "N4092A_START",
                    connection.gattState.value.deviceAddress,
                    FtmsUuids.SERVICE,
                    FtmsUuids.CONTROL_POINT,
                    parsedValue = "Set 1.0 km/h must be confirmed before Start",
                )
                ftmsProtocol.startAtMinimumWithoutResponse(
                    shouldAbortBeforeStart = {
                        stopIntentLatched || !protocolAnalysis.value.productionControllerReady
                    },
                    onStartCommandAboutToSend = {
                        _controlUiState.value = _controlUiState.value.copy(
                            emergencyStopVisible = true,
                            physicalStopConfirmationAllowed = false,
                            stopAttemptCompleted = false,
                        )
                    },
                )
            } else {
                Result.failure(
                    IllegalStateException("The exact verified controller profile is no longer active."),
                )
            }
        }
        _controlUiState.value = if (result.isSuccess) {
            _controlUiState.value.copy(
                targetSpeedKmh = FtmsCommands.HARD_MINIMUM_SPEED_KMH,
                targetSpeedSynchronized = true,
                runningControlRecovered = false,
                lastMessage = "Start accepted. Waiting for the treadmill countdown…",
            )
        } else {
            _controlUiState.value.copy(
                recoveryRequired = _controlUiState.value.recoveryRequired ||
                    ftmsProtocol.controlChannelRecoveryRequired.value,
                lastMessage = if (_controlUiState.value.emergencyStopVisible) {
                    "Start was not confirmed. Tap STOP; use the physical power switch if needed."
                } else {
                    result.exceptionOrNull()?.message ?: "Start failed."
                },
            )
        }
        return result
    }

    fun signalStopIntent() {
        stopIntentLatched = true
        connection.prioritiseNextOperation()
        _controlUiState.value = _controlUiState.value.copy(
            emergencyStopVisible = true,
            physicalStopConfirmationAllowed = false,
            stopAttemptCompleted = false,
            lastMessage = "STOP requested…",
        )
    }

    suspend fun stop(): Result<Unit> {
        if (stopProcedureActive) {
            return Result.failure(IllegalStateException("A STOP procedure is already queued."))
        }
        signalStopIntent()
        stopProcedureActive = true
        stopRequestedAtEpochMs = System.currentTimeMillis()
        val result = try {
            performControlOperation(
                pendingMessage = "Sending priority STOP…",
                activeOperation = ControlOperation.STOPPING,
                waitForCurrentProcedure = true,
            ) {
                val useNoResponseStop = _controlUiState.value.noResponseStopTransportLatched
                if (!_controlUiState.value.controlGranted) {
                    if (useNoResponseStop) {
                        ftmsProtocol.stopWithoutResponse()
                    } else {
                        Result.failure(
                            IllegalStateException(
                                "FTMS control has not been granted. Use the treadmill's physical power switch.",
                            ),
                        )
                    }
                } else if (useNoResponseStop) {
                    ftmsProtocol.stopWithoutResponse()
                } else {
                    ftmsProtocol.stop()
                }
            }
        } finally {
            stopProcedureActive = false
        }
        _controlUiState.value = if (result.isSuccess) {
            _controlUiState.value.copy(
                emergencyStopVisible = true,
                physicalStopConfirmationAllowed = false,
                stopAttemptCompleted = true,
                lastMessage = "STOP accepted. Waiting for stopped status and zero speed…",
            )
        } else {
            _controlUiState.value.copy(
                emergencyStopVisible = true,
                physicalStopConfirmationAllowed = false,
                stopAttemptCompleted = false,
                recoveryRequired = true,
                lastMessage = "STOP was not confirmed. Use the physical power switch immediately; dismiss this warning only after Bluetooth disconnects and you verify the belt is stationary.",
            )
        }
        if (result.isSuccess) completeStopIfConfirmed(treadmillState.value)
        return result
    }

    fun confirmPhysicalStop() {
        val disconnected = connection.gattState.value.connectionState == GattConnectionState.DISCONNECTED ||
            connection.gattState.value.connectionState == GattConnectionState.ERROR
        if (!_controlUiState.value.physicalStopConfirmationAllowed && !disconnected) {
            _controlUiState.value = _controlUiState.value.copy(
                lastMessage = "STOP cannot be dismissed while Start may still take effect. Send STOP first, or power off/disconnect, then visually confirm the belt is stationary.",
            )
            logger.log(
                PacketDirection.LOCAL,
                "PHYSICAL_STOP_CONFIRMATION_REJECTED",
                connection.gattState.value.deviceAddress,
                parsedValue = "No completed STOP attempt or disconnected state",
            )
            return
        }
        _controlUiState.value = _controlUiState.value.copy(
            emergencyStopVisible = false,
            physicalStopConfirmationAllowed = false,
            stopAttemptCompleted = false,
            recoveryRequired = disconnected || _controlUiState.value.recoveryRequired,
            runningControlRecovered = false,
            targetSpeedSynchronized = false,
            lastMessage = "You confirmed the belt is physically stopped.",
        )
        stopRequestedAtEpochMs = null
        logger.log(
            PacketDirection.LOCAL,
            "PHYSICAL_STOP_CONFIRMED_BY_USER",
            connection.gattState.value.deviceAddress,
        )
    }

    suspend fun setSpeed(kmh: Double): Result<Unit> = performControlOperation(
        pendingMessage = "Setting %.1f km/h…".format(kmh),
        activeOperation = ControlOperation.CHANGING_SPEED,
    ) {
        setSpeedInternal(kmh)
    }

    suspend fun adjustSpeed(deltaKmh: Double): Result<Unit> = performControlOperation(
        pendingMessage = if (deltaKmh > 0) "Increasing speed…" else "Decreasing speed…",
        activeOperation = ControlOperation.CHANGING_SPEED,
    ) {
        val current = _controlUiState.value.targetSpeedKmh
        val target = ((current + deltaKmh).coerceIn(
            FtmsCommands.HARD_MINIMUM_SPEED_KMH,
            FtmsCommands.HARD_MAXIMUM_SPEED_KMH,
        ) * 2.0).let { round(it) / 2.0 }
        if (abs(target - current) < 0.0001) {
            Result.failure(
                IllegalStateException(
                    if (deltaKmh > 0) "The treadmill is already at 6.0 km/h."
                    else "The treadmill is already at 1.0 km/h.",
                ),
            )
        } else {
            setSpeedInternal(target)
        }
    }

    fun exportCompleteReport(): ExportedBleFile = BleReportExporter.exportCompleteReport(
        context = context,
        advertisements = scanner.state.value.devices,
        advertisementObservations = scanner.advertisementObservations.value,
        gatt = connection.gattState.value,
        logs = logger.entries.value,
        protocol = protocolAnalysis.value,
    )

    fun exportPacketLog(): ExportedBleFile = BleReportExporter.exportPacketLog(context, logger.entries.value)

    fun close() {
        scanner.stop()
        ftmsProtocol.close()
        connection.close()
        scope.cancel()
    }

    private fun validateMotorControl(speedKmh: Double): Result<Unit> {
        val analysis = protocolAnalysis.value
        if (!analysis.productionControllerReady) {
            return Result.failure(
                IllegalStateException(
                    "Motor control is locked to the exact verified N4092A address, firmware, values, layout, and active subscriptions.",
                ),
            )
        }
        if (!_controlUiState.value.controlGranted) {
            return Result.failure(IllegalStateException("The treadmill has not granted control in this connection."))
        }
        if (_controlUiState.value.recoveryRequired) {
            return Result.failure(IllegalStateException("Reconnect before another Start or speed command."))
        }
        val reported = analysis.supportedSpeedRange
        if (reported == null) {
            return Result.failure(IllegalStateException("Supported Speed Range was not read."))
        }
        val reportedMinimum = reported.minimumKmh
        val reportedMaximum = reported.maximumKmh
        val reportedIncrement = reported.incrementKmh
        val safeMinimum = max(FtmsCommands.HARD_MINIMUM_SPEED_KMH, reportedMinimum)
        val safeMaximum = min(FtmsCommands.HARD_MAXIMUM_SPEED_KMH, reportedMaximum)
        if (speedKmh !in safeMinimum..safeMaximum) {
            return Result.failure(
                IllegalArgumentException("Speed must be within the safe intersection %.1f–%.1f km/h.".format(safeMinimum, safeMaximum)),
            )
        }
        if (abs(speedKmh * 2.0 - (speedKmh * 2.0).toInt()) > 0.0001) {
            return Result.failure(IllegalArgumentException("Speed changes must use 0.5 km/h increments."))
        }
        val reportedSteps = (speedKmh - reportedMinimum) / reportedIncrement
        if (abs(reportedSteps - round(reportedSteps)) > 0.0001) {
            return Result.failure(
                IllegalArgumentException(
                    "Speed does not align with the treadmill's reported %.2f km/h increment.".format(reportedIncrement),
                ),
            )
        }
        return Result.success(Unit)
    }

    private suspend fun setSpeedInternal(kmh: Double): Result<Unit> {
        validateMotorControl(kmh).getOrElse { return Result.failure(it) }
        if (stopIntentLatched || _controlUiState.value.stopAttemptCompleted || stopProcedureActive) {
            return Result.failure(IllegalStateException("Wait for the treadmill to finish stopping."))
        }
        if (!_controlUiState.value.targetSpeedSynchronized) {
            return Result.failure(IllegalStateException("Wait for the current treadmill speed to be confirmed."))
        }
        val runningConfirmed = treadmillState.value.machineStatusRunState ==
            uk.co.tomwilkinson.mobvoiinspector.protocol.TreadmillRunState.RUNNING ||
            _controlUiState.value.runningControlRecovered
        if (!runningConfirmed) {
            return Result.failure(IllegalStateException("Wait until the treadmill reports Running before changing speed."))
        }
        val result = ftmsProtocol.setSpeedWithoutResponse(kmh)
        if (result.isSuccess) {
            _controlUiState.value = _controlUiState.value.copy(
                targetSpeedKmh = kmh,
                lastMessage = "Speed set to %.1f km/h.".format(kmh),
            )
        } else if (ftmsProtocol.controlChannelRecoveryRequired.value) {
            _controlUiState.value = _controlUiState.value.copy(recoveryRequired = true)
        }
        return result
    }

    private fun completeStopIfConfirmed(treadmill: TreadmillState) {
        val requestedAt = stopRequestedAtEpochMs ?: return
        val stoppedStatusIsFresh =
            treadmill.machineStatusRunState ==
            uk.co.tomwilkinson.mobvoiinspector.protocol.TreadmillRunState.STOPPED &&
                (treadmill.machineStatusTimestampEpochMs ?: Long.MIN_VALUE) >= requestedAt
        val zeroSpeedIsFresh = treadmill.speedKmh != null && treadmill.speedKmh <= 0.0 &&
            (treadmill.telemetryTimestampEpochMs ?: Long.MIN_VALUE) >= requestedAt
        if (!stoppedStatusIsFresh || !zeroSpeedIsFresh) return

        localSessionStats.value.completedWorkout?.let { completed ->
            if (_completedWorkoutReady.value?.workoutId != completed.workoutId) {
                _completedWorkoutReady.value = completed
            }
        }

        val recoveryRequired = _controlUiState.value.recoveryRequired
        _controlUiState.value = _controlUiState.value.copy(
            emergencyStopVisible = false,
            physicalStopConfirmationAllowed = false,
            stopAttemptCompleted = false,
            runningControlRecovered = false,
            targetSpeedSynchronized = false,
            lastMessage = if (recoveryRequired) {
                "Stopped. Reconnect before starting again."
            } else {
                "Stopped."
            },
        )
        stopRequestedAtEpochMs = null
        logger.log(
            PacketDirection.LOCAL,
            "STOP_CONFIRMED_BY_STATUS_AND_ZERO_SPEED",
            connection.gattState.value.deviceAddress,
            parsedValue = "Fresh 2ADA stopped status and post-STOP 0.0 km/h telemetry",
        )
    }

    private fun refreshReconnectedRunningControl(treadmill: TreadmillState) {
        val current = _controlUiState.value
        if (current.runningControlRecovered && current.targetSpeedSynchronized) return
        val gatt = connection.gattState.value
        if (gatt.connectionState != GattConnectionState.READY) return
        val analysis = protocolAnalysis.value
        val target = ReconnectedRunningControl.recoverableTarget(
            controllerReady = analysis.productionControllerReady,
            controlGranted = current.controlGranted && ftmsProtocol.controlGranted.value,
            recoveryRequired = current.recoveryRequired,
            localStartAttempted = localStartSequenceAttemptedSessionId == gatt.sessionId,
            treadmill = treadmill,
            supportedRange = analysis.supportedSpeedRange,
            trainingStatusCode = analysis.trainingStatusCode,
        ) ?: return
        _controlUiState.value = current.copy(
            emergencyStopVisible = true,
            physicalStopConfirmationAllowed = false,
            runningControlRecovered = true,
            targetSpeedSynchronized = true,
            targetSpeedKmh = target,
            lastMessage = "Reconnected while running. Control restored at %.1f km/h; Start was not sent.".format(target),
        )
        logger.log(
            PacketDirection.LOCAL,
            "RUNNING_CONTROL_RECOVERED",
            gatt.deviceAddress,
            parsedValue = "Fresh Request Control plus current-session running mode and aligned telemetry at %.1f km/h; no Start sent".format(target),
        )
    }

    private suspend fun performControlOperation(
        pendingMessage: String,
        activeOperation: ControlOperation,
        waitForCurrentProcedure: Boolean = false,
        operation: suspend () -> Result<Unit>,
    ): Result<Unit> {
        if (controlMutex.isLocked && !waitForCurrentProcedure) {
            return Result.failure(IllegalStateException("Wait for the current FTMS procedure to finish."))
        }
        return controlMutex.withLock {
            _controlUiState.value = _controlUiState.value.copy(
                operationInProgress = true,
                activeOperation = activeOperation,
                lastMessage = pendingMessage,
            )
            val result = runCatching { operation() }.fold(
                onSuccess = { it },
                onFailure = { Result.failure(it) },
            )
            val message = result.fold(
                onSuccess = { "$pendingMessage Confirmed by the correlated FTMS Control Point indication." },
                onFailure = { it.message ?: "FTMS operation failed." },
            )
            _controlUiState.value = _controlUiState.value.copy(
                operationInProgress = false,
                activeOperation = ControlOperation.NONE,
                lastMessage = message,
            )
            logger.log(
                PacketDirection.LOCAL,
                "CONTROL_OPERATION_RESULT",
                connection.gattState.value.deviceAddress,
                parsedValue = message,
            )
            result
        }
    }
}
