package uk.co.tomwilkinson.mobvoiinspector.protocol

import android.bluetooth.BluetoothGattCharacteristic
import uk.co.tomwilkinson.mobvoiinspector.ble.CharacteristicSnapshot
import uk.co.tomwilkinson.mobvoiinspector.ble.GattState
import uk.co.tomwilkinson.mobvoiinspector.ble.ServiceSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolDetectorTest {
    @Test
    fun `complete standard evidence unlocks claimed FTMS speed control`() {
        val analysis = ProtocolDetector.analyse(ftmsGatt(includeSpeedRangeValue = true))

        assertEquals(ProtocolKind.FTMS, analysis.kind)
        assertTrue(analysis.hasTreadmillTelemetry)
        assertTrue(analysis.ftmsControlTransportIdentified)
        assertTrue(analysis.supportsTargetSpeed == true)
        assertTrue(analysis.speedControlClaimed)
        assertFalse(analysis.motorControlReady)
        assertEquals(0.5, analysis.supportedSpeedRange!!.incrementKmh, 0.0001)
    }

    @Test
    fun `motor control readiness requires all three active subscriptions`() {
        val original = ftmsGatt(includeSpeedRangeValue = true)
        val subscribed = original.copy(
            services = original.services.map { service ->
                service.copy(
                    characteristics = service.characteristics.map { characteristic ->
                        if (characteristic.uuid in setOf(
                                FtmsUuids.TREADMILL_DATA,
                                FtmsUuids.FITNESS_MACHINE_STATUS,
                                FtmsUuids.CONTROL_POINT,
                            )
                        ) characteristic.copy(notificationEnabled = true) else characteristic
                    },
                )
            },
        )

        val analysis = ProtocolDetector.analyse(subscribed)
        assertTrue(analysis.motorControlReady)
        assertFalse(analysis.productionControllerReady)
    }

    @Test
    fun `target feature without readable speed range stays locked`() {
        val analysis = ProtocolDetector.analyse(ftmsGatt(includeSpeedRangeValue = false))

        assertTrue(analysis.ftmsControlTransportIdentified)
        assertTrue(analysis.supportsTargetSpeed == true)
        assertFalse(analysis.speedControlClaimed)
    }

    @Test
    fun `FTMS service alone does not imply controls`() {
        val state = GattState(
            services = listOf(ServiceSnapshot(FtmsUuids.SERVICE, 0, emptyList())),
        )
        val analysis = ProtocolDetector.analyse(state)

        assertTrue(analysis.hasFtmsService)
        assertFalse(analysis.ftmsControlTransportIdentified)
        assertFalse(analysis.speedControlClaimed)
    }

    @Test
    fun `captured N4092A transport unlocks the verified controller profile`() {
        val state = capturedN4092aGatt()

        val analysis = ProtocolDetector.analyse(state)

        assertFalse(analysis.hasWritableControlPoint)
        assertTrue(analysis.hasWriteWithoutResponseControlPoint)
        assertFalse(analysis.ftmsControlTransportIdentified)
        assertFalse(analysis.speedControlClaimed)
        assertTrue(analysis.matchesCapturedN4092aFingerprint)
        assertTrue(analysis.nonConformingRequestControlProbeReady)
        assertTrue(analysis.nonConformingMotorTestReady)
        assertTrue(analysis.capturedN4092aControllerReady)
        assertTrue(analysis.productionControllerReady)
        assertFalse(analysis.motorControlReady)
        assertEquals(0x01, analysis.trainingStatusCode)
        assertEquals(3, analysis.vendorSpecificCharacteristicUuids.size)
    }

    @Test
    fun `captured firmware on another address cannot unlock motor test`() {
        val captured = capturedN4092aGatt()

        val analysis = ProtocolDetector.analyse(captured.copy(deviceAddress = "AA:BB:CC:DD:EE:FF"))

        assertFalse(analysis.matchesCapturedN4092aFingerprint)
        assertFalse(analysis.nonConformingMotorTestReady)
    }

    @Test
    fun `captured unit accepts the observed dynamic address-echo suffix`() {
        val state = capturedN4092aGatt().withCharacteristicValue(
            "62b817cb-47db-c59e-b675-1a66e37a5196",
            "4D 38 02 5A 53 0E 9D 2A D3 04 0F D4",
        )

        val analysis = ProtocolDetector.analyse(state)

        assertTrue(analysis.matchesCapturedN4092aFingerprint)
        assertTrue(analysis.productionControllerReady)
    }

    @Test
    fun `wrong address-echo prefix or length remains control locked`() {
        for (value in listOf(
            "4D 38 02 5A 53 0F 9D 2A D3 04 0F D4",
            "4D 38 02 5A 53 0E",
            "4D 38 02 5A 53 0E 9D 2A D3 04 0F D4 00",
        )) {
            val analysis = ProtocolDetector.analyse(
                capturedN4092aGatt().withCharacteristicValue(
                    "62b817cb-47db-c59e-b675-1a66e37a5196",
                    value,
                ),
            )

            assertFalse(value, analysis.matchesCapturedN4092aFingerprint)
            assertFalse(value, analysis.productionControllerReady)
        }
    }

    @Test
    fun `write without response on another FTMS device does not unlock compatibility test`() {
        val original = ftmsGatt(includeSpeedRangeValue = true)
        val state = original.copy(
            deviceName = "Another FTMS treadmill",
            services = original.services.map { service ->
                service.copy(
                    characteristics = service.characteristics.map { characteristic ->
                        when (characteristic.uuid) {
                            FtmsUuids.CONTROL_POINT -> characteristic.copy(
                                properties = BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE or
                                    BluetoothGattCharacteristic.PROPERTY_INDICATE,
                                notificationEnabled = true,
                            )
                            FtmsUuids.TREADMILL_DATA,
                            FtmsUuids.FITNESS_MACHINE_STATUS,
                            -> characteristic.copy(notificationEnabled = true)
                            else -> characteristic
                        }
                    },
                )
            },
        )

        val analysis = ProtocolDetector.analyse(state)

        assertTrue(analysis.hasWriteWithoutResponseControlPoint)
        assertFalse(analysis.matchesCapturedN4092aFingerprint)
        assertFalse(analysis.nonConformingRequestControlProbeReady)
        assertFalse(analysis.nonConformingMotorTestReady)
    }

    @Test
    fun `missing mandatory machine status keeps control locked`() {
        val original = ftmsGatt(includeSpeedRangeValue = true)
        val state = original.copy(
            services = original.services.map { service ->
                service.copy(
                    characteristics = service.characteristics.filterNot {
                        it.uuid == FtmsUuids.FITNESS_MACHINE_STATUS
                    },
                )
            },
        )

        val analysis = ProtocolDetector.analyse(state)

        assertFalse(analysis.hasFitnessMachineStatus)
        assertFalse(analysis.ftmsControlTransportIdentified)
        assertFalse(analysis.speedControlClaimed)
    }

    @Test
    fun `non treadmill FTMS device stays locked`() {
        val original = ftmsGatt(includeSpeedRangeValue = true)
        val state = original.copy(
            services = original.services.map { service ->
                service.copy(
                    characteristics = service.characteristics.filterNot {
                        it.uuid == FtmsUuids.TREADMILL_DATA
                    },
                )
            },
        )

        val analysis = ProtocolDetector.analyse(state)

        assertFalse(analysis.hasTreadmillTelemetry)
        assertFalse(analysis.speedControlClaimed)
    }

    @Test
    fun `unknown 128 bit service is flagged without guessing protocol`() {
        val vendorUuid = "a580d216-7087-5e6c-36b3-77c02f551c85"
        val analysis = ProtocolDetector.analyse(
            GattState(services = listOf(ServiceSnapshot(vendorUuid, 0, emptyList()))),
        )

        assertEquals(ProtocolKind.VENDOR_SPECIFIC_CANDIDATE, analysis.kind)
        assertEquals(listOf(vendorUuid), analysis.vendorSpecificServiceUuids)
        assertFalse(analysis.speedControlClaimed)
    }

    private fun capturedN4092aGatt(): GattState {
        val original = ftmsGatt(includeSpeedRangeValue = true)
        return original.copy(
            deviceAddress = "0E:53:5A:02:38:4D",
            deviceName = "Mobvoi WTM",
            services = original.services.map { service ->
                service.copy(
                    characteristics = service.characteristics.map { characteristic ->
                        when (characteristic.uuid) {
                            FtmsUuids.FITNESS_MACHINE_FEATURE -> characteristic.copy(
                                valueHex = "44 12 00 00 01 00 00 00",
                            )
                            FtmsUuids.CONTROL_POINT -> characteristic.copy(
                                properties = BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE or
                                    BluetoothGattCharacteristic.PROPERTY_INDICATE,
                                notificationEnabled = true,
                            )
                            FtmsUuids.TREADMILL_DATA,
                            FtmsUuids.FITNESS_MACHINE_STATUS,
                            -> characteristic.copy(notificationEnabled = true)
                            else -> characteristic
                        }
                    } + listOf(
                        characteristic(
                            "00002ad3-0000-1000-8000-00805f9b34fb",
                            BluetoothGattCharacteristic.PROPERTY_READ or
                                BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                            "00 01",
                        ),
                        characteristic(
                            "00002ad5-0000-1000-8000-00805f9b34fb",
                            BluetoothGattCharacteristic.PROPERTY_READ,
                            "00 00 00 00 00 00",
                        ),
                        characteristic(
                            "00002ad6-0000-1000-8000-00805f9b34fb",
                            BluetoothGattCharacteristic.PROPERTY_READ,
                            "00 00",
                        ),
                        characteristic(
                            "00002ad7-0000-1000-8000-00805f9b34fb",
                            BluetoothGattCharacteristic.PROPERTY_READ,
                            "32 C8 01",
                        ),
                        characteristic(
                            "00002ad8-0000-1000-8000-00805f9b34fb",
                            BluetoothGattCharacteristic.PROPERTY_READ,
                            "00 00",
                        ),
                        characteristic(
                            "a580d216-7087-5e6c-36b3-77c02f551c85",
                            BluetoothGattCharacteristic.PROPERTY_READ or
                                BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                            "00",
                        ),
                        characteristic(
                            "c4208999-8d92-bee1-4456-2068528eccf6",
                            BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                        ),
                        characteristic(
                            "62b817cb-47db-c59e-b675-1a66e37a5196",
                            BluetoothGattCharacteristic.PROPERTY_READ,
                            "4D 38 02 5A 53 0E 30 30 30 30 30 30",
                        ),
                    ),
                )
            } + ServiceSnapshot(
                uuid = "0000180a-0000-1000-8000-00805f9b34fb",
                type = 0,
                characteristics = listOf(
                    characteristic(
                        "00002a27-0000-1000-8000-00805f9b34fb",
                        BluetoothGattCharacteristic.PROPERTY_READ,
                        "31 2E 30 2E 31",
                        "0000180a-0000-1000-8000-00805f9b34fb",
                    ),
                    characteristic(
                        "00002a26-0000-1000-8000-00805f9b34fb",
                        BluetoothGattCharacteristic.PROPERTY_READ,
                        "32 2E 36 2E 34",
                        "0000180a-0000-1000-8000-00805f9b34fb",
                    ),
                    characteristic(
                        "00002a28-0000-1000-8000-00805f9b34fb",
                        BluetoothGattCharacteristic.PROPERTY_READ,
                        "31 2E 30 2E 34",
                        "0000180a-0000-1000-8000-00805f9b34fb",
                    ),
                ),
            ),
        )
    }

    private fun ftmsGatt(includeSpeedRangeValue: Boolean): GattState = GattState(
        services = listOf(
            ServiceSnapshot(
                uuid = FtmsUuids.SERVICE,
                type = 0,
                characteristics = listOf(
                    characteristic(
                        FtmsUuids.FITNESS_MACHINE_FEATURE,
                        BluetoothGattCharacteristic.PROPERTY_READ,
                        "24 16 00 00 01 00 00 00",
                    ),
                    characteristic(
                        FtmsUuids.SUPPORTED_SPEED_RANGE,
                        BluetoothGattCharacteristic.PROPERTY_READ,
                        if (includeSpeedRangeValue) "64 00 58 02 32 00" else null,
                    ),
                    characteristic(
                        FtmsUuids.TREADMILL_DATA,
                        BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                    ),
                    characteristic(
                        FtmsUuids.CONTROL_POINT,
                        BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_INDICATE,
                    ),
                    characteristic(
                        FtmsUuids.FITNESS_MACHINE_STATUS,
                        BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                    ),
                ),
            ),
        ),
    )

    private fun characteristic(
        uuid: String,
        properties: Int,
        value: String? = null,
        serviceUuid: String = FtmsUuids.SERVICE,
    ) = CharacteristicSnapshot(
        serviceUuid = serviceUuid,
        uuid = uuid,
        properties = properties,
        descriptors = emptyList(),
        valueHex = value,
    )

    private fun GattState.withCharacteristicValue(uuid: String, valueHex: String): GattState = copy(
        services = services.map { service ->
            service.copy(
                characteristics = service.characteristics.map { characteristic ->
                    if (characteristic.uuid.equals(uuid, ignoreCase = true)) {
                        characteristic.copy(valueHex = valueHex)
                    } else {
                        characteristic
                    }
                },
            )
        },
    )
}
