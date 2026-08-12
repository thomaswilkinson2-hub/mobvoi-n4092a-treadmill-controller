package uk.co.tomwilkinson.mobvoiinspector.protocol

import kotlinx.coroutines.flow.Flow

enum class TreadmillRunState {
    UNKNOWN,
    STANDBY,
    RUNNING,
    PAUSED,
    STOPPED,
}

data class TreadmillState(
    val speedKmh: Double? = null,
    val averageSpeedKmh: Double? = null,
    val elapsedSeconds: Int? = null,
    val distanceKm: Double? = null,
    val caloriesKcal: Int? = null,
    val heartRateBpm: Int? = null,
    /** Raw vendor counter; use LocalSessionStats.measuredSteps for a session-safe delta. */
    val n4092aRawStepCount: Int? = null,
    val runState: TreadmillRunState = TreadmillRunState.UNKNOWN,
    val motionDetected: Boolean = false,
    val telemetryTimestampEpochMs: Long? = null,
    /** Latest state explicitly reported by Fitness Machine Status (2ADA). */
    val machineStatusRunState: TreadmillRunState? = null,
    /** Packet timestamp used to distinguish a fresh STOP status from an older idle status. */
    val machineStatusTimestampEpochMs: Long? = null,
    val rawStatus: String? = null,
)

interface TreadmillProtocol {
    suspend fun requestControl(): Result<Unit>
    suspend fun start(): Result<Unit>
    suspend fun stop(): Result<Unit>
    suspend fun setSpeed(kmh: Double): Result<Unit>
    fun observeState(): Flow<TreadmillState>
}
