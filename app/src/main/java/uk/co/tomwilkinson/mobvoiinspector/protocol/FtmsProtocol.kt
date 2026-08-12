package uk.co.tomwilkinson.mobvoiinspector.protocol

import uk.co.tomwilkinson.mobvoiinspector.ble.GattTransport
import uk.co.tomwilkinson.mobvoiinspector.ble.GattConnectionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException

class FtmsProtocol(
    private val transport: GattTransport,
    private val controlPointTimeoutMs: Long = 30_000L,
    private val noResponseControlPointTimeoutMs: Long = 8_000L,
    private val elapsedRealtimeMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val currentEpochTimeMs: () -> Long = System::currentTimeMillis,
    private val isVerifiedN4092aController: () -> Boolean = { false },
) : TreadmillProtocol {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val state = MutableStateFlow(TreadmillState())
    private val stateMutex = Mutex()
    private val treadmillDataAccumulator = FtmsTreadmillDataAccumulator()
    private val sessionStatsAccumulator = SessionStatsAccumulator()
    private val _localSessionStats = MutableStateFlow(LocalSessionStats())
    val localSessionStats: StateFlow<LocalSessionStats> = _localSessionStats.asStateFlow()

    private val _controlGranted = MutableStateFlow(false)
    val controlGranted: StateFlow<Boolean> = _controlGranted.asStateFlow()
    private val _controlChannelRecoveryRequired = MutableStateFlow(false)
    val controlChannelRecoveryRequired: StateFlow<Boolean> =
        _controlChannelRecoveryRequired.asStateFlow()
    @Volatile
    private var observedSessionId = transport.gattState.value.sessionId
    @Volatile
    private var controlGrantedSessionId: Long? = null
    @Volatile
    private var quirkProbeAttemptedSessionId: Long? = null
    @Volatile
    private var quirkProbeCompletedSessionId: Long? = null
    @Volatile
    private var quirkControlChannelPoisonedSessionId: Long? = null

    init {
        scope.launch {
            transport.incomingPackets.collect { packet ->
                stateMutex.withLock {
                    // Android can deliver or buffer callbacks from an older GATT after a new
                    // session is installed, or after the current GATT has disconnected. Old
                    // status/telemetry must never revive or populate an offline/new session.
                    val gatt = transport.gattState.value
                    if (packet.sessionId == gatt.sessionId && gatt.isConnected) {
                        when {
                            packet.serviceUuid.equals(FtmsUuids.SERVICE, true) &&
                                packet.characteristicUuid.equals(FtmsUuids.TREADMILL_DATA, true) -> {
                                runCatching {
                                    FtmsParser.parseTreadmillData(
                                        packet.value,
                                        verifiedN4092a = runCatching(isVerifiedN4092aController)
                                            .getOrDefault(false),
                                    )
                                }
                                    .mapCatching(treadmillDataAccumulator::accept)
                                    .onSuccess { data ->
                                        if (data != null) {
                                            _localSessionStats.value = sessionStatsAccumulator.onTelemetry(
                                                observedSpeedKmh = data.instantaneousSpeedKmh,
                                                nowMs = elapsedRealtimeMs(),
                                                n4092aRawStepCount = data.n4092aRawStepCount,
                                                reportedDistanceKm = data.totalDistanceKm,
                                            )
                                            state.value = FtmsParser.stateFrom(data, state.value).copy(
                                                telemetryTimestampEpochMs = packet.timestampEpochMs,
                                            )
                                        }
                                    }
                            }

                            packet.serviceUuid.equals(FtmsUuids.SERVICE, true) &&
                                packet.characteristicUuid.equals(FtmsUuids.FITNESS_MACHINE_STATUS, true) -> {
                                val description = FtmsParser.describeStatus(packet.value)
                                val opcode = packet.value.firstOrNull()?.toInt()?.and(0xFF)
                                val runState = when (opcode) {
                                    0x02 -> if (packet.value.getOrNull(1)?.toInt()?.and(0xFF) == 0x02) {
                                        TreadmillRunState.PAUSED
                                    } else {
                                        TreadmillRunState.STOPPED
                                    }
                                    0x03 -> TreadmillRunState.STOPPED
                                    0x04 -> TreadmillRunState.RUNNING
                                    0xFF -> {
                                        clearControlGrant()
                                        state.value.runState
                                    }
                                    else -> state.value.runState
                                }
                                val authoritativeState = opcode == 0x02 || opcode == 0x03 || opcode == 0x04
                                if (authoritativeState) {
                                    _localSessionStats.value = sessionStatsAccumulator.onMachineStatus(
                                        runState = runState,
                                        nowMs = elapsedRealtimeMs(),
                                        timestampEpochMs = packet.timestampEpochMs,
                                    )
                                }
                                state.value = state.value.copy(
                                    runState = runState,
                                    machineStatusRunState = if (authoritativeState) {
                                        runState
                                    } else {
                                        state.value.machineStatusRunState
                                    },
                                    machineStatusTimestampEpochMs = if (authoritativeState) {
                                        packet.timestampEpochMs
                                    } else {
                                        state.value.machineStatusTimestampEpochMs
                                    },
                                    rawStatus = description,
                                )
                            }
                        }
                    }
                }
            }
        }
        scope.launch {
            transport.gattState.collect { gatt ->
                stateMutex.withLock {
                    if (gatt.sessionId != observedSessionId) {
                        observedSessionId = gatt.sessionId
                        _localSessionStats.value = sessionStatsAccumulator.onDisconnected(
                            nowMs = elapsedRealtimeMs(),
                            timestampEpochMs = currentEpochTimeMs(),
                        )
                        clearSessionScopedState()
                        treadmillDataAccumulator.reset()
                        state.value = TreadmillState()
                    }
                    if (gatt.connectionState == GattConnectionState.DISCONNECTED ||
                        gatt.connectionState == GattConnectionState.ERROR ||
                        gatt.connectionState == GattConnectionState.DISCONNECTING
                    ) {
                        _localSessionStats.value = sessionStatsAccumulator.onDisconnected(
                            nowMs = elapsedRealtimeMs(),
                            timestampEpochMs = currentEpochTimeMs(),
                        )
                        clearSessionScopedState()
                        treadmillDataAccumulator.reset()
                        state.value = TreadmillState()
                    }
                }
            }
        }
        scope.launch {
            while (isActive) {
                delay(1_000L)
                stateMutex.withLock {
                    val snapshot = sessionStatsAccumulator.snapshot(elapsedRealtimeMs())
                    if (snapshot != _localSessionStats.value) {
                        _localSessionStats.value = snapshot
                    }
                }
            }
        }
    }

    override suspend fun requestControl(): Result<Unit> {
        val sessionId = transport.gattState.value.sessionId
        val result = executeCommand(FtmsCommands.requestControl())
        if (result.isFailure) return result
        if (transport.gattState.value.sessionId != sessionId) {
            return Result.failure(IllegalStateException("The GATT session changed while Request Control was completing."))
        }
        grantControlForSession(sessionId)
        return Result.success(Unit)
    }

    /**
     * Session-scoped compatibility path for the captured N4092A's nonconforming 2AD9
     * properties. It sends Request Control (0x00) with the write mode proven on hardware.
     */
    suspend fun requestControlWithoutResponseProbe(): Result<Unit> {
        val sessionId = transport.gattState.value.sessionId
        if (quirkProbeAttemptedSessionId == sessionId) {
            return Result.failure(IllegalStateException("Request Control was already probed in this GATT session."))
        }
        quirkProbeAttemptedSessionId = sessionId
        val result = try {
            executeCommand(
                FtmsCommands.requestControl(),
                withResponse = false,
                timeoutMs = noResponseControlPointTimeoutMs,
                abortConnectionOnTimeout = false,
            )
        } finally {
            if (transport.gattState.value.sessionId == sessionId) {
                quirkProbeCompletedSessionId = sessionId
            }
        }
        if (result.isSuccess) {
            if (transport.gattState.value.sessionId != sessionId) {
                return Result.failure(IllegalStateException("The GATT session changed while the probe was completing."))
            }
            grantControlForSession(sessionId)
        }
        return result
    }

    /**
     * Exact N4092A start sequence; repository fingerprinting is mandatory. Start is never
     * transmitted unless Set Target Speed 1.0 received its correlated success indication.
     * Successful procedures may be repeated in the same session. An ambiguous failed motion
     * procedure poisons further Start/speed writes until reconnect because FTMS has no
     * transaction identifier with which to reject a late same-opcode indication.
     */
    suspend fun startAtMinimumWithoutResponse(
        shouldAbortBeforeStart: () -> Boolean,
        onStartCommandAboutToSend: () -> Unit,
    ): Result<Unit> {
        val sessionId = transport.gattState.value.sessionId
        if (!hasControlForCurrentSession() || quirkProbeCompletedSessionId != sessionId) {
            return Result.failure(
                IllegalStateException("The treadmill has not granted control in this connection."),
            )
        }
        if (controlChannelNeedsRecovery(sessionId)) {
            return Result.failure(
                IllegalStateException("Reconnect before another Start or speed command; an earlier response was ambiguous."),
            )
        }
        return setSpeedWithoutResponseInternal(FtmsCommands.HARD_MINIMUM_SPEED_KMH).fold(
            onSuccess = {
                if (shouldAbortBeforeStart() || transport.gattState.value.sessionId != sessionId) {
                    Result.failure(StartCancelledException())
                } else {
                    onStartCommandAboutToSend()
                    if (shouldAbortBeforeStart() || transport.gattState.value.sessionId != sessionId) {
                        Result.failure(StartCancelledException())
                    } else {
                        val healthAttempt = stateMutex.withLock {
                            sessionStatsAccumulator.captureLocalStartHealthAttempt()
                        } ?: return@fold Result.failure(
                            IllegalStateException(
                                "The treadmill state changed before Start; wait for fresh stopped telemetry.",
                            ),
                        )
                        val startResult = executeNoResponseMotionCommand(FtmsCommands.startOrResume())
                        if (startResult.isSuccess) {
                            stateMutex.withLock {
                                _localSessionStats.value =
                                    sessionStatsAccumulator.confirmLocalStartHealthAttempt(healthAttempt)
                            }
                        }
                        startResult
                    }
                }
            },
            onFailure = { Result.failure(it) },
        )
    }

    suspend fun setSpeedWithoutResponse(kmh: Double): Result<Unit> {
        val sessionId = transport.gattState.value.sessionId
        if (!hasControlForCurrentSession() || quirkProbeCompletedSessionId != sessionId) {
            return Result.failure(IllegalStateException("The treadmill has not granted control in this connection."))
        }
        if (controlChannelNeedsRecovery(sessionId)) {
            return Result.failure(
                IllegalStateException("Reconnect before another Start or speed command; an earlier response was ambiguous."),
            )
        }
        return setSpeedWithoutResponseInternal(kmh)
    }

    private suspend fun setSpeedWithoutResponseInternal(kmh: Double): Result<Unit> {
        val command = runCatching { FtmsCommands.setTargetSpeed(kmh) }
            .getOrElse { return Result.failure(it) }
        return executeNoResponseMotionCommand(command)
    }

    suspend fun stopWithoutResponse(): Result<Unit> {
        transport.prioritiseNextOperation()
        return executeCommand(
            FtmsCommands.stop(),
            withResponse = false,
            timeoutMs = noResponseControlPointTimeoutMs,
            abortConnectionOnTimeout = false,
        )
    }

    override suspend fun start(): Result<Unit> {
        return start(onStartCommandAboutToSend = {})
    }

    suspend fun start(
        shouldAbortBeforeStart: () -> Boolean = { false },
        onStartCommandAboutToSend: () -> Unit,
    ): Result<Unit> {
        if (!hasControlForCurrentSession()) {
            return Result.failure(IllegalStateException("Request FTMS control in this connection before starting."))
        }
        // Safety invariant: every fresh start explicitly sets the documented minimum first.
        return setSpeed(FtmsCommands.HARD_MINIMUM_SPEED_KMH).fold(
            onSuccess = {
                if (shouldAbortBeforeStart()) {
                    return@fold Result.failure(StartCancelledException())
                }
                onStartCommandAboutToSend()
                if (shouldAbortBeforeStart()) {
                    return@fold Result.failure(StartCancelledException())
                }
                executeCommand(FtmsCommands.startOrResume())
            },
            onFailure = { Result.failure(it) },
        )
    }

    override suspend fun stop(): Result<Unit> {
        transport.prioritiseNextOperation()
        return executeCommand(FtmsCommands.stop())
    }

    override suspend fun setSpeed(kmh: Double): Result<Unit> {
        if (!hasControlForCurrentSession()) {
            return Result.failure(IllegalStateException("Request FTMS control in this connection before setting speed."))
        }
        val command = runCatching { FtmsCommands.setTargetSpeed(kmh) }
            .getOrElse { return Result.failure(it) }
        return executeCommand(command)
    }

    override fun observeState(): Flow<TreadmillState> = state

    fun close() {
        scope.cancel()
    }

    private fun hasControlForCurrentSession(): Boolean =
        _controlGranted.value && controlGrantedSessionId == transport.gattState.value.sessionId

    private fun grantControlForSession(sessionId: Long) {
        controlGrantedSessionId = sessionId
        _controlGranted.value = true
    }

    private fun clearControlGrant() {
        controlGrantedSessionId = null
        _controlGranted.value = false
    }

    private fun clearSessionScopedState() {
        clearControlGrant()
        quirkProbeAttemptedSessionId = null
        quirkProbeCompletedSessionId = null
        quirkControlChannelPoisonedSessionId = null
        _controlChannelRecoveryRequired.value = false
    }

    private fun controlChannelNeedsRecovery(sessionId: Long): Boolean =
        quirkControlChannelPoisonedSessionId == sessionId

    private fun requireControlChannelRecovery(sessionId: Long) {
        if (transport.gattState.value.sessionId != sessionId) return
        quirkControlChannelPoisonedSessionId = sessionId
        _controlChannelRecoveryRequired.value = true
    }

    private suspend fun executeNoResponseMotionCommand(command: ByteArray): Result<Unit> {
        val sessionId = transport.gattState.value.sessionId
        var confirmed = false
        return try {
            executeCommand(
                command,
                withResponse = false,
                timeoutMs = noResponseControlPointTimeoutMs,
                abortConnectionOnTimeout = false,
            ).also { confirmed = it.isSuccess }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            if (!confirmed) requireControlChannelRecovery(sessionId)
        }
    }

    private suspend fun executeCommand(
        command: ByteArray,
        withResponse: Boolean = true,
        timeoutMs: Long = controlPointTimeoutMs,
        abortConnectionOnTimeout: Boolean = true,
    ): Result<Unit> = coroutineScope {
        val commandSessionId = transport.gattState.value.sessionId
        val requestOpcode = command.firstOrNull()?.toInt()?.and(0xFF)
            ?: return@coroutineScope Result.failure(IllegalArgumentException("FTMS command is empty."))
        val response = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(timeoutMs) {
                transport.incomingPackets.first { packet ->
                    if (!packet.serviceUuid.equals(FtmsUuids.SERVICE, true) ||
                        !packet.characteristicUuid.equals(FtmsUuids.CONTROL_POINT, true) ||
                        packet.sessionId != commandSessionId
                    ) {
                        return@first false
                    }
                    val bytes = packet.value
                    bytes.size >= 3 &&
                        (bytes[0].toInt() and 0xFF) == FtmsControlOpcode.RESPONSE_CODE &&
                        (bytes[1].toInt() and 0xFF) == requestOpcode
                }
            }
        }
        val write = transport.writeCharacteristic(
            FtmsUuids.SERVICE,
            FtmsUuids.CONTROL_POINT,
            command,
            withResponse = withResponse,
        )
        if (write.isFailure) {
            response.cancel()
            return@coroutineScope Result.failure(write.exceptionOrNull() ?: IllegalStateException("FTMS write failed."))
        }
        val packet = runCatching { response.await() }
            .getOrElse {
                if (it is TimeoutCancellationException) {
                    if (abortConnectionOnTimeout && transport.gattState.value.sessionId == commandSessionId) {
                        transport.abortConnection("FTMS Control Point indication timed out")
                    }
                }
                return@coroutineScope Result.failure(it)
            }
        val parsed = runCatching { FtmsParser.parseControlPointResponse(packet.value) }
            .getOrElse { return@coroutineScope Result.failure(it) }
        if (parsed.resultCode == FtmsResultCode.CONTROL_NOT_PERMITTED) {
            clearControlGrant()
        }
        if (parsed.successful) {
            Result.success(Unit)
        } else {
            Result.failure(FtmsCommandRejectedException(parsed.requestOpcode, parsed.resultCode, parsed.resultLabel))
        }
    }

    private class FtmsCommandRejectedException(opcode: Int, result: Int, label: String) :
        Exception(
            "FTMS rejected opcode 0x${opcode.toString(16).padStart(2, '0')} " +
                "with result 0x${result.toString(16).padStart(2, '0')} ($label).",
        )

    private class StartCancelledException : Exception("Start cancelled because STOP was requested.")

}

