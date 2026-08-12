package uk.co.tomwilkinson.mobvoiinspector.data

import uk.co.tomwilkinson.mobvoiinspector.protocol.FtmsCommands
import uk.co.tomwilkinson.mobvoiinspector.protocol.TreadmillRunState
import uk.co.tomwilkinson.mobvoiinspector.protocol.TreadmillState

/** Pure, testable enablement policy shared by the controller UI. */
data class RemoteControlPolicy(
    val canStart: Boolean,
    val canStop: Boolean,
    val canIncrease: Boolean,
    val canDecrease: Boolean,
) {
    companion object {
        fun derive(
            isConnected: Boolean,
            controllerReady: Boolean,
            control: ControlUiState,
            treadmill: TreadmillState,
        ): RemoteControlPolicy {
            val authoritativeRunning =
                treadmill.machineStatusRunState == TreadmillRunState.RUNNING
            val runningConfirmed = authoritativeRunning || control.runningControlRecovered
            val freshMotionTelemetry = treadmill.telemetryTimestampEpochMs != null &&
                treadmill.motionDetected && (treadmill.speedKmh ?: 0.0) > 0.0
            val freshStationaryTelemetry = treadmill.telemetryTimestampEpochMs != null &&
                treadmill.speedKmh == 0.0 && !treadmill.motionDetected
            val canAdjust = isConnected && controllerReady && runningConfirmed && freshMotionTelemetry &&
                control.targetSpeedSynchronized && control.controlGranted &&
                !control.operationInProgress && !control.stopAttemptCompleted &&
                !control.recoveryRequired
            return RemoteControlPolicy(
                canStart = isConnected && controllerReady && control.controlGranted &&
                    !control.operationInProgress && !control.recoveryRequired &&
                    !control.emergencyStopVisible && !treadmill.motionDetected &&
                    !control.runningControlRecovered && freshStationaryTelemetry &&
                    treadmill.machineStatusRunState != TreadmillRunState.RUNNING,
                canStop = control.emergencyStopVisible && isConnected &&
                    (control.controlGranted || control.noResponseStopTransportLatched),
                canIncrease = canAdjust &&
                    control.targetSpeedKmh < FtmsCommands.HARD_MAXIMUM_SPEED_KMH,
                canDecrease = canAdjust &&
                    control.targetSpeedKmh > FtmsCommands.HARD_MINIMUM_SPEED_KMH,
            )
        }
    }
}
