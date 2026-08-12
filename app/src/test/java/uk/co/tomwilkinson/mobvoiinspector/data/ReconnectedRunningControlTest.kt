package uk.co.tomwilkinson.mobvoiinspector.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.co.tomwilkinson.mobvoiinspector.protocol.SupportedSpeedRange
import uk.co.tomwilkinson.mobvoiinspector.protocol.TreadmillRunState
import uk.co.tomwilkinson.mobvoiinspector.protocol.TreadmillState

class ReconnectedRunningControlTest {
    private val capturedRange = SupportedSpeedRange(1.0, 6.0, 0.5)

    @Test
    fun `new GATT session keeps motion warning but clears old command recovery`() {
        val previous = ControlUiState(
            controlGranted = true,
            emergencyStopVisible = true,
            physicalStopConfirmationAllowed = true,
            controllerPreparationAttempted = true,
            noResponseStopTransportLatched = true,
            recoveryRequired = true,
            runningControlRecovered = true,
            targetSpeedSynchronized = true,
            targetSpeedKmh = 2.0,
        )

        val next = ReconnectedRunningControl.beginNewGattSession(previous)

        assertTrue(next.emergencyStopVisible)
        assertFalse(next.controlGranted)
        assertFalse(next.recoveryRequired)
        assertFalse(next.physicalStopConfirmationAllowed)
        assertFalse(next.controllerPreparationAttempted)
        assertFalse(next.runningControlRecovered)
        assertFalse(next.targetSpeedSynchronized)
        assertEquals(1.0, next.targetSpeedKmh, 0.0)
    }

    @Test
    fun `fresh aligned moving telemetry establishes the reconnect target`() {
        val target = recoverableTarget(speedKmh = 2.0)

        assertEquals(2.0, target!!, 0.0)
    }

    @Test
    fun `off-grid deceleration telemetry cannot establish a speed target`() {
        assertNull(recoverableTarget(speedKmh = 1.8))
        assertNull(recoverableTarget(speedKmh = 0.0, motionDetected = false))
        assertNull(recoverableTarget(speedKmh = 6.5))
    }

    @Test
    fun `reconnect adoption requires fresh grant and rejects a local Start countdown`() {
        assertNull(recoverableTarget(speedKmh = 2.0, controlGranted = false))
        assertNull(recoverableTarget(speedKmh = 2.0, localStartAttempted = true))
        assertNull(recoverableTarget(speedKmh = 2.0, recoveryRequired = true))
        assertNull(recoverableTarget(speedKmh = 2.0, telemetryTimestamp = null))
        assertNull(recoverableTarget(speedKmh = 2.0, trainingStatusCode = 0x0E))
    }

    @Test
    fun `authoritative Running can replace the Manual mode snapshot`() {
        assertEquals(
            2.0,
            recoverableTarget(
                speedKmh = 2.0,
                trainingStatusCode = null,
                machineStatusRunState = TreadmillRunState.RUNNING,
            )!!,
            0.0,
        )
    }

    @Test
    fun `explicit stopped or paused status overrides a stale Manual mode value`() {
        assertNull(
            recoverableTarget(
                speedKmh = 1.5,
                machineStatusRunState = TreadmillRunState.STOPPED,
            ),
        )
        assertNull(
            recoverableTarget(
                speedKmh = 1.5,
                machineStatusRunState = TreadmillRunState.PAUSED,
            ),
        )
    }

    private fun recoverableTarget(
        speedKmh: Double,
        motionDetected: Boolean = speedKmh > 0.0,
        controlGranted: Boolean = true,
        localStartAttempted: Boolean = false,
        recoveryRequired: Boolean = false,
        telemetryTimestamp: Long? = 1L,
        trainingStatusCode: Int? = 0x0D,
        machineStatusRunState: TreadmillRunState? = null,
    ): Double? = ReconnectedRunningControl.recoverableTarget(
        controllerReady = true,
        controlGranted = controlGranted,
        recoveryRequired = recoveryRequired,
        localStartAttempted = localStartAttempted,
        treadmill = TreadmillState(
            speedKmh = speedKmh,
            motionDetected = motionDetected,
            telemetryTimestampEpochMs = telemetryTimestamp,
            machineStatusRunState = machineStatusRunState,
        ),
        supportedRange = capturedRange,
        trainingStatusCode = trainingStatusCode,
    )
}