internal class FtmsTreadmillDataAccumulator {
    private var pending: TreadmillData? = null

    fun accept(fragment: TreadmillData): TreadmillData? {
        val combined = pending?.mergeWith(fragment) ?: fragment
        return if (fragment.flags and 0x01 != 0) {
            pending = combined
            null
        } else {
            pending = null
            combined
        }
    }

    fun reset() {
        pending = null
    }
}

private fun TreadmillData.mergeWith(newer: TreadmillData): TreadmillData = TreadmillData(
    flags = flags or newer.flags,
    instantaneousSpeedKmh = newer.instantaneousSpeedKmh ?: instantaneousSpeedKmh,
    averageSpeedKmh = newer.averageSpeedKmh ?: averageSpeedKmh,
    totalDistanceKm = newer.totalDistanceKm ?: totalDistanceKm,
    inclinationPercent = newer.inclinationPercent ?: inclinationPercent,
    rampAngleDegrees = newer.rampAngleDegrees ?: rampAngleDegrees,
    positiveElevationGainMetres = newer.positiveElevationGainMetres ?: positiveElevationGainMetres,
    negativeElevationGainMetres = newer.negativeElevationGainMetres ?: negativeElevationGainMetres,
    instantaneousPaceRaw = newer.instantaneousPaceRaw ?: instantaneousPaceRaw,
    averagePaceRaw = newer.averagePaceRaw ?: averagePaceRaw,
    totalEnergyKcal = newer.totalEnergyKcal ?: totalEnergyKcal,
    energyPerHourKcal = newer.energyPerHourKcal ?: energyPerHourKcal,
    energyPerMinuteKcal = newer.energyPerMinuteKcal ?: energyPerMinuteKcal,
    heartRateBpm = newer.heartRateBpm ?: heartRateBpm,
    metabolicEquivalent = newer.metabolicEquivalent ?: metabolicEquivalent,
    elapsedSeconds = newer.elapsedSeconds ?: elapsedSeconds,
    remainingSeconds = newer.remainingSeconds ?: remainingSeconds,
    forceOnBeltNewtons = newer.forceOnBeltNewtons ?: forceOnBeltNewtons,
    powerOutputWatts = newer.powerOutputWatts ?: powerOutputWatts,
    n4092aRawStepCount = newer.n4092aRawStepCount ?: n4092aRawStepCount,
)
