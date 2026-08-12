package uk.co.tomwilkinson.mobvoiinspector.protocol

import android.bluetooth.BluetoothGattCharacteristic
import uk.co.tomwilkinson.mobvoiinspector.ble.GattState

enum class ProtocolKind {
    FTMS,
    VENDOR_SPECIFIC_CANDIDATE,
    UNKNOWN,
}

data class ProtocolAnalysis(
    val kind: ProtocolKind,
    val summary: String,
    val hasFtmsService: Boolean,
    val hasTreadmillTelemetry: Boolean,
    val hasWritableControlPoint: Boolean,
    val hasWriteWithoutResponseControlPoint: Boolean,
    val hasIndicatingControlPoint: Boolean,
    val hasFitnessMachineStatus: Boolean,
    val featureValueRead: Boolean,
    val supportsTargetSpeed: Boolean?,
    val supportedSpeedRange: SupportedSpeedRange?,
    /** Current Training Status code read/notified by 2AD3; 0x0D is this unit's active Manual mode. */
    val trainingStatusCode: Int?,
    val treadmillTelemetrySubscribed: Boolean,
    val machineStatusSubscribed: Boolean,
    val controlPointSubscribed: Boolean,
    val matchesCapturedN4092aFingerprint: Boolean,
    val vendorSpecificServiceUuids: List<String>,
    val vendorSpecificCharacteristicUuids: List<String>,
) {
    val ftmsControlTransportIdentified: Boolean
        get() = hasFtmsService && hasWritableControlPoint && hasIndicatingControlPoint && hasFitnessMachineStatus

    /**
     * The captured N4092A exposes 2AD9 as Write Without Response + Indicate (0x24),
     * rather than the FTMS-mandated Write + Indicate (0x28). Physical testing proved
     * the FTMS command set through this transport, so this remains an exact-unit gate.
     */
    val capturedN4092aControllerReady: Boolean
        get() = matchesCapturedN4092aFingerprint && hasFtmsService && !hasWritableControlPoint &&
            hasWriteWithoutResponseControlPoint &&
            hasIndicatingControlPoint && hasFitnessMachineStatus && hasTreadmillTelemetry &&
            supportsTargetSpeed == true && supportedSpeedRange != null &&
            treadmillTelemetrySubscribed && machineStatusSubscribed && controlPointSubscribed

    /** The only profile authorised to send motor commands in this public owner-unit build. */
    val productionControllerReady: Boolean
        get() = capturedN4092aControllerReady

    /** Legacy report keys retained so older exported-report tooling remains compatible. */
    val nonConformingRequestControlProbeReady: Boolean
        get() = capturedN4092aControllerReady

    val nonConformingMotorTestReady: Boolean
        get() = capturedN4092aControllerReady

    val speedControlClaimed: Boolean
        get() = ftmsControlTransportIdentified && hasTreadmillTelemetry &&
            supportsTargetSpeed == true && supportedSpeedRange != null

    /** Standards-capability evidence for diagnostics; not an authorisation to send commands. */
    val motorControlReady: Boolean
        get() = speedControlClaimed && treadmillTelemetrySubscribed &&
            machineStatusSubscribed && controlPointSubscribed
}

