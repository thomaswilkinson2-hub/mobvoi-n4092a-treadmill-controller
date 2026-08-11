package uk.co.tomwilkinson.mobvoiinspector.ble

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

class BleLogger(private val maximumEntries: Int = 10_000) {
    private val nextId = AtomicLong(1)
    private val _entries = MutableStateFlow<List<BleLogEntry>>(emptyList())
    val entries: StateFlow<List<BleLogEntry>> = _entries.asStateFlow()

    @Synchronized
    fun log(
        direction: PacketDirection,
        operation: String,
        deviceAddress: String? = null,
        serviceUuid: String? = null,
        characteristicUuid: String? = null,
        descriptorUuid: String? = null,
        bytes: ByteArray? = null,
        parsedValue: String? = null,
        status: Int? = null,
    ) {
        val entry = BleLogEntry(
            id = nextId.getAndIncrement(),
            timestampEpochMs = System.currentTimeMillis(),
            direction = direction,
            operation = operation,
            deviceAddress = deviceAddress,
            serviceUuid = serviceUuid,
            characteristicUuid = characteristicUuid,
            descriptorUuid = descriptorUuid,
            bytesHex = bytes?.toHex(),
            decimalBytes = bytes?.toDecimalBytes(),
            ascii = bytes?.toPrintableAscii(),
            parsedValue = parsedValue,
            status = status,
        )
        val updated = _entries.value + entry
        _entries.value = if (updated.size > maximumEntries) {
            updated.takeLast(maximumEntries)
        } else {
            updated
        }
    }

    fun clear() {
        _entries.value = emptyList()
    }
}
