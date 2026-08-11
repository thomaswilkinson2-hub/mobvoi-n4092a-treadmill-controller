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
            treadmill = TreadmillState(speedKmh = 0.0),
        )

        assertTrue(policy.canStart)
        assertFalse(policy.canStop)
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
                emergencyStopVisible = true,
                noResponseStopTransportLatched = true,
            ),
            treadmill = TreadmillState(
                speedKmh = 1.5,
                motionDetected = true,
                machineStatusRunState = TreadmillRunState.RUNNING,
            ),
        )

        assertTrue(policy.canStop)
        assertTrue(policy.canIncrease)
        assertTrue(policy.canDecrease)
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
                emergencyStopVisible = true,
            ),
            treadmill = TreadmillState(machineStatusRunState = TreadmillRunState.RUNNING),
        )

        assertFalse(at(1.0).canDecrease)
        assertTrue(at(1.0).canIncrease)
        assertTrue(at(6.0).canDecrease)
        assertFalse(at(6.0).canIncrease)
    }
}