object ProtocolDetector {
    fun analyse(state: GattState): ProtocolAnalysis {
        val ftmsService = state.services.firstOrNull { it.uuid.equals(FtmsUuids.SERVICE, true) }
        val treadmillData = ftmsService?.characteristics?.firstOrNull {
            it.uuid.equals(FtmsUuids.TREADMILL_DATA, true)
        }
        val controlPoint = ftmsService?.characteristics?.firstOrNull {
            it.uuid.equals(FtmsUuids.CONTROL_POINT, true)
        }
        val fitnessMachineStatus = ftmsService?.characteristics?.firstOrNull {
            it.uuid.equals(FtmsUuids.FITNESS_MACHINE_STATUS, true)
        }
        val featureCharacteristic = ftmsService?.characteristics?.firstOrNull {
            it.uuid.equals(FtmsUuids.FITNESS_MACHINE_FEATURE, true)
        }
        val featureBytes = featureCharacteristic?.valueHex?.hexToBytesOrNull()
        val features = featureBytes?.let { runCatching { FtmsParser.parseFitnessMachineFeatures(it) }.getOrNull() }
        val speedRangeBytes = ftmsService?.characteristics?.firstOrNull {
            it.uuid.equals(FtmsUuids.SUPPORTED_SPEED_RANGE, true)
        }?.valueHex?.hexToBytesOrNull()
        val speedRange = speedRangeBytes
            ?.let { runCatching { FtmsParser.parseSupportedSpeedRange(it) }.getOrNull() }
            ?.takeIf { it.minimumKmh > 0.0 && it.maximumKmh >= it.minimumKmh && it.incrementKmh > 0.0 }
        val trainingStatusCode = ftmsService?.characteristics?.firstOrNull {
            it.uuid.equals(FtmsUuids.TRAINING_STATUS, true)
        }?.valueHex?.hexToBytesOrNull()?.getOrNull(1)?.toInt()?.and(0xFF)
        val vendorServices = state.services.map { it.uuid }.filterNot(::isBluetoothSigUuid)
        val vendorCharacteristics = state.services
            .flatMap { it.characteristics }
            .map { it.uuid }
            .filterNot(::isBluetoothSigUuid)
            .distinct()
        val hasFtms = ftmsService != null
        val hasWrite = ((controlPoint?.properties ?: 0) and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0
        val hasWriteWithoutResponse = ((controlPoint?.properties ?: 0) and
            BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
        val hasIndicate = ((controlPoint?.properties ?: 0) and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
        val hasTelemetry = ((treadmillData?.properties ?: 0) and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0
        val hasStatus = ((fitnessMachineStatus?.properties ?: 0) and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0
        val capturedFtmsCharacteristics = mapOf(
            FtmsUuids.FITNESS_MACHINE_FEATURE to BluetoothGattCharacteristic.PROPERTY_READ,
            FtmsUuids.TREADMILL_DATA to BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            "00002ad3-0000-1000-8000-00805f9b34fb" to
                (BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY),
            FtmsUuids.SUPPORTED_SPEED_RANGE to BluetoothGattCharacteristic.PROPERTY_READ,
            "00002ad5-0000-1000-8000-00805f9b34fb" to BluetoothGattCharacteristic.PROPERTY_READ,
            "00002ad6-0000-1000-8000-00805f9b34fb" to BluetoothGattCharacteristic.PROPERTY_READ,
            "00002ad7-0000-1000-8000-00805f9b34fb" to BluetoothGattCharacteristic.PROPERTY_READ,
            "00002ad8-0000-1000-8000-00805f9b34fb" to BluetoothGattCharacteristic.PROPERTY_READ,
            FtmsUuids.CONTROL_POINT to
                (BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE or
                    BluetoothGattCharacteristic.PROPERTY_INDICATE),
            FtmsUuids.FITNESS_MACHINE_STATUS to BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            "a580d216-7087-5e6c-36b3-77c02f551c85" to
                (BluetoothGattCharacteristic.PROPERTY_READ or
                    BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE),
            "c4208999-8d92-bee1-4456-2068528eccf6" to BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            "62b817cb-47db-c59e-b675-1a66e37a5196" to BluetoothGattCharacteristic.PROPERTY_READ,
        )
        val capturedFtmsLayoutMatches = ftmsService?.characteristics?.let { characteristics ->
            characteristics.size == capturedFtmsCharacteristics.size &&
                capturedFtmsCharacteristics.all { (uuid, properties) ->
                    characteristics.any {
                        it.uuid.equals(uuid, ignoreCase = true) && it.properties == properties
                    }
                }
        } == true
        val deviceInformation = state.services.firstOrNull {
            it.uuid.equals("0000180a-0000-1000-8000-00805f9b34fb", ignoreCase = true)
        }
        fun valueOf(serviceUuid: String, characteristicUuid: String): ByteArray? =
            state.services.firstOrNull { it.uuid.equals(serviceUuid, ignoreCase = true) }
                ?.characteristics
                ?.firstOrNull { it.uuid.equals(characteristicUuid, ignoreCase = true) }
                ?.valueHex
                ?.hexToBytesOrNull()
        val capturedRevisionsMatch = mapOf(
            "00002a27-0000-1000-8000-00805f9b34fb" to "31 2E 30 2E 31", // HW 1.0.1
            "00002a26-0000-1000-8000-00805f9b34fb" to "32 2E 36 2E 34", // FW 2.6.4
            "00002a28-0000-1000-8000-00805f9b34fb" to "31 2E 30 2E 34", // SW 1.0.4
        ).all { (uuid, expected) ->
            deviceInformation?.characteristics?.firstOrNull { it.uuid.equals(uuid, ignoreCase = true) }
                ?.valueHex?.hexToBytesOrNull()?.contentEquals(expected.hexToBytesOrNull()!!) == true
        }
        val capturedAddressEchoPrefix = byteArrayOf(
            0x4D, 0x38, 0x02, 0x5A, 0x53, 0x0E,
        )
        val capturedAddressEcho =
            valueOf(FtmsUuids.SERVICE, "62b817cb-47db-c59e-b675-1a66e37a5196")
        // This characteristic is 12 bytes. Captures prove the first six bytes are the
        // treadmill address in reverse order; the final six are session-dependent and were
        // observed changing from ASCII zeroes while the same unit was running.
        val capturedAddressEchoMatches = capturedAddressEcho?.size == 12 &&
            capturedAddressEcho.copyOfRange(0, capturedAddressEchoPrefix.size)
                .contentEquals(capturedAddressEchoPrefix)
        val matchesCapturedN4092a =
            state.deviceAddress?.equals("0E:53:5A:02:38:4D", ignoreCase = true) == true &&
            state.deviceName?.trim()?.equals("Mobvoi WTM", ignoreCase = true) == true &&
            capturedFtmsLayoutMatches &&
            capturedRevisionsMatch &&
            valueOf(FtmsUuids.SERVICE, "a580d216-7087-5e6c-36b3-77c02f551c85")
                ?.contentEquals(byteArrayOf(0x00)) == true &&
            capturedAddressEchoMatches &&
            featureBytes?.contentEquals(byteArrayOf(0x44, 0x12, 0, 0, 1, 0, 0, 0)) == true &&
            speedRange?.let {
                it.minimumKmh == 1.0 && it.maximumKmh == 6.0 && it.incrementKmh == 0.5
            } == true

        val kind = when {
            hasFtms -> ProtocolKind.FTMS
            vendorServices.isNotEmpty() -> ProtocolKind.VENDOR_SPECIFIC_CANDIDATE
            else -> ProtocolKind.UNKNOWN
        }
        val summary = when {
            hasFtms && hasWrite && hasIndicate && hasStatus && hasTelemetry &&
                features?.supportsTargetSpeed == true && speedRange != null ->
                "Standard FTMS motor capabilities were detected for diagnostics, but this release controls only the exact captured N4092A. Motor commands remain locked."
            hasFtms && hasWrite && hasIndicate && !hasStatus ->
                "An FTMS Control Point was found, but the required notifying Fitness Machine Status characteristic is missing. Controls remain locked."
            hasFtms && hasWrite && hasIndicate && !hasTelemetry ->
                "An FTMS Control Point was found, but Treadmill Data notifications do not identify this device as a treadmill. Controls remain locked."
            hasFtms && hasWrite && hasIndicate && features?.supportsTargetSpeed == true ->
                "Standard FTMS claims target-speed control, but Supported Speed Range has not been read successfully. Controls remain locked."
            hasFtms && hasWrite && hasIndicate ->
                "Standard FTMS and a Control Point were found; target-speed support is not yet confirmed by the feature value."
            hasFtms && hasWriteWithoutResponse && hasIndicate && hasStatus && hasTelemetry &&
                features?.supportsTargetSpeed == true && speedRange != null ->
                if (matchesCapturedN4092a) {
                    "Verified N4092A controller detected. This exact unit and firmware uses Write Without Response for its FTMS Control Point; Request Control, Start, speed changes, and STOP are enabled through the captured transport."
                } else {
                    "A Mobvoi-style nonconforming FTMS transport was found, but it does not exactly match the captured address, firmware, values, and GATT layout. All motor commands remain locked."
                }
            hasFtms && hasWriteWithoutResponse && hasIndicate ->
                "A nonconforming FTMS Control Point with Write Without Response and Indicate was found. Motor commands remain locked."
            hasFtms -> "Standard FTMS telemetry was found, but a compliant writable/indicating Control Point was not confirmed."
            vendorServices.isNotEmpty() -> "No FTMS service was found. Vendor-specific services require captured traffic analysis; no packets will be guessed."
            else -> "No FTMS or clearly vendor-specific service has been identified yet."
        }

        return ProtocolAnalysis(
            kind = kind,
            summary = summary,
            hasFtmsService = hasFtms,
            hasTreadmillTelemetry = hasTelemetry,
            hasWritableControlPoint = hasWrite,
            hasWriteWithoutResponseControlPoint = hasWriteWithoutResponse,
            hasIndicatingControlPoint = hasIndicate,
            hasFitnessMachineStatus = hasStatus,
            featureValueRead = featureBytes != null,
            supportsTargetSpeed = features?.supportsTargetSpeed,
            supportedSpeedRange = speedRange,
            trainingStatusCode = trainingStatusCode,
            treadmillTelemetrySubscribed = treadmillData?.notificationEnabled == true,
            machineStatusSubscribed = fitnessMachineStatus?.notificationEnabled == true,
            controlPointSubscribed = controlPoint?.notificationEnabled == true,
            matchesCapturedN4092aFingerprint = matchesCapturedN4092a,
            vendorSpecificServiceUuids = vendorServices,
            vendorSpecificCharacteristicUuids = vendorCharacteristics,
        )
    }

    private fun isBluetoothSigUuid(uuid: String): Boolean =
        uuid.lowercase().matches(Regex("0000[0-9a-f]{4}-0000-1000-8000-00805f9b34fb"))
}

private fun String.hexToBytesOrNull(): ByteArray? {
    val compact = replace(" ", "")
    if (compact.length % 2 != 0 || compact.any { !it.isDigit() && it.lowercaseChar() !in 'a'..'f' }) return null
    return runCatching {
        ByteArray(compact.length / 2) { index ->
            compact.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    }.getOrNull()
}
