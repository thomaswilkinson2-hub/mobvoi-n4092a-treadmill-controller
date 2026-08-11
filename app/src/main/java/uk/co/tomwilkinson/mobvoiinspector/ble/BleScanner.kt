package uk.co.tomwilkinson.mobvoiinspector.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.location.LocationManager
import android.os.Build
import android.os.ParcelUuid
import android.util.SparseArray
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class BleScanner(
    private val context: Context,
    private val logger: BleLogger,
) {
    private val bluetoothManager = context.getSystemService(BluetoothManager::class.java)
    private val adapter: BluetoothAdapter?
        get() = bluetoothManager?.adapter
    private val devices = linkedMapOf<String, AdvertisementSnapshot>()
    private val bluetoothDevices = mutableMapOf<String, BluetoothDevice>()
    private val observations = linkedMapOf<String, AdvertisementObservation>()

    private val _state = MutableStateFlow(ScanState())
    val state: StateFlow<ScanState> = _state.asStateFlow()
    private val _advertisementObservations = MutableStateFlow<List<AdvertisementObservation>>(emptyList())
    val advertisementObservations: StateFlow<List<AdvertisementObservation>> =
        _advertisementObservations.asStateFlow()

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            acceptResult(result)
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            results.forEach(::acceptResult)
        }

        override fun onScanFailed(errorCode: Int) {
            _state.value = _state.value.copy(
                isScanning = false,
                error = "BLE scan failed (Android error $errorCode).",
            )
            logger.log(PacketDirection.LOCAL, "SCAN_FAILED", status = errorCode)
        }
    }

    @SuppressLint("MissingPermission")
    fun start(clearPrevious: Boolean = false) {
        val bluetoothAdapter = adapter
        if (bluetoothAdapter == null) {
            _state.value = _state.value.copy(error = "This phone does not provide a Bluetooth adapter.")
            return
        }
        if (!bluetoothAdapter.isEnabled) {
            _state.value = _state.value.copy(error = "Bluetooth is switched off.")
            return
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.R) {
            val locationManager = context.getSystemService(LocationManager::class.java)
            if (locationManager != null && !LocationManagerCompat.isLocationEnabled(locationManager)) {
                _state.value = _state.value.copy(
                    isScanning = false,
                    error = "Android 8–11 requires Location Services to be switched on for BLE scanning, even though this app does not use your location.",
                )
                return
            }
        }
        val scanner = bluetoothAdapter.bluetoothLeScanner
        if (scanner == null) {
            _state.value = _state.value.copy(error = "BLE scanning is not available.")
            return
        }
        if (clearPrevious) {
            devices.clear()
            bluetoothDevices.clear()
            observations.clear()
            _advertisementObservations.value = emptyList()
        }
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setReportDelay(0)
            .build()
        try {
            scanner.startScan(null, settings, callback)
            _state.value = ScanState(isScanning = true, devices = sortedDevices())
            logger.log(PacketDirection.LOCAL, "SCAN_STARTED")
        } catch (error: SecurityException) {
            _state.value = _state.value.copy(
                isScanning = false,
                error = "Bluetooth scan permission was not granted.",
            )
        } catch (error: IllegalStateException) {
            _state.value = _state.value.copy(
                isScanning = false,
                error = error.message ?: "Bluetooth scanner is unavailable.",
            )
        }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        try {
            adapter?.bluetoothLeScanner?.stopScan(callback)
        } catch (_: SecurityException) {
            // The permission may have been revoked while scanning; the UI already handles that state.
        }
        _state.value = _state.value.copy(isScanning = false)
        logger.log(PacketDirection.LOCAL, "SCAN_STOPPED")
    }

    fun deviceFor(address: String): BluetoothDevice? = bluetoothDevices[address]

    @SuppressLint("MissingPermission")
    private fun acceptResult(result: ScanResult) {
        val now = System.currentTimeMillis()
        val record = result.scanRecord
        val address = try {
            result.device.address
        } catch (_: SecurityException) {
            "android-device-${result.device.hashCode()}"
        }
        bluetoothDevices[address] = result.device
        val old = devices[address]
        val observedServiceUuids = record?.serviceUuids.orEmpty().map(ParcelUuid::toString).sorted()
        val observedManufacturerData = record?.manufacturerSpecificData.toMap()
        val observedServiceData = record?.serviceData.orEmpty().mapKeys { it.key.toString() }
            .mapValues { it.value.toHex() }
            .toSortedMap()
        val observedRawHex = record?.bytes?.toHex()
        val snapshot = AdvertisementSnapshot(
            address = address,
            name = record?.deviceName ?: old?.name,
            rssi = result.rssi,
            connectable = result.isConnectable,
            serviceUuids = observedServiceUuids.ifEmpty { old?.serviceUuids.orEmpty() },
            manufacturerData = observedManufacturerData.ifEmpty { old?.manufacturerData.orEmpty() },
            serviceData = observedServiceData.ifEmpty { old?.serviceData.orEmpty() },
            rawBytesHex = observedRawHex ?: old?.rawBytesHex,
            firstSeenEpochMs = old?.firstSeenEpochMs ?: now,
            lastSeenEpochMs = now,
            sightings = (old?.sightings ?: 0) + 1,
        )
        devices[address] = snapshot
        _state.value = _state.value.copy(devices = sortedDevices(), error = null)

        val observationKey = "$address|${observedRawHex ?: "no-raw:${observedServiceUuids}:${observedManufacturerData}:${observedServiceData}"}"
        val previousObservation = observations[observationKey]
        if (previousObservation == null && observations.size >= MAX_ADVERTISEMENT_VARIANTS) {
            observations.remove(observations.keys.first())
        }
        observations[observationKey] = AdvertisementObservation(
            address = address,
            name = record?.deviceName,
            rssi = result.rssi,
            connectable = result.isConnectable,
            serviceUuids = observedServiceUuids,
            manufacturerData = observedManufacturerData,
            serviceData = observedServiceData,
            rawBytesHex = observedRawHex,
            firstSeenEpochMs = previousObservation?.firstSeenEpochMs ?: now,
            lastSeenEpochMs = now,
            count = (previousObservation?.count ?: 0) + 1,
        )
        _advertisementObservations.value = observations.values.toList()

        if (previousObservation == null) {
            logger.log(
                direction = PacketDirection.RX,
                operation = "ADVERTISEMENT_VARIANT",
                deviceAddress = address,
                bytes = record?.bytes,
                parsedValue = buildString {
                    append(snapshot.name ?: "Unnamed device")
                    if (snapshot.serviceUuids.isNotEmpty()) append("; services=${snapshot.serviceUuids.joinToString()}")
                },
            )
        }
    }

    private fun sortedDevices(): List<AdvertisementSnapshot> = devices.values.sortedWith(
        compareByDescending<AdvertisementSnapshot> { it.isLikelyTreadmill }
            .thenByDescending { it.rssi }
            .thenBy { it.name ?: it.address },
    )

    private companion object {
        const val MAX_ADVERTISEMENT_VARIANTS = 5_000
    }
}

private fun SparseArray<ByteArray>?.toMap(): Map<Int, String> {
    if (this == null) return emptyMap()
    return buildMap {
        for (index in 0 until size()) {
            put(keyAt(index), valueAt(index).toHex())
        }
    }.toSortedMap()
}
