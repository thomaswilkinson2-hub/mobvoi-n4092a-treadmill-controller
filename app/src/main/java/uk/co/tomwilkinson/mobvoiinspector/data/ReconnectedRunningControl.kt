package uk.co.tomwilkinson.mobvoiinspector.data

import uk.co.tomwilkinson.mobvoiinspector.protocol.FtmsCommands
import uk.co.tomwilkinson.mobvoiinspector.protocol.SupportedSpeedRange
import uk.co.tomwilkinson.mobvoiinspector.protocol.TreadmillState
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/** Pure safety rules for adopting a treadmill that was already moving when GATT reconnected. */
internal object ReconnectedRunningControl {
    fun beginNewGattSession(previous: ControlUiState): ControlUiState = ControlUiState(
        // A new Bluetooth session clears command-channel ambiguity, but it cannot prove
        // that a belt which may have been moving has stopped.
        emergencyStopVisible = previous.emergencyStopVisible,
        physicalStopConfirmationAllowed = false,
        recoveryRequired = false,
        lastMessage = "Connecting to the treadmill…",
    )

    fun recoverableTarget(
        controllerReady: Boolean,
        controlGranted: Boolean,
        recoveryRequired: Boolean,
        localStartAttempted: Boolean,
        treadmill: TreadmillState,
        supportedRange: SupportedSpeedRange?,
        trainingStatusCode: Int?,
    ): Double? {
        if (!controllerReady || !controlGranted || recoveryRequired || localStartAttempted) return null
        if (!treadmill.motionDetected || treadmill.telemetryTimestampEpochMs == null) return null
        val currentRunningModeConfirmed = when (treadmill.machineStatusRunState) {
            uk.co.tomwilkinson.mobvoiinspector.protocol.TreadmillRunState.RUNNING -> true
            uk.co.tomwilkinson.mobvoiinspector.protocol.TreadmillRunState.STOPPED,
            uk.co.tomwilkinson.mobvoiinspector.protocol.TreadmillRunState.PAUSED,
            -> false
            else -> trainingStatusCode == MANUAL_MODE_TRAINING_STATUS
        }
        if (!currentRunningModeConfirmed) return null
        val speed = treadmill.speedKmh?.takeIf { it.isFinite() && it > 0.0 } ?: return null
        val range = supportedRange ?: return null
        if (!range.minimumKmh.isFinite() || !range.maximumKmh.isFinite() ||
            !range.incrementKmh.isFinite() || range.incrementKmh <= 0.0
        ) return null

        val minimum = max(FtmsCommands.HARD_MINIMUM_SPEED_KMH, range.minimumKmh)
        val maximum = min(FtmsCommands.HARD_MAXIMUM_SPEED_KMH, range.maximumKmh)
        if (speed !in minimum..maximum) return null
        val steps = round((speed - range.minimumKmh) / range.incrementKmh)
        val aligned = range.minimumKmh + steps * range.incrementKmh
        if (aligned !in minimum..maximum || abs(speed - aligned) > ALIGNMENT_TOLERANCE_KMH) return null
        return aligned
    }

    private const val ALIGNMENT_TOLERANCE_KMH = 0.01
    private const val MANUAL_MODE_TRAINING_STATUS = 0x0D
}
