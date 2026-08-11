package uk.co.tomwilkinson.mobvoiinspector.ble

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

data class IncomingGattPacket(
    val sessionId: Long,
    val timestampEpochMs: Long,
    val serviceUuid: String,
    val characteristicUuid: String,
    val value: ByteArray,
)

interface GattTransport {
    val gattState: StateFlow<GattState>
    val incomingPackets: SharedFlow<IncomingGattPacket>

    suspend fun readCharacteristic(serviceUuid: String, characteristicUuid: String): Result<ByteArray>
    suspend fun writeCharacteristic(
        serviceUuid: String,
        characteristicUuid: String,
        value: ByteArray,
        withResponse: Boolean = true,
    ): Result<Unit>

    suspend fun enableNotifications(serviceUuid: String, characteristicUuid: String): Result<Unit>

    /** Cancels non-essential inspection work so a safety-related command is next after any in-flight GATT operation. */
    fun prioritiseNextOperation()

    /** Ends a bearer that can no longer be trusted after a protocol/ATT timeout. */
    fun abortConnection(reason: String)
}
