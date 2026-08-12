package uk.co.tomwilkinson.mobvoiinspector.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.co.tomwilkinson.mobvoiinspector.protocol.TreadmillRunState
import uk.co.tomwilkinson.mobvoiinspector.protocol.TreadmillState

class RemoteControlPolicyTest {
    @Test
    fun `ready and stopped enables Start but not speed or STOP`() {
        val policy = RemoteControlPolicy.derive(
            isConnected = true,
            controllerReady = true,
            control = ControlUiState(controlGranted = true),
            treadmill = TreadmillState(
                speedKmh = 0.0,
                telemetryTimestampEpochMs = 1L,
            ),
        )

        assertTrue(policy.canStart)
        assertFalse(policy.canStop)
        assertFalse(policy.canIncrease)
        assertFalse(policy.canDecrease)
    }

    @Test
    fun `fresh grant before first telemetry never enables Start`() {
        val policy = RemoteControlPolicy.derive(
            isConnected = true,
            controllerReady = true,
            control = ControlUiState(controlGranted = true),
            treadmill = TreadmillState(),
        )

        assertFalse(policy.canStart)
        assertFalse(policy.canIncrease)
        assertFalse(policy.canDecrease)
    }

    @Test
    fun `countdown telemetry exposes STOP without enabling speed`() {
        val policy = RemoteControlPolicy.derive(
            isConnected = true,
            controllerReady = true,
            control = ControlUiState(
                controlGranted = true,
                emergencyStopVisible = true,
                noResponseStopTransportLatched = true,
            ),
            treadmill = TreadmillState(speedKmh = 1.0, motionDetected = true),
        )

        assertFalse(policy.canStart)
        assertTrue(policy.canStop)
        assertFalse(policy.canIncrease)
        assertFalse(policy.canDecrease)
    }

    @Test
    fun `authoritative Running can never enable Start even before the safety collector catches up`() {
        val policy = RemoteControlPolicy.derive(
            isConnected = true,
            controllerReady = true,
            control = ControlUiState(controlGranted = true),
            treadmill = TreadmillState(machineStatusRunState = TreadmillRunState.RUNNING),
        )

        assertFalse(policy.canStart)
    }

    @Test
    fun `authoritative Running enables half-step controls and STOP`() {
        val policy = RemoteControlPolicy.derive(
            isConnected = true,
            controllerReady = true,
            control = ControlUiState(
                controlGranted = true,
                targetSpeedKmh = 1.5,
                targetSpeedSynchronized = true,
                emergencyStopVisible = true,
                noResponseStopTransportLatched = true,
            ),
            treadmill = TreadmillState(
                speedKmh = 1.5,
                motionDetected = true,
                telemetryTimestampEpochMs = 1L,
                machineStatusRunState = TreadmillRunState.RUNNING,
            ),
        )

        assertTrue(policy.canStop)
        assertTrue(policy.canIncrease)
        assertTrue(policy.canDecrease)
    }

    @Test
    fun `reattached running control enables speed and STOP but never Start`() {
        val policy = RemoteControlPolicy.derive(
            isConnected = true,
            controllerReady = true,
            control = ControlUiState(
                controlGranted = true,
                targetSpeedKmh = 2.0,
                targetSpeedSynchronized = true,
                runningControlRecovered = true,
                emergencyStopVisible = true,
                noResponseStopTransportLatched = true,
            ),
            treadmill = TreadmillState(
                speedKmh = 2.0,
                motionDetected = true,
                telemetryTimestampEpochMs = 2L,
            ),
        )

        assertFalse(policy.canStart)
        assertTrue(policy.canStop)
        assertTrue(policy.canIncrease)
        assertTrue(policy.canDecrease)
    }

    @Test
    fun `reattached motion without synchronized target keeps speed locked`() {
        val policy = RemoteControlPolicy.derive(
            isConnected = true,
            controllerReady = true,
            control = ControlUiState(
                controlGranted = true,
                runningControlRecovered = true,
                emergencyStopVisible = true,
                noResponseStopTransportLatched = true,
            ),
            treadmill = TreadmillState(
                speedKmh = 1.8,
                motionDetected = true,
                telemetryTimestampEpochMs = 3L,
            ),
        )

        assertFalse(policy.canStart)
        assertTrue(policy.canStop)
        assertFalse(policy.canIncrease)
        assertFalse(policy.canDecrease)
    }

    @Test
    fun `latched reattach state without current positive telemetry keeps speed locked`() {
        val policy = RemoteControlPolicy.derive(
            isConnected = true,
            controllerReady = true,
            control = ControlUiState(
                controlGranted = true,
                targetSpeedKmh = 2.0,
                targetSpeedSynchronized = true,
                runningControlRecovered = true,
                emergencyStopVisible = true,
                noResponseStopTransportLatched = true,
            ),
            treadmill = TreadmillState(
                speedKmh = 0.0,
                telemetryTimestampEpochMs = 4L,
                machineStatusRunState = TreadmillRunState.STOPPED,
            ),
        )

        assertFalse(policy.canStart)
        assertTrue(policy.canStop)
        assertFalse(policy.canIncrease)
        assertFalse(policy.canDecrease)
    }

    @Test
    fun `operation or recovery locks motion controls but never the latched STOP`() {
        for (control in listOf(
            ControlUiState(
                controlGranted = true,
                operationInProgress = true,
                emergencyStopVisible = true,
                noResponseStopTransportLatched = true,
            ),
            ControlUiState(
                controlGranted = true,
                recoveryRequired = true,
                emergencyStopVisible = true,
                noResponseStopTransportLatched = true,
            ),
            ControlUiState(
                controlGranted = true,
                stopAttemptCompleted = true,
                targetSpeedSynchronized = true,
                emergencyStopVisible = true,
                noResponseStopTransportLatched = true,
            ),
        )) {
            val policy = RemoteControlPolicy.derive(
                isConnected = true,
                controllerReady = true,
                control = control,
                treadmill = TreadmillState(
                    motionDetected = true,
                    machineStatusRunState = TreadmillRunState.RUNNING,
                ),
            )

            assertFalse(policy.canStart)
            assertFalse(policy.canIncrease)
            assertFalse(policy.canDecrease)
            assertTrue(policy.canStop)
        }
    }

    @Test
    fun `speed boundaries disable only the outward button`() {
        fun at(target: Double) = RemoteControlPolicy.derive(
            isConnected = true,
            controllerReady = true,
            control = ControlUiState(
                controlGranted = true,
                targetSpeedKmh = target,
                targetSpeedSynchronized = true,
                emergencyStopVisible = true,
            ),
            treadmill = TreadmillState(
                speedKmh = target,
                motionDetected = true,
                telemetryTimestampEpochMs = 1L,
                machineStatusRunState = TreadmillRunState.RUNNING,
            ),
        )

        assertFalse(at(1.0).canDecrease)
        assertTrue(at(1.0).canIncrease)
        assertTrue(at(6.0).canDecrease)
        assertFalse(at(6.0).canIncrease)
    }
}
