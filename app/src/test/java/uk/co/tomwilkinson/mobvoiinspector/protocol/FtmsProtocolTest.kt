package uk.co.tomwilkinson.mobvoiinspector.protocol

import uk.co.tomwilkinson.mobvoiinspector.ble.GattConnectionState
import uk.co.tomwilkinson.mobvoiinspector.ble.GattState
import uk.co.tomwilkinson.mobvoiinspector.ble.GattTransport
import uk.co.tomwilkinson.mobvoiinspector.ble.IncomingGattPacket
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FtmsProtocolTest {
    @Test
    fun `safe start always sets one kilomet per hour before start opcode`() = runBlocking {
        val transport = AcknowledgingTransport()
        val protocol = FtmsProtocol(transport)

        assertTrue(protocol.requestControl().isSuccess)
        var startMayBeActive = false
        assertTrue(protocol.start(onStartCommandAboutToSend = { startMayBeActive = true }).isSuccess)

        assertTrue(startMayBeActive)
        assertEquals(3, transport.writes.size)
        assertArrayEquals(hex("00"), transport.writes[0])
        assertArrayEquals(hex("02 64 00"), transport.writes[1])
        assertArrayEquals(hex("07"), transport.writes[2])
        assertTrue(transport.writeWithResponse.all { it })
        protocol.close()
    }

    @Test
    fun `N4092A probe sends only request control without response`() = runBlocking {
        val transport = AcknowledgingTransport()
        val protocol = FtmsProtocol(transport)

        val result = protocol.requestControlWithoutResponseProbe()

        assertTrue(result.isSuccess)
        assertEquals(1, transport.writes.size)
        assertArrayEquals(hex("00"), transport.writes.single())
        assertEquals(false, transport.writeWithResponse.single())
        assertTrue(protocol.controlGranted.value)
        protocol.close()
    }

    @Test
    fun `N4092A fixed minimum test sequences speed start and stop without response`() = runBlocking {
        val transport = AcknowledgingTransport()
        val protocol = FtmsProtocol(transport)
        var startMayBeActive = false
        assertTrue(protocol.requestControlWithoutResponseProbe().isSuccess)
        transport.clearWrites()

        val start = protocol.startAtMinimumWithoutResponse(
            shouldAbortBeforeStart = { false },
            onStartCommandAboutToSend = { startMayBeActive = true },
        )
        val stop = protocol.stopWithoutResponse()

        assertTrue(start.isSuccess)
        assertTrue(stop.isSuccess)
        assertTrue(startMayBeActive)
        assertEquals(3, transport.writes.size)
        assertArrayEquals(hex("02 64 00"), transport.writes[0])
        assertArrayEquals(hex("07"), transport.writes[1])
        assertArrayEquals(hex("08 01"), transport.writes[2])
        assertTrue(transport.writeWithResponse.none { it })
        assertTrue(transport.priorityRequested)
        protocol.close()
    }

    @Test
    fun `N4092A stop latch after target acknowledgement suppresses start`() = runBlocking {
        val transport = AcknowledgingTransport()
        val protocol = FtmsProtocol(transport)
        assertTrue(protocol.requestControlWithoutResponseProbe().isSuccess)
        transport.clearWrites()

        val result = protocol.startAtMinimumWithoutResponse(
            shouldAbortBeforeStart = { true },
            onStartCommandAboutToSend = {},
        )

        assertTrue(result.isFailure)
        assertEquals(1, transport.writes.size)
        assertArrayEquals(hex("02 64 00"), transport.writes.single())
        assertEquals(false, transport.writeWithResponse.single())
        protocol.close()
    }

    @Test
    fun `N4092A rejected target speed never transmits start`() = runBlocking {
        val transport = AcknowledgingTransport { opcode ->
            if (opcode == FtmsControlOpcode.SET_TARGET_SPEED) {
                FtmsResultCode.OPERATION_FAILED
            } else {
                FtmsResultCode.SUCCESS
            }
        }
        val protocol = FtmsProtocol(transport)
        assertTrue(protocol.requestControlWithoutResponseProbe().isSuccess)
        transport.clearWrites()

        val result = protocol.startAtMinimumWithoutResponse(
            shouldAbortBeforeStart = { false },
            onStartCommandAboutToSend = {},
        )

        assertTrue(result.isFailure)
        assertEquals(1, transport.writes.size)
        assertArrayEquals(hex("02 64 00"), transport.writes.single())
        assertTrue(protocol.controlChannelRecoveryRequired.value)

        val retry = protocol.setSpeedWithoutResponse(1.5)
        assertTrue(retry.isFailure)
        assertEquals(1, transport.writes.size)
        protocol.close()
    }

    @Test
    fun `N4092A fixed start requires completed probe in same session`() = runBlocking {
        val transport = AcknowledgingTransport()
        val protocol = FtmsProtocol(transport)

        val result = protocol.startAtMinimumWithoutResponse(
            shouldAbortBeforeStart = { false },
            onStartCommandAboutToSend = {},
        )

        assertTrue(result.isFailure)
        assertTrue(transport.writes.isEmpty())
        protocol.close()
    }

    @Test
    fun `N4092A Start STOP Start can be repeated in one GATT session`() = runBlocking {
        val transport = AcknowledgingTransport()
        val protocol = FtmsProtocol(transport)
        assertTrue(protocol.requestControlWithoutResponseProbe().isSuccess)
        transport.clearWrites()

        val first = protocol.startAtMinimumWithoutResponse(
            shouldAbortBeforeStart = { false },
            onStartCommandAboutToSend = {},
        )
        val stop = protocol.stopWithoutResponse()
        val second = protocol.startAtMinimumWithoutResponse(
            shouldAbortBeforeStart = { false },
            onStartCommandAboutToSend = {},
        )

        assertTrue(first.isSuccess)
        assertTrue(stop.isSuccess)
        assertTrue(second.isSuccess)
        assertEquals(5, transport.writes.size)
        assertArrayEquals(hex("02 64 00"), transport.writes[0])
        assertArrayEquals(hex("07"), transport.writes[1])
        assertArrayEquals(hex("08 01"), transport.writes[2])
        assertArrayEquals(hex("02 64 00"), transport.writes[3])
        assertArrayEquals(hex("07"), transport.writes[4])
        protocol.close()
    }

    @Test
    fun `N4092A speed changes are repeatable and use no response writes`() = runBlocking {
        val transport = AcknowledgingTransport()
        val protocol = FtmsProtocol(transport)
        assertTrue(protocol.requestControlWithoutResponseProbe().isSuccess)
        transport.clearWrites()

        assertTrue(protocol.setSpeedWithoutResponse(1.5).isSuccess)
        assertTrue(protocol.setSpeedWithoutResponse(2.0).isSuccess)
        assertTrue(protocol.setSpeedWithoutResponse(1.5).isSuccess)

        assertEquals(3, transport.writes.size)
        assertArrayEquals(hex("02 96 00"), transport.writes[0])
        assertArrayEquals(hex("02 C8 00"), transport.writes[1])
        assertArrayEquals(hex("02 96 00"), transport.writes[2])
        assertTrue(transport.writeWithResponse.none { it })
        protocol.close()
    }

    @Test
    fun `N4092A target timeout locks motion commands but preserves STOP`() = runBlocking {
        val transport = AcknowledgingTransport()
        val protocol = FtmsProtocol(transport, noResponseControlPointTimeoutMs = 25L)
        assertTrue(protocol.requestControlWithoutResponseProbe().isSuccess)
        transport.clearWrites()
        transport.dropResponseForOpcode = FtmsControlOpcode.SET_TARGET_SPEED

        assertTrue(protocol.setSpeedWithoutResponse(1.5).isFailure)
        assertTrue(protocol.controlChannelRecoveryRequired.value)
        assertEquals(1, transport.writes.size)

        transport.dropResponseForOpcode = null
        assertTrue(protocol.setSpeedWithoutResponse(2.0).isFailure)
        assertEquals(1, transport.writes.size)
        assertTrue(protocol.stopWithoutResponse().isSuccess)
        assertArrayEquals(hex("08 01"), transport.writes.last())
        protocol.close()
    }

    @Test
    fun `telemetry cannot claim running before machine status and session change resets state`() = runBlocking {
        val transport = AcknowledgingTransport()
        val protocol = FtmsProtocol(transport)

        transport.emitTelemetry(hex("00 00 64 00"))
        val countdown = withTimeout(1_000) { protocol.observeState().first { it.motionDetected } }
        assertEquals(null, countdown.machineStatusRunState)
        assertTrue(countdown.runState != TreadmillRunState.RUNNING)

        transport.emitStatus(hex("04 00 00"))
        val running = withTimeout(1_000) {
            protocol.observeState().first { it.machineStatusRunState == TreadmillRunState.RUNNING }
        }
        assertEquals(TreadmillRunState.RUNNING, running.runState)

        transport.beginNewSession()
        val reset = withTimeout(1_000) {
            protocol.observeState().first { !it.motionDetected && it.machineStatusRunState == null }
        }
        assertEquals(null, reset.speedKmh)
        protocol.close()
    }

    @Test
    fun `N4092A raw steps are exposed only while the live fingerprint supplier verifies`() = runBlocking {
        var verified = false
        val transport = AcknowledgingTransport()
        val protocol = FtmsProtocol(
            transport = transport,
            isVerifiedN4092aController = { verified },
        )

        transport.emitTelemetry(
            hex("84 24 64 00 11 00 00 01 00 00 00 00 3F 00 32 00 00"),
        )
        val opaque = withTimeout(1_000) {
            protocol.observeState().first { it.speedKmh == 1.0 }
        }
        assertNull(opaque.n4092aRawStepCount)

        verified = true
        transport.emitTelemetry(
            hex("84 24 64 00 12 00 00 01 00 00 00 00 42 00 35 00 00"),
        )
        val decoded = withTimeout(1_000) {
            protocol.observeState().first { it.n4092aRawStepCount == 53 }
        }

        assertEquals(53, decoded.n4092aRawStepCount)
        protocol.close()
    }

    @Test
    fun `control grant is cleared when GATT session changes`() = runBlocking {
        val transport = AcknowledgingTransport()
        val protocol = FtmsProtocol(transport)
        assertTrue(protocol.requestControl().isSuccess)
        assertTrue(protocol.controlGranted.value)

        transport.beginNewSession()
        withTimeout(1_000) { protocol.controlGranted.first { !it } }

        transport.clearWrites()
        assertTrue(protocol.start().isFailure)
        assertTrue(transport.writes.isEmpty())
        protocol.close()
    }

    @Test
    fun `new GATT session interrupts and freezes local session estimates`() = runBlocking {
        var monotonicNowMs = 0L
        val transport = AcknowledgingTransport()
        val protocol = FtmsProtocol(
            transport = transport,
            elapsedRealtimeMs = { monotonicNowMs },
        )

        transport.emitTelemetry(hex("00 00 64 00"))
        transport.emitStatus(hex("04 00 00"))
        withTimeout(1_000) {
            protocol.localSessionStats.first { it.phase == SessionPhase.RUNNING }
        }
        monotonicNowMs = 10_000L
        transport.emitTelemetry(hex("00 00 64 00"))
        val active = withTimeout(1_000) {
            protocol.localSessionStats.first { it.elapsedMillis == 10_000L }
        }

        transport.beginNewSession()
        val interrupted = withTimeout(1_000) {
            protocol.localSessionStats.first { it.phase == SessionPhase.INTERRUPTED }
        }
        monotonicNowMs = 20_000L
        transport.emitTelemetry(hex("00 00 64 00"))
        withTimeout(1_000) { protocol.observeState().first { it.speedKmh == 1.0 } }

        assertEquals(active.elapsedMillis, interrupted.elapsedMillis)
        assertEquals(active.distanceKm, interrupted.distanceKm, 1e-9)
        assertEquals(interrupted, protocol.localSessionStats.value)
        protocol.close()
    }

    @Test
    fun `packets from an old GATT session cannot revive or populate the new session`() = runBlocking {
        var monotonicNowMs = 0L
        val transport = AcknowledgingTransport()
        val protocol = FtmsProtocol(
            transport = transport,
            elapsedRealtimeMs = { monotonicNowMs },
        )

        transport.emitTelemetry(hex("00 00 64 00"))
        transport.emitStatus(hex("04 00 00"))
        withTimeout(1_000) {
            protocol.localSessionStats.first { it.phase == SessionPhase.RUNNING }
        }
        val oldSessionId = transport.gattState.value.sessionId
        transport.beginNewSession()
        withTimeout(1_000) {
            protocol.localSessionStats.first { it.phase == SessionPhase.INTERRUPTED }
        }

        monotonicNowMs = 10_000L
        transport.emitStatus(hex("04 00 00"), sessionId = oldSessionId)
        transport.emitTelemetry(hex("00 00 64 00"), sessionId = oldSessionId)
        transport.emitStatus(hex("02 01 00"))
        val current = withTimeout(1_000) {
            protocol.observeState().first {
                it.machineStatusRunState == TreadmillRunState.STOPPED
            }
        }

        assertEquals(null, current.speedKmh)
        assertEquals(SessionPhase.INTERRUPTED, protocol.localSessionStats.value.phase)
        protocol.close()
    }

    @Test
    fun `packets received after disconnect cannot revive the same GATT session`() = runBlocking {
        var monotonicNowMs = 0L
        val transport = AcknowledgingTransport()
        val protocol = FtmsProtocol(
            transport = transport,
            elapsedRealtimeMs = { monotonicNowMs },
        )

        transport.emitTelemetry(hex("00 00 64 00"))
        transport.emitStatus(hex("04 00 00"))
        withTimeout(1_000) {
            protocol.localSessionStats.first { it.phase == SessionPhase.RUNNING }
        }

        monotonicNowMs = 10_000L
        transport.disconnectCurrentSession()
        val interrupted = withTimeout(1_000) {
            protocol.localSessionStats.first { it.phase == SessionPhase.INTERRUPTED }
        }

        transport.emitStatus(hex("04 00 00"))
        transport.emitTelemetry(hex("00 00 64 00"))
        delay(25L)

        assertEquals(TreadmillState(), protocol.observeState().first())
        assertEquals(interrupted, protocol.localSessionStats.value)
        protocol.close()
    }

    @Test
    fun `N4092A recovery lock clears only with a new GATT session and fresh control`() = runBlocking {
        var rejectTarget = true
        val transport = AcknowledgingTransport { opcode ->
            if (rejectTarget && opcode == FtmsControlOpcode.SET_TARGET_SPEED) {
                FtmsResultCode.OPERATION_FAILED
            } else {
                FtmsResultCode.SUCCESS
            }
        }
        val protocol = FtmsProtocol(transport)
        assertTrue(protocol.requestControlWithoutResponseProbe().isSuccess)
        assertTrue(protocol.setSpeedWithoutResponse(1.5).isFailure)
        assertTrue(protocol.controlChannelRecoveryRequired.value)

        transport.beginNewSession()
        withTimeout(1_000) { protocol.controlChannelRecoveryRequired.first { !it } }
        rejectTarget = false
        assertTrue(protocol.setSpeedWithoutResponse(1.5).isFailure)
        assertTrue(protocol.requestControlWithoutResponseProbe().isSuccess)
        assertTrue(protocol.setSpeedWithoutResponse(1.5).isSuccess)
        protocol.close()
    }

    @Test
    fun `stop latch between speed and start prevents start opcode`() = runBlocking {
        val transport = AcknowledgingTransport()
        val protocol = FtmsProtocol(transport)
        protocol.requestControl()
        var startMayBeActive = false

        val result = protocol.start(
            shouldAbortBeforeStart = { true },
            onStartCommandAboutToSend = { startMayBeActive = true },
        )

        assertTrue(result.isFailure)
        assertTrue(!startMayBeActive)
        assertEquals(2, transport.writes.size)
        assertArrayEquals(hex("02 64 00"), transport.writes.last())
        protocol.close()
    }

    @Test
    fun `stop cancels background inspection before it writes`() = runBlocking {
        val transport = AcknowledgingTransport()
        val protocol = FtmsProtocol(transport)
        protocol.requestControl()

        val result = protocol.stop()

        assertTrue(result.isSuccess)
        assertTrue(transport.priorityRequested)
        assertArrayEquals(hex("08 01"), transport.writes.last())
        protocol.close()
    }

    @Test
    fun `machine status permission lost clears local control grant`() = runBlocking {
        val transport = AcknowledgingTransport()
        val protocol = FtmsProtocol(transport)
        assertTrue(protocol.requestControl().isSuccess)
        assertTrue(protocol.controlGranted.value)

        transport.emitStatus(hex("FF"))
        withTimeout(1_000) { protocol.controlGranted.first { !it } }

        assertTrue(!protocol.controlGranted.value)
        protocol.close()
    }

    private class AcknowledgingTransport(
        private val resultForOpcode: (Int) -> Int = { FtmsResultCode.SUCCESS },
    ) : GattTransport {
        private val packets = MutableSharedFlow<IncomingGattPacket>(extraBufferCapacity = 8)
        override val incomingPackets: SharedFlow<IncomingGattPacket> = packets
        private val mutableGattState = MutableStateFlow(
            GattState(sessionId = 1L, connectionState = GattConnectionState.READY),
        )
        override val gattState: StateFlow<GattState> = mutableGattState
        val writes = mutableListOf<ByteArray>()
        val writeWithResponse = mutableListOf<Boolean>()
        var priorityRequested = false
        var abortReason: String? = null
        var dropResponseForOpcode: Int? = null

        override suspend fun readCharacteristic(serviceUuid: String, characteristicUuid: String) =
            Result.success(byteArrayOf())

        override suspend fun writeCharacteristic(
            serviceUuid: String,
            characteristicUuid: String,
            value: ByteArray,
            withResponse: Boolean,
        ): Result<Unit> {
            writes += value.clone()
            writeWithResponse += withResponse
            val requestOpcode = value[0].toInt() and 0xFF
            if (dropResponseForOpcode != requestOpcode) {
                packets.emit(
                    IncomingGattPacket(
                        sessionId = gattState.value.sessionId,
                        timestampEpochMs = 1L,
                        serviceUuid = serviceUuid,
                        characteristicUuid = characteristicUuid,
                        value = byteArrayOf(
                            FtmsControlOpcode.RESPONSE_CODE.toByte(),
                            value[0],
                            resultForOpcode(requestOpcode).toByte(),
                        ),
                    ),
                )
            }
            return Result.success(Unit)
        }

        override suspend fun enableNotifications(serviceUuid: String, characteristicUuid: String) = Result.success(Unit)

        override fun prioritiseNextOperation() {
            priorityRequested = true
        }

        override fun abortConnection(reason: String) {
            abortReason = reason
        }

        fun clearWrites() {
            writes.clear()
            writeWithResponse.clear()
            priorityRequested = false
        }

        fun beginNewSession() {
            mutableGattState.value = mutableGattState.value.copy(
                sessionId = mutableGattState.value.sessionId + 1,
                connectionState = GattConnectionState.READY,
            )
        }

        fun disconnectCurrentSession() {
            mutableGattState.value = mutableGattState.value.copy(
                connectionState = GattConnectionState.DISCONNECTED,
            )
        }

        suspend fun emitStatus(
            value: ByteArray,
            sessionId: Long = gattState.value.sessionId,
        ) {
            withTimeout(1_000) { packets.subscriptionCount.first { it > 0 } }
            packets.emit(
                IncomingGattPacket(
                    sessionId = sessionId,
                    timestampEpochMs = 2L,
                    serviceUuid = FtmsUuids.SERVICE,
                    characteristicUuid = FtmsUuids.FITNESS_MACHINE_STATUS,
                    value = value,
                ),
            )
        }

        suspend fun emitTelemetry(
            value: ByteArray,
            sessionId: Long = gattState.value.sessionId,
        ) {
            withTimeout(1_000) { packets.subscriptionCount.first { it > 0 } }
            packets.emit(
                IncomingGattPacket(
                    sessionId = sessionId,
                    timestampEpochMs = 3L,
                    serviceUuid = FtmsUuids.SERVICE,
                    characteristicUuid = FtmsUuids.TREADMILL_DATA,
                    value = value,
                ),
            )
        }
    }
}
