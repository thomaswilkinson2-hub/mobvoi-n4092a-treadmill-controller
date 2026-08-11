package uk.co.tomwilkinson.mobvoiinspector.ble

import android.bluetooth.BluetoothGattCharacteristic
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class AdvertisementSnapshot(
    val address: String,
    val name: String?,
    val rssi: Int,
    val connectable: Boolean,
    val serviceUuids: List<String>,
    val manufacturerData: Map<Int, String>,
    val serviceData: Map<String, String>,
    val rawBytesHex: String?,
    val firstSeenEpochMs: Long,
    val lastSeenEpochMs: Long,
    val sightings: Int,
) {
    val isLikelyTreadmill: Boolean
        get() {
            val identity = "${name.orEmpty()} $address".lowercase(Locale.ROOT)
            return listOf("mobvoi", "treadmill", "walking", "n4092", "yq-n4092")
                .any(identity::contains) || serviceUuids.any { it.equals(FTMS_SERVICE_UUID, true) }
        }
}

data class ScanState(
    val isScanning: Boolean = false,
    val devices: List<AdvertisementSnapshot> = emptyList(),
    val error: String? = null,
)

data class AdvertisementObservation(
    val address: String,
    val name: String?,
    val rssi: Int,
    val connectable: Boolean,
    val serviceUuids: List<String>,
    val manufacturerData: Map<Int, String>,
    val serviceData: Map<String, String>,
    val rawBytesHex: String?,
    val firstSeenEpochMs: Long,
    val lastSeenEpochMs: Long,
    val count: Int,
)

enum class GattConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    DISCOVERING,
    READY,
    DISCONNECTING,
    ERROR,
}

data class DescriptorSnapshot(
    val uuid: String,
    val valueHex: String? = null,
)

data class CharacteristicSnapshot(
    val serviceUuid: String,
    val uuid: String,
    val properties: Int,
    val descriptors: List<DescriptorSnapshot>,
    val valueHex: String? = null,
    val parsedValue: String? = null,
    val notificationEnabled: Boolean = false,
    val lastError: String? = null,
) {
    val propertyLabels: List<String>
        get() = buildList {
            if (properties and BluetoothGattCharacteristic.PROPERTY_READ != 0) add("READ")
            if (properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) add("WRITE")
            if (properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) add("WRITE WITHOUT RESPONSE")
            if (properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) add("NOTIFY")
            if (properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0) add("INDICATE")
            if (properties and BluetoothGattCharacteristic.PROPERTY_SIGNED_WRITE != 0) add("SIGNED WRITE")
            if (properties and BluetoothGattCharacteristic.PROPERTY_BROADCAST != 0) add("BROADCAST")
        }
}

data class ServiceSnapshot(
    val uuid: String,
    val type: Int,
    val characteristics: List<CharacteristicSnapshot>,
)

data class GattState(
    val sessionId: Long = 0,
    val connectionState: GattConnectionState = GattConnectionState.DISCONNECTED,
    val deviceAddress: String? = null,
    val deviceName: String? = null,
    val mtu: Int = 23,
    val services: List<ServiceSnapshot> = emptyList(),
    val inspectionComplete: Boolean = false,
    val statusMessage: String = "Not connected",
) {
    val isConnected: Boolean
        get() = connectionState in setOf(
            GattConnectionState.CONNECTED,
            GattConnectionState.DISCOVERING,
            GattConnectionState.READY,
        )
}

enum class PacketDirection { TX, RX, LOCAL }

data class BleLogEntry(
    val id: Long,
    val timestampEpochMs: Long,
    val direction: PacketDirection,
    val operation: String,
    val deviceAddress: String? = null,
    val serviceUuid: String? = null,
    val characteristicUuid: String? = null,
    val descriptorUuid: String? = null,
    val bytesHex: String? = null,
    val decimalBytes: String? = null,
    val ascii: String? = null,
    val parsedValue: String? = null,
    val status: Int? = null,
) {
    val formattedTime: String
        get() = LOG_TIME_FORMATTER.format(Instant.ofEpochMilli(timestampEpochMs))
}

fun ByteArray.toHex(): String = joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }

fun ByteArray.toDecimalBytes(): String = joinToString(" ") { (it.toInt() and 0xFF).toString() }

fun ByteArray.toPrintableAscii(): String = buildString {
    for (byte in this@toPrintableAscii) {
        val value = byte.toInt() and 0xFF
        append(if (value in 32..126) value.toChar() else '.')
    }
}

const val FTMS_SERVICE_UUID = "00001826-0000-1000-8000-00805f9b34fb"

private val LOG_TIME_FORMATTER = DateTimeFormatter
    .ofPattern("HH:mm:ss.SSS")
    .withZone(ZoneId.systemDefault())
