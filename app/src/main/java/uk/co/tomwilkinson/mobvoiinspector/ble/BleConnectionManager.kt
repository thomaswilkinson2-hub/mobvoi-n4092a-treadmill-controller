@file:Suppress("DEPRECATION")

package uk.co.tomwilkinson.mobvoiinspector.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import uk.co.tomwilkinson.mobvoiinspector.protocol.KnownGattParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import java.util.UUID

class BleConnectionManager(
    private val context: Context,
    private val logger: BleLogger,
) : GattTransport {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val operationMutex = Mutex()
    private val callbackHandler = Handler(Looper.getMainLooper())
    private var nextSessionId = 1L
    private var bluetoothGatt: BluetoothGatt? = null
    private var inspectionJob: Job? = null
    private var connectionTimeoutJob: Job? = null
    private var pending: PendingOperation? = null

    private val _gattState = MutableStateFlow(GattState())
    override val gattState: StateFlow<GattState> = _gattState.asStateFlow()

    private val _incomingPackets = MutableSharedFlow<IncomingGattPacket>(
        extraBufferCapacity = 128,
    )
    override val incomingPackets: SharedFlow<IncomingGattPacket> = _incomingPackets.asSharedFlow()

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            logger.log(
                direction = PacketDirection.RX,
                operation = "CONNECTION_STATE",
                deviceAddress = safeAddress(gatt.device),
                parsedValue = "newState=$newState",
                status = status,
            )
            if (gatt !== bluetoothGatt) {
                logger.log(
                    PacketDirection.LOCAL,
                    "STALE_GATT_CALLBACK_IGNORED",
                    safeAddress(gatt.device),
                    parsedValue = "connection state=$newState status=$status",
                )
                if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    try {
                        gatt.close()
                    } catch (_: SecurityException) {
                        // Permission can be revoked while a stale connection is closing.
                    }
                }
                return
            }
            connectionTimeoutJob?.cancel()
            connectionTimeoutJob = null
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        abortConnection("Connected state arrived with GATT status $status")
                        return
                    }
                    _gattState.value = _gattState.value.copy(
                        connectionState = GattConnectionState.CONNECTED,
                        statusMessage = "Connected; discovering GATT services…",
                    )
                    scope.launch { discoverAndInspect() }
                }

                BluetoothProfile.STATE_DISCONNECTED -> {
                    inspectionJob?.cancel()
                    completePendingWithFailure("Disconnected (GATT status $status)")
                    _gattState.value = _gattState.value.copy(
                        connectionState = if (status == BluetoothGatt.GATT_SUCCESS) {
                            GattConnectionState.DISCONNECTED
                        } else {
                            GattConnectionState.ERROR
                        },
                        statusMessage = if (status == BluetoothGatt.GATT_SUCCESS) {
                            "Disconnected"
                        } else {
                            "Connection ended with GATT status $status"
                        },
                    )
                    try {
                        gatt.close()
                    } catch (_: SecurityException) {
                        // Permission can be revoked while a connection is active.
                    }
                    if (bluetoothGatt === gatt) bluetoothGatt = null
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (gatt !== bluetoothGatt) return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                _gattState.value = _gattState.value.copy(
                    services = snapshotServices(gatt.services),
                    inspectionComplete = false,
                )
            }
            logger.log(
                PacketDirection.RX,
                "SERVICES_DISCOVERED",
                deviceAddress = safeAddress(gatt.device),
                parsedValue = "${gatt.services.size} services",
                status = status,
            )
            completePending(gatt, PendingKind.DISCOVER_SERVICES, null, status, byteArrayOf())
        }

        @Deprecated("Android 13 supplies the value directly")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            handleCharacteristicRead(gatt, characteristic, characteristic.value?.clone() ?: byteArrayOf(), status)
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) {
            handleCharacteristicRead(gatt, characteristic, value.clone(), status)
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            if (gatt !== bluetoothGatt) return
            logger.log(
                PacketDirection.RX,
                "WRITE_ACKNOWLEDGEMENT",
                safeAddress(gatt.device),
                characteristic.service.uuid.toString(),
                characteristic.uuid.toString(),
                status = status,
            )
            completePending(gatt, PendingKind.WRITE_CHARACTERISTIC, characteristic.uuid, status, byteArrayOf())
        }

        @Deprecated("Android 13 supplies the value directly")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            handleCharacteristicChanged(gatt, characteristic, characteristic.value?.clone() ?: byteArrayOf())
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            handleCharacteristicChanged(gatt, characteristic, value.clone())
        }

        @Deprecated("Android 13 supplies the value directly")
        override fun onDescriptorRead(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
        ) {
            handleDescriptorRead(gatt, descriptor, descriptor.value?.clone() ?: byteArrayOf(), status)
        }

        override fun onDescriptorRead(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
            value: ByteArray,
        ) {
            handleDescriptorRead(gatt, descriptor, value.clone(), status)
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
        ) {
            if (gatt !== bluetoothGatt) return
            val characteristic = descriptor.characteristic
            logger.log(
                PacketDirection.RX,
                "DESCRIPTOR_WRITE_ACKNOWLEDGEMENT",
                safeAddress(gatt.device),
                characteristic.service.uuid.toString(),
                characteristic.uuid.toString(),
                descriptor.uuid.toString(),
                status = status,
            )
            completePending(gatt, PendingKind.WRITE_DESCRIPTOR, descriptor.uuid, status, byteArrayOf())
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (gatt !== bluetoothGatt) return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                _gattState.value = _gattState.value.copy(mtu = mtu)
            }
            logger.log(
                PacketDirection.RX,
                "MTU_CHANGED",
                safeAddress(gatt.device),
                parsedValue = "MTU=$mtu",
                status = status,
            )
        }
    }

    @SuppressLint("MissingPermission")
    fun connect(device: BluetoothDevice, advertisedName: String?) {
        disconnect()
        val address = safeAddress(device)
        _gattState.value = GattState(
            sessionId = nextSessionId++,
            connectionState = GattConnectionState.CONNECTING,
            deviceAddress = address,
            deviceName = advertisedName,
            statusMessage = "Connecting…",
        )
        logger.log(
            PacketDirection.LOCAL,
            "CONNECT_REQUESTED",
            deviceAddress = address,
            parsedValue = advertisedName,
        )
        try {
            val createdGatt = device.connectGatt(
                context,
                false,
                callback,
                BluetoothDevice.TRANSPORT_LE,
                BluetoothDevice.PHY_LE_1M_MASK,
                callbackHandler,
            )
            bluetoothGatt = createdGatt
            if (createdGatt == null) {
                _gattState.value = _gattState.value.copy(
                    connectionState = GattConnectionState.ERROR,
                    statusMessage = "Android could not create a GATT connection.",
                )
            } else {
                connectionTimeoutJob = scope.launch {
                    delay(CONNECTION_TIMEOUT_MS)
                    if (bluetoothGatt === createdGatt &&
                        _gattState.value.connectionState == GattConnectionState.CONNECTING
                    ) {
                        completePendingWithFailure("Connection timed out.")
                        try {
                            createdGatt.disconnect()
                            createdGatt.close()
                        } catch (_: SecurityException) {
                            // Permission may have been revoked during the connection attempt.
                        }
                        if (bluetoothGatt === createdGatt) bluetoothGatt = null
                        _gattState.value = _gattState.value.copy(
                            connectionState = GattConnectionState.ERROR,
                            statusMessage = "Connection timed out after 20 seconds. Return to Scan and try again.",
                        )
                    }
                }
            }
        } catch (error: SecurityException) {
            _gattState.value = _gattState.value.copy(
                connectionState = GattConnectionState.ERROR,
                statusMessage = "Bluetooth connection permission was not granted.",
            )
        }
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        inspectionJob?.cancel()
        connectionTimeoutJob?.cancel()
        connectionTimeoutJob = null
        val gatt = bluetoothGatt ?: return
        completePendingWithFailure("Connection is being closed.")
        _gattState.value = _gattState.value.copy(
            connectionState = GattConnectionState.DISCONNECTING,
            statusMessage = "Disconnecting…",
        )
        try {
            gatt.disconnect()
        } catch (_: SecurityException) {
            gatt.close()
            bluetoothGatt = null
            _gattState.value = GattState()
        }
    }

    @SuppressLint("MissingPermission")
    fun close() {
        inspectionJob?.cancel()
        connectionTimeoutJob?.cancel()
        connectionTimeoutJob = null
        completePendingWithFailure("Connection manager closed.")
        try {
            bluetoothGatt?.close()
        } catch (_: Exception) {
            // Closing is best effort during ViewModel shutdown.
        }
        bluetoothGatt = null
        scope.cancel()
    }

    @SuppressLint("MissingPermission")
    override suspend fun readCharacteristic(
        serviceUuid: String,
        characteristicUuid: String,
    ): Result<ByteArray> = operationMutex.withLock {
        val characteristic = findCharacteristic(serviceUuid, characteristicUuid)
            ?: return@withLock Result.failure(IllegalArgumentException("Characteristic $characteristicUuid was not found."))
        performOperation(PendingKind.READ_CHARACTERISTIC, characteristic.uuid) { gatt ->
            logger.log(
                PacketDirection.TX,
                "READ_REQUEST",
                _gattState.value.deviceAddress,
                serviceUuid,
                characteristicUuid,
            )
            gatt.readCharacteristic(characteristic)
        }.map { it.value }
    }

    override suspend fun writeCharacteristic(
        serviceUuid: String,
        characteristicUuid: String,
        value: ByteArray,
        withResponse: Boolean,
    ): Result<Unit> = operationMutex.withLock {
        val characteristic = findCharacteristic(serviceUuid, characteristicUuid)
            ?: return@withLock Result.failure(IllegalArgumentException("Characteristic $characteristicUuid was not found."))
        val writeType = if (withResponse) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        logger.log(
            PacketDirection.TX,
            if (withResponse) "WRITE_REQUEST" else "WRITE_WITHOUT_RESPONSE",
            _gattState.value.deviceAddress,
            serviceUuid,
            characteristicUuid,
            bytes = value,
            parsedValue = KnownGattParser.describe(characteristicUuid, value),
        )
        performOperation(PendingKind.WRITE_CHARACTERISTIC, characteristic.uuid) { gatt ->
            startCharacteristicWrite(gatt, characteristic, value, writeType)
        }.map { Unit }
    }

    override suspend fun enableNotifications(
        serviceUuid: String,
        characteristicUuid: String,
    ): Result<Unit> = operationMutex.withLock {
        val alreadyEnabled = _gattState.value.services
            .firstOrNull { it.uuid.equals(serviceUuid, true) }
            ?.characteristics
            ?.firstOrNull { it.uuid.equals(characteristicUuid, true) }
            ?.notificationEnabled == true
        if (alreadyEnabled) return@withLock Result.success(Unit)
        val gatt = bluetoothGatt
            ?: return@withLock Result.failure(IllegalStateException("Not connected."))
        val characteristic = findCharacteristic(serviceUuid, characteristicUuid)
            ?: return@withLock Result.failure(IllegalArgumentException("Characteristic $characteristicUuid was not found."))
        val supportsIndications = characteristic.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0
        val supportsNotifications = characteristic.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0
        if (!supportsIndications && !supportsNotifications) {
            return@withLock Result.failure(IllegalArgumentException("Characteristic does not support notifications or indications."))
        }
        val localEnabled = try {
            gatt.setCharacteristicNotification(characteristic, true)
        } catch (_: SecurityException) {
            false
        }
        if (!localEnabled) {
            return@withLock Result.failure(IllegalStateException("Android rejected local notification setup."))
        }
        val descriptor = characteristic.getDescriptor(CLIENT_CHARACTERISTIC_CONFIG_UUID)
            ?: return@withLock Result.failure(IllegalStateException("Characteristic has no Client Characteristic Configuration descriptor."))
        val cccValue = if (supportsIndications) {
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        } else {
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        }
        logger.log(
            PacketDirection.TX,
            "ENABLE_${if (supportsIndications) "INDICATIONS" else "NOTIFICATIONS"}",
            _gattState.value.deviceAddress,
            serviceUuid,
            characteristicUuid,
            descriptor.uuid.toString(),
            cccValue,
        )
        performOperation(PendingKind.WRITE_DESCRIPTOR, descriptor.uuid) { currentGatt ->
            startDescriptorWrite(currentGatt, descriptor, cccValue)
        }.map {
            updateDescriptor(serviceUuid, characteristicUuid, descriptor.uuid.toString(), cccValue.toHex())
            updateCharacteristic(serviceUuid, characteristicUuid) {
                it.copy(notificationEnabled = true, lastError = null)
            }
        }
    }

    override fun prioritiseNextOperation() {
        inspectionJob?.cancel()
        inspectionJob = null
    }

    override fun abortConnection(reason: String) {
        logger.log(
            PacketDirection.LOCAL,
            "CONNECTION_ABORTED",
            _gattState.value.deviceAddress,
            parsedValue = reason,
        )
        _gattState.value = _gattState.value.copy(statusMessage = "$reason; disconnecting for safety.")
        disconnect()
    }

    fun refreshInspection() {
        if (_gattState.value.isConnected) {
            inspectionJob?.cancel()
            _gattState.value = _gattState.value.copy(
                inspectionComplete = false,
                statusMessage = "Refreshing safe reads and subscriptions…",
            )
            inspectionJob = scope.launch { inspectDiscoveredGatt() }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun discoverAndInspect() {
        _gattState.value = _gattState.value.copy(
            connectionState = GattConnectionState.DISCOVERING,
            statusMessage = "Discovering GATT services…",
        )
        val result = operationMutex.withLock {
            performOperation(PendingKind.DISCOVER_SERVICES, null) { it.discoverServices() }
        }
        if (result.isFailure) {
            _gattState.value = _gattState.value.copy(
                connectionState = GattConnectionState.ERROR,
                statusMessage = result.exceptionOrNull()?.message ?: "Service discovery failed.",
            )
            return
        }
        _gattState.value = _gattState.value.copy(
            connectionState = GattConnectionState.READY,
            statusMessage = "GATT discovered; reading safe values and subscribing…",
        )
        inspectionJob = scope.launch { inspectDiscoveredGatt() }
    }

    private suspend fun inspectDiscoveredGatt() {
        val services = _gattState.value.services
        var reads = 0
        var subscriptions = 0
        for (service in services) {
            for (characteristic in service.characteristics) {
                if (characteristic.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0) {
                    if (readCharacteristic(service.uuid, characteristic.uuid).isSuccess) reads++
                }
                for (descriptor in characteristic.descriptors) {
                    readDescriptor(service.uuid, characteristic.uuid, descriptor.uuid)
                }
                if (characteristic.properties and (
                        BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE
                    ) != 0
                ) {
                    if (enableNotifications(service.uuid, characteristic.uuid).isSuccess) subscriptions++
                }
            }
        }
        _gattState.value = _gattState.value.copy(
            connectionState = GattConnectionState.READY,
            inspectionComplete = true,
            statusMessage = "Inspection complete: $reads readable values, $subscriptions subscriptions.",
        )
        logger.log(
            PacketDirection.LOCAL,
            "AUTOMATIC_INSPECTION_COMPLETE",
            _gattState.value.deviceAddress,
            parsedValue = "reads=$reads subscriptions=$subscriptions",
        )
    }

    private suspend fun performOperation(
        kind: PendingKind,
        expectedUuid: UUID?,
        starter: (BluetoothGatt) -> Boolean,
    ): Result<OperationResult> {
        val gatt = bluetoothGatt
            ?: return Result.failure(IllegalStateException("Not connected."))
        val deferred = CompletableDeferred<OperationResult>()
        val operation = PendingOperation(gatt, kind, expectedUuid, deferred)
        pending = operation
        val started = try {
            starter(gatt)
        } catch (error: SecurityException) {
            pending = null
            return Result.failure(error)
        } catch (error: IllegalStateException) {
            pending = null
            return Result.failure(error)
        }
        if (!started) {
            pending = null
            logger.log(
                PacketDirection.LOCAL,
                "GATT_OPERATION_NOT_STARTED",
                _gattState.value.deviceAddress,
                parsedValue = kind.label,
            )
            return Result.failure(IllegalStateException("Android did not start ${kind.label}."))
        }
        return try {
            // Cancellation stops future queued inspection work, but an ATT procedure already on the
            // air must still reach its callback/timeout before the next (possibly STOP) write begins.
            val result = withContext(NonCancellable) {
                withTimeout(OPERATION_TIMEOUT_MS) { deferred.await() }
            }
            if (result.status == BluetoothGatt.GATT_SUCCESS) {
                Result.success(result)
            } else {
                Result.failure(GattOperationException(kind.label, result.status))
            }
        } catch (error: Exception) {
            if (error is TimeoutCancellationException) {
                if (bluetoothGatt === gatt) {
                    abortConnection("${kind.label} timed out")
                }
            }
            logger.log(
                PacketDirection.LOCAL,
                "GATT_OPERATION_FAILED",
                _gattState.value.deviceAddress,
                parsedValue = "${kind.label}: ${error.message}",
            )
            Result.failure(error)
        } finally {
            if (pending === operation) pending = null
        }
    }

    private fun completePending(
        gatt: BluetoothGatt,
        kind: PendingKind,
        uuid: UUID?,
        status: Int,
        value: ByteArray,
    ) {
        val operation = pending ?: return
        if (operation.gatt !== gatt) return
        if (operation.kind != kind) return
        if (operation.expectedUuid != null && operation.expectedUuid != uuid) return
        operation.deferred.complete(OperationResult(status, value))
    }

    private fun completePendingWithFailure(message: String) {
        pending?.deferred?.completeExceptionally(IllegalStateException(message))
        pending = null
    }

    private fun handleCharacteristicRead(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
        status: Int,
    ) {
        if (gatt !== bluetoothGatt) return
        val serviceUuid = characteristic.service.uuid.toString()
        val characteristicUuid = characteristic.uuid.toString()
        val parsed = if (status == BluetoothGatt.GATT_SUCCESS) {
            KnownGattParser.describe(characteristicUuid, value)
        } else {
            null
        }
        logger.log(
            PacketDirection.RX,
            "READ_RESPONSE",
            safeAddress(gatt.device),
            serviceUuid,
            characteristicUuid,
            bytes = value,
            parsedValue = parsed,
            status = status,
        )
        updateCharacteristic(serviceUuid, characteristicUuid) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                it.copy(valueHex = value.toHex(), parsedValue = parsed, lastError = null)
            } else {
                it.copy(lastError = "Read failed: GATT status $status")
            }
        }
        completePending(gatt, PendingKind.READ_CHARACTERISTIC, characteristic.uuid, status, value)
    }

    private fun handleCharacteristicChanged(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
    ) {
        if (gatt !== bluetoothGatt) return
        val serviceUuid = characteristic.service.uuid.toString()
        val characteristicUuid = characteristic.uuid.toString()
        val parsed = KnownGattParser.describe(characteristicUuid, value)
        logger.log(
            PacketDirection.RX,
            "NOTIFICATION_OR_INDICATION",
            safeAddress(gatt.device),
            serviceUuid,
            characteristicUuid,
            bytes = value,
            parsedValue = parsed,
            status = BluetoothGatt.GATT_SUCCESS,
        )
        updateCharacteristic(serviceUuid, characteristicUuid) {
            it.copy(valueHex = value.toHex(), parsedValue = parsed, lastError = null)
        }
        val delivered = _incomingPackets.tryEmit(
            IncomingGattPacket(
                sessionId = _gattState.value.sessionId,
                timestampEpochMs = System.currentTimeMillis(),
                serviceUuid = serviceUuid,
                characteristicUuid = characteristicUuid,
                value = value,
            ),
        )
        if (!delivered) {
            logger.log(
                PacketDirection.LOCAL,
                "PACKET_DROPPED_FROM_PROTOCOL_STREAM",
                safeAddress(gatt.device),
                serviceUuid,
                characteristicUuid,
                bytes = value,
                parsedValue = "The raw packet remains in the session log, but protocol consumers were back-pressured.",
            )
        }
    }

    private fun handleDescriptorRead(
        gatt: BluetoothGatt,
        descriptor: BluetoothGattDescriptor,
        value: ByteArray,
        status: Int,
    ) {
        if (gatt !== bluetoothGatt) return
        val characteristic = descriptor.characteristic
        logger.log(
            PacketDirection.RX,
            "DESCRIPTOR_READ_RESPONSE",
            safeAddress(gatt.device),
            characteristic.service.uuid.toString(),
            characteristic.uuid.toString(),
            descriptor.uuid.toString(),
            value,
            status = status,
        )
        updateDescriptor(
            characteristic.service.uuid.toString(),
            characteristic.uuid.toString(),
            descriptor.uuid.toString(),
            if (status == BluetoothGatt.GATT_SUCCESS) value.toHex() else null,
        )
        completePending(gatt, PendingKind.READ_DESCRIPTOR, descriptor.uuid, status, value)
    }

    private fun snapshotServices(services: List<BluetoothGattService>): List<ServiceSnapshot> = services.map { service ->
        ServiceSnapshot(
            uuid = service.uuid.toString(),
            type = service.type,
            characteristics = service.characteristics.map { characteristic ->
                CharacteristicSnapshot(
                    serviceUuid = service.uuid.toString(),
                    uuid = characteristic.uuid.toString(),
                    properties = characteristic.properties,
                    descriptors = characteristic.descriptors.map { descriptor ->
                        DescriptorSnapshot(uuid = descriptor.uuid.toString())
                    },
                )
            },
        )
    }

    private fun updateCharacteristic(
        serviceUuid: String,
        characteristicUuid: String,
        transform: (CharacteristicSnapshot) -> CharacteristicSnapshot,
    ) {
        _gattState.value = _gattState.value.copy(
            services = _gattState.value.services.map { service ->
                if (!service.uuid.equals(serviceUuid, true)) return@map service
                service.copy(
                    characteristics = service.characteristics.map { characteristic ->
                        if (characteristic.uuid.equals(characteristicUuid, true)) transform(characteristic) else characteristic
                    },
                )
            },
        )
    }

    private fun updateDescriptor(
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String,
        valueHex: String?,
    ) {
        updateCharacteristic(serviceUuid, characteristicUuid) { characteristic ->
            characteristic.copy(
                descriptors = characteristic.descriptors.map { descriptor ->
                    if (descriptor.uuid.equals(descriptorUuid, true)) descriptor.copy(valueHex = valueHex) else descriptor
                },
            )
        }
    }

    private fun findCharacteristic(serviceUuid: String, characteristicUuid: String): BluetoothGattCharacteristic? {
        val gatt = bluetoothGatt ?: return null
        return runCatching {
            gatt.getService(UUID.fromString(serviceUuid))
                ?.getCharacteristic(UUID.fromString(characteristicUuid))
        }.getOrNull()
    }

    @SuppressLint("MissingPermission")
    private suspend fun readDescriptor(
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String,
    ): Result<ByteArray> = operationMutex.withLock {
        val characteristic = findCharacteristic(serviceUuid, characteristicUuid)
            ?: return@withLock Result.failure(IllegalArgumentException("Characteristic $characteristicUuid was not found."))
        val descriptor = runCatching { characteristic.getDescriptor(UUID.fromString(descriptorUuid)) }.getOrNull()
            ?: return@withLock Result.failure(IllegalArgumentException("Descriptor $descriptorUuid was not found."))
        performOperation(PendingKind.READ_DESCRIPTOR, descriptor.uuid) { gatt ->
            logger.log(
                PacketDirection.TX,
                "DESCRIPTOR_READ_REQUEST",
                _gattState.value.deviceAddress,
                serviceUuid,
                characteristicUuid,
                descriptorUuid,
            )
            gatt.readDescriptor(descriptor)
        }.map { it.value }
    }

    @SuppressLint("MissingPermission")
    private fun startCharacteristicWrite(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
        writeType: Int,
    ): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        gatt.writeCharacteristic(characteristic, value, writeType) == BluetoothStatusCodes.SUCCESS
    } else {
        characteristic.writeType = writeType
        characteristic.value = value
        gatt.writeCharacteristic(characteristic)
    }

    @SuppressLint("MissingPermission")
    private fun startDescriptorWrite(
        gatt: BluetoothGatt,
        descriptor: BluetoothGattDescriptor,
        value: ByteArray,
    ): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        gatt.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
    } else {
        descriptor.value = value
        gatt.writeDescriptor(descriptor)
    }

    @SuppressLint("MissingPermission")
    private fun safeAddress(device: BluetoothDevice): String = try {
        device.address
    } catch (_: SecurityException) {
        "unavailable"
    }

    private data class PendingOperation(
        val gatt: BluetoothGatt,
        val kind: PendingKind,
        val expectedUuid: UUID?,
        val deferred: CompletableDeferred<OperationResult>,
    )

    private data class OperationResult(val status: Int, val value: ByteArray)

    private enum class PendingKind(val label: String) {
        DISCOVER_SERVICES("service discovery"),
        READ_CHARACTERISTIC("characteristic read"),
        WRITE_CHARACTERISTIC("characteristic write"),
        READ_DESCRIPTOR("descriptor read"),
        WRITE_DESCRIPTOR("descriptor write"),
    }

    private class GattOperationException(operation: String, status: Int) :
        Exception("$operation failed with GATT status $status")

    companion object {
        private const val OPERATION_TIMEOUT_MS = 12_000L
        private const val CONNECTION_TIMEOUT_MS = 20_000L
        private val CLIENT_CHARACTERISTIC_CONFIG_UUID: UUID =
            UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
