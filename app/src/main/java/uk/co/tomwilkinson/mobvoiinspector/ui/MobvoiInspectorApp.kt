package uk.co.tomwilkinson.mobvoiinspector.ui

import android.bluetooth.BluetoothGattCharacteristic
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import uk.co.tomwilkinson.mobvoiinspector.AppViewModel
import uk.co.tomwilkinson.mobvoiinspector.ble.AdvertisementSnapshot
import uk.co.tomwilkinson.mobvoiinspector.ble.BleLogEntry
import uk.co.tomwilkinson.mobvoiinspector.ble.CharacteristicSnapshot
import uk.co.tomwilkinson.mobvoiinspector.ble.GattConnectionState
import uk.co.tomwilkinson.mobvoiinspector.ble.GattState
import uk.co.tomwilkinson.mobvoiinspector.ble.PacketDirection
import uk.co.tomwilkinson.mobvoiinspector.ble.ScanState
import uk.co.tomwilkinson.mobvoiinspector.data.ControlUiState
import uk.co.tomwilkinson.mobvoiinspector.data.ControlOperation
import uk.co.tomwilkinson.mobvoiinspector.data.ExportedBleFile
import uk.co.tomwilkinson.mobvoiinspector.data.RemoteControlPolicy
import uk.co.tomwilkinson.mobvoiinspector.health.HealthConnectAvailability
import uk.co.tomwilkinson.mobvoiinspector.health.HealthConnectOperation
import uk.co.tomwilkinson.mobvoiinspector.health.HealthConnectState
import uk.co.tomwilkinson.mobvoiinspector.protocol.FtmsCommands
import uk.co.tomwilkinson.mobvoiinspector.protocol.FtmsUuids
import uk.co.tomwilkinson.mobvoiinspector.protocol.LocalSessionStats
import uk.co.tomwilkinson.mobvoiinspector.protocol.ProtocolAnalysis
import uk.co.tomwilkinson.mobvoiinspector.protocol.SessionPhase
import uk.co.tomwilkinson.mobvoiinspector.protocol.TreadmillRunState
import uk.co.tomwilkinson.mobvoiinspector.protocol.TreadmillState
import java.util.Locale

private enum class DiagnosticScreen(val label: String) {
    SCANNER("Scan"),
    GATT("GATT"),
    LOG("Log"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MobvoiInspectorApp(
    viewModel: AppViewModel,
    permissionsGranted: Boolean,
    onRequestPermissions: () -> Unit,
    onOpenPermissionSettings: () -> Unit,
    onRequestHealthConnectPermissions: () -> Unit,
    onOpenHealthConnect: () -> Unit,
    onInstallHealthConnect: () -> Unit,
    onShareFile: (ExportedBleFile) -> Unit,
) {
    val scan by viewModel.scanState.collectAsStateWithLifecycle()
    val gatt by viewModel.gattState.collectAsStateWithLifecycle()
    val logs by viewModel.logs.collectAsStateWithLifecycle()
    val protocol by viewModel.protocolAnalysis.collectAsStateWithLifecycle()
    val treadmill by viewModel.treadmillState.collectAsStateWithLifecycle()
    val localSessionStats by viewModel.localSessionStats.collectAsStateWithLifecycle()
    val control by viewModel.controlUiState.collectAsStateWithLifecycle()
    val healthConnect by viewModel.healthConnectState.collectAsStateWithLifecycle()
    val healthConnectLocalError by viewModel.healthConnectLocalError.collectAsStateWithLifecycle()
    var showDiagnostics by rememberSaveable { mutableStateOf(false) }
    var diagnosticScreen by rememberSaveable { mutableStateOf(DiagnosticScreen.SCANNER) }
    var exportError by remember { mutableStateOf<String?>(null) }

    fun exportReport() {
        viewModel.exportCompleteReport().fold(onShareFile) { exportError = it.message }
    }

    fun exportLog() {
        viewModel.exportPacketLog().fold(onShareFile) { exportError = it.message }
    }

    LaunchedEffect(
        gatt.sessionId,
        gatt.connectionState,
        protocol.productionControllerReady,
        control.controllerPreparationAttempted,
        control.controlGranted,
        control.recoveryRequired,
    ) {
        if (gatt.connectionState == GattConnectionState.READY &&
            protocol.productionControllerReady &&
            !control.controllerPreparationAttempted &&
            !control.controlGranted
        ) {
            viewModel.requestControl()
        }
    }

    // Motor controls belong on the focused Remote screen. If motion becomes possible while
    // diagnostics is open, return immediately so the single central STOP is visible.
    LaunchedEffect(control.emergencyStopVisible) {
        if (control.emergencyStopVisible) showDiagnostics = false
    }
    val diagnosticsVisible = showDiagnostics && !control.emergencyStopVisible

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (diagnosticsVisible) "Tools" else "N4092A",
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    if (!control.emergencyStopVisible) {
                        TextButton(onClick = { showDiagnostics = !showDiagnostics }) {
                            Text(if (diagnosticsVisible) "REMOTE" else "TOOLS")
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            ConnectedDeviceBar(gatt)
            exportError?.let { error ->
                ErrorBanner(error) { exportError = null }
            }
            Box(Modifier.fillMaxSize()) {
                if (!diagnosticsVisible) {
                    ControllerScreen(
                        scan = scan,
                        gatt = gatt,
                        protocol = protocol,
                        treadmill = treadmill,
                        localSessionStats = localSessionStats,
                        control = control,
                        healthConnect = healthConnect,
                        healthConnectLocalError = healthConnectLocalError,
                        permissionsGranted = permissionsGranted,
                        onRequestPermissions = onRequestPermissions,
                        onOpenPermissionSettings = onOpenPermissionSettings,
                        onStartScan = { viewModel.startScan(false) },
                        onStopScan = viewModel::stopScan,
                        onConnect = { address ->
                            viewModel.connect(address).onFailure { exportError = it.message }
                        },
                        onDisconnect = viewModel::disconnect,
                        onStart = viewModel::startAtMinimumSpeed,
                        onStop = viewModel::stopTreadmill,
                        onIncrease = viewModel::increaseSpeed,
                        onDecrease = viewModel::decreaseSpeed,
                        onConfirmPhysicalStop = viewModel::confirmPhysicalStop,
                        onRequestHealthConnectPermissions = onRequestHealthConnectPermissions,
                        onOpenHealthConnect = onOpenHealthConnect,
                        onInstallHealthConnect = onInstallHealthConnect,
                        onRetryHealthConnect = viewModel::retryHealthConnect,
                        onUnlinkHealthConnect = viewModel::unlinkHealthConnect,
                        onShowDiagnostics = { showDiagnostics = true },
                    )
                } else {
                    Column(Modifier.fillMaxSize()) {
                        DiagnosticTabs(diagnosticScreen) { diagnosticScreen = it }
                        Box(Modifier.fillMaxSize()) {
                            when (diagnosticScreen) {
                                DiagnosticScreen.SCANNER -> ScannerScreen(
                                    scan = scan,
                                    permissionsGranted = permissionsGranted,
                                    onRequestPermissions = onRequestPermissions,
                                    onOpenPermissionSettings = onOpenPermissionSettings,
                                    onStartScan = { viewModel.startScan(false) },
                                    onNewScan = { viewModel.startScan(true) },
                                    onStopScan = viewModel::stopScan,
                                    onConnect = { address ->
                                        viewModel.connect(address).onFailure { exportError = it.message }
                                    },
                                )

                                DiagnosticScreen.GATT -> GattScreen(
                                    gatt = gatt,
                                    protocol = protocol,
                                    onDisconnect = viewModel::disconnect,
                                    onRefresh = viewModel::refreshInspection,
                                    onRead = viewModel::readCharacteristic,
                                    onSubscribe = viewModel::subscribe,
                                    onExport = ::exportReport,
                                )

                                DiagnosticScreen.LOG -> PacketLogScreen(
                                    logs = logs,
                                    canExportReport = gatt.inspectionComplete,
                                    onClear = viewModel::clearLog,
                                    onExportLog = ::exportLog,
                                    onExportReport = ::exportReport,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticTabs(
    selected: DiagnosticScreen,
    onSelected: (DiagnosticScreen) -> Unit,
) {
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DiagnosticScreen.entries.forEach { destination ->
            if (selected == destination) {
                Button(onClick = { onSelected(destination) }) { Text(destination.label) }
            } else {
                OutlinedButton(onClick = { onSelected(destination) }) { Text(destination.label) }
            }
        }
    }
    HorizontalDivider()
}

@Composable
private fun ConnectedDeviceBar(gatt: GattState) {
    val stateLabel = when (gatt.connectionState) {
        GattConnectionState.DISCONNECTED -> "Offline"
        GattConnectionState.CONNECTING -> "Connecting"
        GattConnectionState.CONNECTED,
        GattConnectionState.DISCOVERING,
        -> "Checking treadmill"

        GattConnectionState.READY -> "Connected"
        GattConnectionState.DISCONNECTING -> "Disconnecting"
        GattConnectionState.ERROR -> "Connection failed"
    }
    val deviceName = gatt.deviceName?.takeIf { it.isNotBlank() }
        ?: if (gatt.deviceAddress != null) "Bluetooth treadmill" else "No treadmill connected"
    val spokenIdentity = buildString {
        append(stateLabel)
        append(", ")
        append(deviceName)
        gatt.deviceAddress?.let {
            append(", device address ")
            append(it)
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = spokenIdentity
                stateDescription = stateLabel
            },
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 1.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(12.dp)
                    .background(
                        if (gatt.isConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        CircleShape,
                    ),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    stateLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (gatt.isConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Bold,
                )
                Text(deviceName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                gatt.deviceAddress?.let { address ->
                    Text(
                        address,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun ErrorBanner(message: String, dismiss: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.errorContainer)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = dismiss) { Text("Dismiss") }
    }
}

@Composable
private fun ScannerScreen(
    scan: ScanState,
    permissionsGranted: Boolean,
    onRequestPermissions: () -> Unit,
    onOpenPermissionSettings: () -> Unit,
    onStartScan: () -> Unit,
    onNewScan: () -> Unit,
    onStopScan: () -> Unit,
    onConnect: (String) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Nearby BLE devices", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(
                "No name filter is applied. Switch the treadmill off, begin scanning, then switch it on and watch for a new strong signal.",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (!permissionsGranted) {
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Bluetooth permission is required", fontWeight = FontWeight.Bold)
                        Text(
                            "The app uses Bluetooth only to inspect nearby devices; it does not request internet access. On Android 8–11, the operating system calls this a location permission.",
                        )
                        Button(onClick = onRequestPermissions) { Text("Grant permission") }
                        OutlinedButton(onClick = onOpenPermissionSettings) { Text("Open app settings") }
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onStartScan,
                    enabled = permissionsGranted && !scan.isScanning,
                ) { Text("SCAN") }
                OutlinedButton(
                    onClick = onNewScan,
                    enabled = permissionsGranted && !scan.isScanning,
                ) { Text("NEW SCAN / CLEAR") }
                OutlinedButton(onClick = onStopScan, enabled = scan.isScanning) { Text("STOP SCAN") }
            }
            if (scan.isScanning) LinearProgressIndicator(Modifier.fillMaxWidth())
            scan.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Text(
                "${scan.devices.size} device${if (scan.devices.size == 1) "" else "s"}",
                style = MaterialTheme.typography.labelLarge,
            )
        }
        HorizontalDivider()
        if (scan.devices.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(if (scan.isScanning) "Listening for advertisements…" else "Tap SCAN to begin")
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(scan.devices, key = { it.address }) { device ->
                    DeviceCard(device, onConnect)
                }
            }
        }
    }
}

@Composable
private fun DeviceCard(device: AdvertisementSnapshot, onConnect: (String) -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (device.isLikelyTreadmill) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(device.name ?: "Unnamed BLE device", fontWeight = FontWeight.Bold)
                    Text(device.address, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
                Text("${device.rssi} dBm", style = MaterialTheme.typography.labelLarge)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (device.isLikelyTreadmill) StaticChip("LIKELY TREADMILL")
                StaticChip(if (device.connectable) "Connectable" else "Not marked connectable")
                StaticChip("Seen ${device.sightings}×")
            }
            if (device.serviceUuids.isNotEmpty()) {
                LabelledMonospace("Advertised services", device.serviceUuids.joinToString("\n"))
            }
            if (device.manufacturerData.isNotEmpty()) {
                LabelledMonospace(
                    "Manufacturer data",
                    device.manufacturerData.entries.joinToString("\n") { (id, value) ->
                        "0x${id.toString(16).padStart(4, '0')}: $value"
                    },
                )
            }
            if (device.serviceData.isNotEmpty()) {
                LabelledMonospace(
                    "Service data",
                    device.serviceData.entries.joinToString("\n") { "${it.key}: ${it.value}" },
                )
            }
            device.rawBytesHex?.let { LabelledMonospace("Raw advertisement", it) }
            Button(onClick = { onConnect(device.address) }, enabled = device.connectable) { Text("CONNECT") }
        }
    }
}

@Composable
private fun GattScreen(
    gatt: GattState,
    protocol: ProtocolAnalysis,
    onDisconnect: () -> Unit,
    onRefresh: () -> Unit,
    onRead: (String, String) -> Unit,
    onSubscribe: (String, String) -> Unit,
    onExport: () -> Unit,
) {
    if (!gatt.isConnected && gatt.services.isEmpty()) {
        EmptyConnectionState(gatt, onDisconnect)
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("GATT explorer", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(gatt.deviceName ?: "Unnamed device", fontWeight = FontWeight.SemiBold)
                Text(gatt.deviceAddress.orEmpty(), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                Text(gatt.statusMessage)
                if (gatt.connectionState == GattConnectionState.DISCOVERING) LinearProgressIndicator(Modifier.fillMaxWidth())
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(onClick = onDisconnect) { Text("DISCONNECT") }
                    OutlinedButton(onClick = onRefresh, enabled = gatt.connectionState == GattConnectionState.READY) {
                        Text("READ AGAIN")
                    }
                    Button(onClick = onExport, enabled = gatt.inspectionComplete) { Text("EXPORT REPORT") }
                }
                if (!gatt.inspectionComplete) {
                    Text("Complete-report export unlocks after all safe reads and subscriptions finish.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item { ProtocolCard(protocol) }
        items(gatt.services, key = { it.uuid }) { service ->
            var expanded by rememberSaveable(service.uuid) { mutableStateOf(true) }
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(0.dp)) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(
                                "${if (expanded) "▾" else "▸"} ${friendlyUuidName(service.uuid)}",
                                fontWeight = FontWeight.Bold,
                            )
                            Text(service.uuid, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (expanded) {
                        service.characteristics.forEachIndexed { index, characteristic ->
                            if (index > 0) HorizontalDivider()
                            CharacteristicView(characteristic, onRead, onSubscribe)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProtocolCard(protocol: ProtocolAnalysis) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (protocol.hasFtmsService) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Protocol analysis", fontWeight = FontWeight.Bold)
            Text(protocol.summary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                EvidenceChip("FTMS", protocol.hasFtmsService)
                EvidenceChip("Treadmill data", protocol.hasTreadmillTelemetry)
                EvidenceChip("Standard Write", protocol.hasWritableControlPoint)
                EvidenceChip("Write no response", protocol.hasWriteWithoutResponseControlPoint)
                EvidenceChip("Indications", protocol.hasIndicatingControlPoint)
                EvidenceChip("Machine status", protocol.hasFitnessMachineStatus)
                EvidenceChip("Speed feature", protocol.supportsTargetSpeed == true)
                EvidenceChip("Speed range read", protocol.supportedSpeedRange != null)
                EvidenceChip("Telemetry subscribed", protocol.treadmillTelemetrySubscribed)
                EvidenceChip("Status subscribed", protocol.machineStatusSubscribed)
                EvidenceChip("Control subscribed", protocol.controlPointSubscribed)
                EvidenceChip("Captured N4092A fingerprint", protocol.matchesCapturedN4092aFingerprint)
                EvidenceChip("Verified controller ready", protocol.capturedN4092aControllerReady)
            }
            protocol.supportedSpeedRange?.let {
                Text(
                    "Reported range: %.2f–%.2f km/h in %.2f km/h increments".format(
                        Locale.ROOT,
                        it.minimumKmh,
                        it.maximumKmh,
                        it.incrementKmh,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (protocol.vendorSpecificServiceUuids.isNotEmpty()) {
                LabelledMonospace("Vendor-specific services—flagged, never written blindly", protocol.vendorSpecificServiceUuids.joinToString("\n"))
            }
            if (protocol.vendorSpecificCharacteristicUuids.isNotEmpty()) {
                LabelledMonospace(
                    "Vendor-specific characteristics—fingerprinted, never written blindly",
                    protocol.vendorSpecificCharacteristicUuids.joinToString("\n"),
                )
            }
        }
    }
}

@Composable
private fun EvidenceChip(label: String, present: Boolean) {
    StaticChip("${if (present) "✓" else "—"} $label")
}

@Composable
private fun StaticChip(text: String) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
private fun CharacteristicView(
    characteristic: CharacteristicSnapshot,
    onRead: (String, String) -> Unit,
    onSubscribe: (String, String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(friendlyUuidName(characteristic.uuid), fontWeight = FontWeight.SemiBold)
        Text(characteristic.uuid, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            characteristic.propertyLabels.forEach { property ->
                StaticChip(property)
            }
        }
        characteristic.valueHex?.let { LabelledMonospace("Latest value (HEX)", it) }
        characteristic.parsedValue?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        characteristic.lastError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        if (characteristic.descriptors.isNotEmpty()) {
            characteristic.descriptors.forEach {
                LabelledMonospace("Descriptor", "${it.uuid}${it.valueHex?.let { value -> " = $value" }.orEmpty()}")
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (characteristic.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0) {
                OutlinedButton(onClick = { onRead(characteristic.serviceUuid, characteristic.uuid) }) { Text("READ") }
            }
            if (characteristic.properties and (
                    BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE
                ) != 0
            ) {
                OutlinedButton(
                    onClick = { onSubscribe(characteristic.serviceUuid, characteristic.uuid) },
                    enabled = !characteristic.notificationEnabled,
                ) {
                    Text(if (characteristic.notificationEnabled) "SUBSCRIBED" else "SUBSCRIBE")
                }
            }
        }
    }
}

private const val VERIFIED_TREADMILL_ADDRESS = "0E:53:5A:02:38:4D"

@Composable
private fun ControllerScreen(
    scan: ScanState,
    gatt: GattState,
    protocol: ProtocolAnalysis,
    treadmill: TreadmillState,
    localSessionStats: LocalSessionStats,
    control: ControlUiState,
    healthConnect: HealthConnectState,
    healthConnectLocalError: String?,
    permissionsGranted: Boolean,
    onRequestPermissions: () -> Unit,
    onOpenPermissionSettings: () -> Unit,
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    onConnect: (String) -> Unit,
    onDisconnect: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onIncrease: () -> Unit,
    onDecrease: () -> Unit,
    onConfirmPhysicalStop: () -> Unit,
    onRequestHealthConnectPermissions: () -> Unit,
    onOpenHealthConnect: () -> Unit,
    onInstallHealthConnect: () -> Unit,
    onRetryHealthConnect: () -> Unit,
    onUnlinkHealthConnect: () -> Unit,
    onShowDiagnostics: () -> Unit,
) {
    val targetDevice = scan.devices.firstOrNull {
        it.address.equals(VERIFIED_TREADMILL_ADDRESS, ignoreCase = true)
    } ?: scan.devices.firstOrNull {
        it.name?.trim()?.equals("Mobvoi WTM", ignoreCase = true) == true
    }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            when (gatt.connectionState) {
                GattConnectionState.DISCONNECTED,
                GattConnectionState.ERROR,
                -> ControllerConnectScreen(
                    scan = scan,
                    targetDevice = targetDevice,
                    permissionsGranted = permissionsGranted,
                    connectionError = gatt.takeIf { it.connectionState == GattConnectionState.ERROR }
                        ?.statusMessage,
                    motionMayBeActive = control.emergencyStopVisible,
                    healthConnect = healthConnect,
                    healthConnectLocalError = healthConnectLocalError,
                    onRequestPermissions = onRequestPermissions,
                    onOpenPermissionSettings = onOpenPermissionSettings,
                    onStartScan = onStartScan,
                    onStopScan = onStopScan,
                    onConnect = onConnect,
                    onConfirmPhysicalStop = onConfirmPhysicalStop,
                    onRequestHealthConnectPermissions = onRequestHealthConnectPermissions,
                    onOpenHealthConnect = onOpenHealthConnect,
                    onInstallHealthConnect = onInstallHealthConnect,
                    onRetryHealthConnect = onRetryHealthConnect,
                    onUnlinkHealthConnect = onUnlinkHealthConnect,
                )

                GattConnectionState.CONNECTING,
                GattConnectionState.CONNECTED,
                GattConnectionState.DISCOVERING,
                GattConnectionState.DISCONNECTING,
                -> ControllerProgressScreen(
                    gatt = gatt,
                    onDisconnect = onDisconnect,
                    motionMayBeActive = control.emergencyStopVisible,
                )

                GattConnectionState.READY -> {
                    val controllerReady = protocol.productionControllerReady
                    when {
                        control.emergencyStopVisible -> ControllerControls(
                            gatt = gatt,
                            treadmill = treadmill,
                            localSessionStats = localSessionStats,
                            control = control,
                            healthConnect = healthConnect,
                            healthConnectLocalError = healthConnectLocalError,
                            controllerReady = controllerReady,
                            onStart = onStart,
                            onStop = onStop,
                            onIncrease = onIncrease,
                            onDecrease = onDecrease,
                            onConfirmPhysicalStop = onConfirmPhysicalStop,
                            onRequestHealthConnectPermissions = onRequestHealthConnectPermissions,
                            onOpenHealthConnect = onOpenHealthConnect,
                            onInstallHealthConnect = onInstallHealthConnect,
                            onRetryHealthConnect = onRetryHealthConnect,
                            onUnlinkHealthConnect = onUnlinkHealthConnect,
                            onDisconnect = onDisconnect,
                        )

                        !controllerReady -> UnverifiedControllerScreen(
                            gatt = gatt,
                            inspectionComplete = gatt.inspectionComplete,
                            onDisconnect = onDisconnect,
                            onShowDiagnostics = onShowDiagnostics,
                        )

                        control.recoveryRequired && !control.emergencyStopVisible -> RecoveryScreen(
                            message = control.lastMessage,
                            onDisconnect = onDisconnect,
                            onShowDiagnostics = onShowDiagnostics,
                        )

                        !control.controlGranted && !control.emergencyStopVisible -> ControllerProgressScreen(
                            gatt = gatt,
                            onDisconnect = onDisconnect,
                            title = if (control.controllerPreparationAttempted) {
                                "Getting controls ready…"
                            } else {
                                "Preparing treadmill…"
                            },
                            message = control.lastMessage,
                        )

                        else -> ControllerControls(
                            gatt = gatt,
                            treadmill = treadmill,
                            localSessionStats = localSessionStats,
                            control = control,
                            healthConnect = healthConnect,
                            healthConnectLocalError = healthConnectLocalError,
                            controllerReady = controllerReady,
                            onStart = onStart,
                            onStop = onStop,
                            onIncrease = onIncrease,
                            onDecrease = onDecrease,
                            onConfirmPhysicalStop = onConfirmPhysicalStop,
                            onRequestHealthConnectPermissions = onRequestHealthConnectPermissions,
                            onOpenHealthConnect = onOpenHealthConnect,
                            onInstallHealthConnect = onInstallHealthConnect,
                            onRetryHealthConnect = onRetryHealthConnect,
                            onUnlinkHealthConnect = onUnlinkHealthConnect,
                            onDisconnect = onDisconnect,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ControllerConnectScreen(
    scan: ScanState,
    targetDevice: AdvertisementSnapshot?,
    permissionsGranted: Boolean,
    connectionError: String?,
    motionMayBeActive: Boolean,
    healthConnect: HealthConnectState,
    healthConnectLocalError: String?,
    onRequestPermissions: () -> Unit,
    onOpenPermissionSettings: () -> Unit,
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    onConnect: (String) -> Unit,
    onConfirmPhysicalStop: () -> Unit,
    onRequestHealthConnectPermissions: () -> Unit,
    onOpenHealthConnect: () -> Unit,
    onInstallHealthConnect: () -> Unit,
    onRetryHealthConnect: () -> Unit,
    onUnlinkHealthConnect: () -> Unit,
) {
    var confirmingPhysicalStop by remember { mutableStateOf(false) }
    if (confirmingPhysicalStop) {
        AlertDialog(
            onDismissRequest = { confirmingPhysicalStop = false },
            title = { Text("Confirm the belt is stopped") },
            text = {
                Text("Confirm only after looking at the treadmill and verifying the belt is physically stationary or its power is off.")
            },
            confirmButton = {
                Button(onClick = {
                    confirmingPhysicalStop = false
                    onConfirmPhysicalStop()
                }) { Text("BELT IS PHYSICALLY STOPPED") }
            },
            dismissButton = {
                TextButton(onClick = { confirmingPhysicalStop = false }) { Text("KEEP WARNING") }
            },
        )
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        if (motionMayBeActive) {
            Text(
                "Bluetooth is disconnected and the treadmill may still be running. Use the physical power switch now.",
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                color = MaterialTheme.colorScheme.error,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleMedium,
            )
            OutlinedButton(onClick = { confirmingPhysicalStop = true }) {
                Text("I HAVE PHYSICALLY CONFIRMED IT IS STOPPED")
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("Walking pad remote", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(
            "Connect to your verified Mobvoi treadmill. The app will prepare the controls automatically.",
            style = MaterialTheme.typography.bodyLarge,
        )
        connectionError?.let {
            OutlinedCard(Modifier.fillMaxWidth()) {
                Text(
                    it,
                    Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        if (!permissionsGranted) {
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Bluetooth access needed", fontWeight = FontWeight.Bold)
                    Text("Bluetooth is used only to find and control the treadmill nearby.")
                    Button(onClick = onRequestPermissions, modifier = Modifier.fillMaxWidth()) {
                        Text("ALLOW BLUETOOTH")
                    }
                    TextButton(onClick = onOpenPermissionSettings) { Text("OPEN APP SETTINGS") }
                }
            }
        } else {
            if (targetDevice != null) {
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                ) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Mobvoi Walking Pad found", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text("Signal ${targetDevice.rssi} dBm · ${targetDevice.address}")
                        Button(
                            onClick = { onConnect(targetDevice.address) },
                            enabled = targetDevice.connectable,
                            modifier = Modifier.fillMaxWidth().height(56.dp),
                        ) { Text("CONNECT TREADMILL", fontWeight = FontWeight.Bold) }
                    }
                }
            }
            Button(
                onClick = if (scan.isScanning) onStopScan else onStartScan,
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) {
                Text(if (scan.isScanning) "STOP SEARCH" else if (targetDevice == null) "FIND TREADMILL" else "SEARCH AGAIN")
            }
            if (scan.isScanning) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("Looking for Mobvoi WTM…")
            }
            scan.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
        if (!motionMayBeActive) {
            HealthConnectCard(
                state = healthConnect,
                localError = healthConnectLocalError,
                onRequestPermissions = onRequestHealthConnectPermissions,
                onOpenHealthConnect = onOpenHealthConnect,
                onInstallOrUpdate = onInstallHealthConnect,
                onRetry = onRetryHealthConnect,
                onUnlink = onUnlinkHealthConnect,
            )
        }
    }
}

@Composable
private fun ControllerProgressScreen(
    gatt: GattState,
    onDisconnect: () -> Unit,
    title: String = when (gatt.connectionState) {
        GattConnectionState.CONNECTING -> "Connecting…"
        GattConnectionState.DISCOVERING -> "Checking treadmill…"
        GattConnectionState.DISCONNECTING -> "Disconnecting…"
        else -> "Getting treadmill ready…"
    },
    message: String = gatt.statusMessage,
    motionMayBeActive: Boolean = false,
) {
    Column(
        Modifier.fillMaxSize().padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        if (motionMayBeActive) {
            Spacer(Modifier.height(12.dp))
            Text(
                "The treadmill may still be running while Bluetooth reconnects. Keep the physical power switch within reach.",
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                color = MaterialTheme.colorScheme.error,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.height(16.dp))
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
        Text(message, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(20.dp))
        OutlinedButton(onClick = onDisconnect) { Text("CANCEL / DISCONNECT") }
    }
}

@Composable
private fun UnverifiedControllerScreen(
    gatt: GattState,
    inspectionComplete: Boolean,
    onDisconnect: () -> Unit,
    onShowDiagnostics: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            if (inspectionComplete) "This is not the verified treadmill" else "Checking this treadmill…",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            if (inspectionComplete) {
                "Motor controls stay locked because the address, firmware, Bluetooth layout, or live subscriptions did not match the unit we tested."
            } else {
                gatt.statusMessage
            },
        )
        if (!inspectionComplete) {
            Spacer(Modifier.height(12.dp))
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(18.dp))
        OutlinedButton(onClick = onDisconnect) { Text("DISCONNECT") }
        TextButton(onClick = onShowDiagnostics) { Text("OPEN DIAGNOSTICS") }
    }
}

@Composable
private fun RecoveryScreen(
    message: String,
    onDisconnect: () -> Unit,
    onShowDiagnostics: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Reconnect required", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        Text(message)
        Spacer(Modifier.height(18.dp))
        Button(onClick = onDisconnect, modifier = Modifier.fillMaxWidth()) { Text("DISCONNECT") }
        TextButton(onClick = onShowDiagnostics) { Text("OPEN DIAGNOSTICS") }
    }
}

@Composable
private fun ControllerControls(
    gatt: GattState,
    treadmill: TreadmillState,
    localSessionStats: LocalSessionStats,
    control: ControlUiState,
    healthConnect: HealthConnectState,
    healthConnectLocalError: String?,
    controllerReady: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onIncrease: () -> Unit,
    onDecrease: () -> Unit,
    onConfirmPhysicalStop: () -> Unit,
    onRequestHealthConnectPermissions: () -> Unit,
    onOpenHealthConnect: () -> Unit,
    onInstallHealthConnect: () -> Unit,
    onRetryHealthConnect: () -> Unit,
    onUnlinkHealthConnect: () -> Unit,
    onDisconnect: () -> Unit,
) {
    var confirmingStart by rememberSaveable(gatt.sessionId) { mutableStateOf(false) }
    var confirmingPhysicalStop by rememberSaveable(gatt.sessionId) { mutableStateOf(false) }
    val authoritativeRunning = treadmill.machineStatusRunState == TreadmillRunState.RUNNING
    val runningConfirmed = authoritativeRunning || control.runningControlRecovered
    val motionMayBeActive = control.emergencyStopVisible
    val policy = RemoteControlPolicy.derive(
        isConnected = gatt.isConnected,
        controllerReady = controllerReady,
        control = control,
        treadmill = treadmill,
    )
    val displayedSpeed = treadmill.speedKmh
        ?: if (motionMayBeActive && control.targetSpeedSynchronized) control.targetSpeedKmh else 0.0
    val status = when {
        control.activeOperation == ControlOperation.PREPARING -> "GETTING READY"
        control.activeOperation == ControlOperation.STARTING -> "STARTING"
        control.activeOperation == ControlOperation.CHANGING_SPEED -> "CHANGING SPEED"
        control.activeOperation == ControlOperation.STOPPING || control.stopAttemptCompleted -> "STOPPING"
        control.recoveryRequired && motionMayBeActive -> "MOTION MAY CONTINUE"
        control.runningControlRecovered -> "RUNNING · RECONNECTED"
        authoritativeRunning -> "RUNNING"
        treadmill.telemetryTimestampEpochMs == null -> "CHECKING TREADMILL"
        motionMayBeActive && !controllerReady -> "CONTROL PROFILE LOCKED"
        motionMayBeActive && !control.targetSpeedSynchronized -> "SYNCING RUNNING SPEED"
        motionMayBeActive -> "STARTING"
        else -> "STOPPED"
    }

    if (confirmingStart) {
        AlertDialog(
            onDismissRequest = { confirmingStart = false },
            title = { Text("Start at 1.0 km/h?") },
            text = {
                Text(
                    "The belt begins after its normal countdown. Be ready to walk and keep the treadmill's physical power switch within reach.",
                )
            },
            confirmButton = {
                Button(onClick = {
                    confirmingStart = false
                    onStart()
                }) { Text("START") }
            },
            dismissButton = {
                TextButton(onClick = { confirmingStart = false }) { Text("CANCEL") }
            },
        )
    }
    if (confirmingPhysicalStop) {
        AlertDialog(
            onDismissRequest = { confirmingPhysicalStop = false },
            title = { Text("Confirm the belt is stopped") },
            text = {
                Text(
                    "Only dismiss the warning after you have looked at the treadmill and confirmed the belt is physically stationary or its power is off.",
                )
            },
            confirmButton = {
                Button(onClick = {
                    confirmingPhysicalStop = false
                    onConfirmPhysicalStop()
                }) { Text("BELT IS PHYSICALLY STOPPED") }
            },
            dismissButton = {
                TextButton(onClick = { confirmingPhysicalStop = false }) { Text("KEEP WARNING") }
            },
        )
    }

    Column(Modifier.fillMaxSize()) {
        if (motionMayBeActive) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    status,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (runningConfirmed) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    fontWeight = FontWeight.Bold,
                )
                PrimaryTreadmillButton(
                    motionMayBeActive = true,
                    enabled = policy.canStop,
                    onStart = { confirmingStart = true },
                    onStop = onStop,
                )
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (!motionMayBeActive) {
                Text(
                    status,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (runningConfirmed) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    fontWeight = FontWeight.Bold,
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "%.1f".format(Locale.ROOT, displayedSpeed),
                    style = MaterialTheme.typography.displayLarge,
                    fontWeight = FontWeight.Black,
                )
                Text("km/h", style = MaterialTheme.typography.titleMedium)
                if (motionMayBeActive) {
                    Text(
                        when (control.activeOperation) {
                            ControlOperation.STARTING -> "Target 1.0 km/h"
                            ControlOperation.CHANGING_SPEED ->
                                "Target %.1f · changing…".format(Locale.ROOT, control.targetSpeedKmh)
                            else -> if (control.targetSpeedSynchronized) {
                                "Target %.1f km/h".format(Locale.ROOT, control.targetSpeedKmh)
                            } else {
                                "Reading current speed…"
                            }
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (!motionMayBeActive) {
                PrimaryTreadmillButton(
                    motionMayBeActive = false,
                    enabled = policy.canStart,
                    onStart = { confirmingStart = true },
                    onStop = onStop,
                )
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                SpeedStepButton(
                    label = "− 0.5",
                    contentDescription = "Decrease speed from %.1f to %.1f kilometres per hour".format(
                        Locale.ROOT,
                        control.targetSpeedKmh,
                        (control.targetSpeedKmh - 0.5).coerceAtLeast(1.0),
                    ),
                    enabled = policy.canDecrease,
                    modifier = Modifier.weight(1f),
                    onClick = onDecrease,
                )
                SpeedStepButton(
                    label = "+ 0.5",
                    contentDescription = "Increase speed from %.1f to %.1f kilometres per hour".format(
                        Locale.ROOT,
                        control.targetSpeedKmh,
                        (control.targetSpeedKmh + 0.5).coerceAtMost(6.0),
                    ),
                    enabled = policy.canIncrease,
                    modifier = Modifier.weight(1f),
                    onClick = onIncrease,
                )
            }

            LocalSessionStatsCard(localSessionStats)

            if (!motionMayBeActive) {
                HealthConnectCard(
                    state = healthConnect,
                    localError = healthConnectLocalError,
                    onRequestPermissions = onRequestHealthConnectPermissions,
                    onOpenHealthConnect = onOpenHealthConnect,
                    onInstallOrUpdate = onInstallHealthConnect,
                    onRetry = onRetryHealthConnect,
                    onUnlink = onUnlinkHealthConnect,
                )
            }

            if (motionMayBeActive) {
                Text(
                    if (gatt.isConnected) {
                        "If Bluetooth does not stop the belt, use the treadmill's physical power switch."
                    } else {
                        "Bluetooth is disconnected. Use the treadmill's physical power switch now."
                    },
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodyMedium,
                )
                val physicalConfirmationAllowed = control.physicalStopConfirmationAllowed ||
                    gatt.connectionState == GattConnectionState.DISCONNECTED ||
                    gatt.connectionState == GattConnectionState.ERROR
                if (physicalConfirmationAllowed) {
                    TextButton(onClick = { confirmingPhysicalStop = true }) {
                        Text("I HAVE PHYSICALLY CONFIRMED IT IS STOPPED")
                    }
                } else {
                    Text(
                        "Physical confirmation unlocks after STOP is accepted or Bluetooth disconnects.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                control.lastMessage,
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (control.recoveryRequired && !motionMayBeActive) {
                OutlinedButton(onClick = onDisconnect) { Text("DISCONNECT TO RESET") }
            }
        }
    }
}

/*
 * The sole STOP is deliberately pinned inside the main controller above the scrollable speed,
 * statistics and Health Connect content. This keeps it central without reviving the rejected
 * full-width warning header, and it remains immediately reachable on short landscape screens.
 */
@Composable
private fun PrimaryTreadmillButton(
    motionMayBeActive: Boolean,
    enabled: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
) {
    Button(
        onClick = if (motionMayBeActive) onStop else onStart,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .height(72.dp)
            .semantics {
                contentDescription = if (motionMayBeActive) {
                    "Stop treadmill"
                } else {
                    "Start treadmill at 1.0 kilometres per hour"
                }
            },
        colors = ButtonDefaults.buttonColors(
            containerColor = if (motionMayBeActive) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.primary
            },
        ),
    ) {
        Text(
            if (motionMayBeActive) "STOP TREADMILL" else "START AT 1.0 KM/H",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Black,
        )
    }
}

@Composable
private fun LocalSessionStatsCard(stats: LocalSessionStats) {
    val explanation = when (stats.phase) {
        SessionPhase.NOT_STARTED -> "Starts when the treadmill reports Running"
        SessionPhase.RUNNING -> "Updating from observed speed"
        SessionPhase.PAUSED -> "Paused; totals retained"
        SessionPhase.COMPLETED -> "Last completed session"
        SessionPhase.INTERRUPTED -> "Connection ended; estimate frozen"
    }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                LocalMetric(
                    label = "SESSION TIME",
                    value = formatLocalDuration(stats.elapsedMillis),
                    modifier = Modifier.weight(1f),
                )
                LocalMetric(
                    label = "MEASURED STEPS",
                    value = stats.measuredSteps?.toString() ?: "—",
                    modifier = Modifier.weight(1f),
                )
            }
            LocalMetric(
                label = if (stats.treadmillDistanceKm != null) {
                    "TREADMILL DISTANCE"
                } else {
                    "EST. DISTANCE"
                },
                value = "%.2f km".format(
                    Locale.ROOT,
                    stats.treadmillDistanceKm ?: stats.distanceKm,
                ),
            )
            Text(
                if (stats.measuredSteps != null || stats.treadmillDistanceKm != null) {
                    "$explanation · steps and available distance measured by treadmill"
                } else {
                    "$explanation · distance calculated on this phone"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HealthConnectCard(
    state: HealthConnectState,
    localError: String?,
    onRequestPermissions: () -> Unit,
    onOpenHealthConnect: () -> Unit,
    onInstallOrUpdate: () -> Unit,
    onRetry: () -> Unit,
    onUnlink: () -> Unit,
) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("HEALTH CONNECT", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            Text(
                when {
                    state.availability == HealthConnectAvailability.UNAVAILABLE ->
                        "Health Connect is unavailable on this Android version or device."
                    state.availability == HealthConnectAvailability.INSTALL_OR_UPDATE_REQUIRED ->
                        "Install or update Health Connect to save completed walks."
                    state.syncEnabled && state.permissionsGranted ->
                        "Connected. After a confirmed STOP, the app saves the walking workout, treadmill-measured steps, and validated treadmill distance."
                    else ->
                        "Optional: save completed walks, measured steps, and distance. This app requests write access only."
                },
                style = MaterialTheme.typography.bodyMedium,
            )

            (localError ?: state.message)?.let { message ->
                Text(
                    message,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = if (state.operation == HealthConnectOperation.ERROR || localError != null) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (state.availability) {
                    HealthConnectAvailability.UNAVAILABLE -> Unit
                    HealthConnectAvailability.INSTALL_OR_UPDATE_REQUIRED -> {
                        Button(onClick = onInstallOrUpdate) { Text("INSTALL / UPDATE") }
                    }
                    HealthConnectAvailability.AVAILABLE -> {
                        if (!state.syncEnabled || !state.permissionsGranted) {
                            Button(onClick = onRequestPermissions) { Text("CONNECT") }
                        } else {
                            OutlinedButton(onClick = onOpenHealthConnect) { Text("MANAGE DATA") }
                            TextButton(onClick = onUnlink) { Text("UNLINK") }
                        }
                    }
                }
                if ((state.pendingWorkoutId != null || state.operation == HealthConnectOperation.ERROR) &&
                    state.operation != HealthConnectOperation.SYNCING
                ) {
                    OutlinedButton(onClick = onRetry) { Text("RETRY SAVE") }
                }
            }
            Text(
                "No health history is read. Treadmill controls work without Health Connect.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LocalMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SpeedStepButton(
    label: String,
    contentDescription: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .height(88.dp)
            .semantics { this.contentDescription = contentDescription },
        shape = RoundedCornerShape(22.dp),
    ) {
        Text(label, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
    }
}


@Composable
private fun PacketLogScreen(
    logs: List<BleLogEntry>,
    canExportReport: Boolean,
    onClear: () -> Unit,
    onExportLog: () -> Unit,
    onExportReport: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Live packet console", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text("${logs.size} timestamped operation${if (logs.size == 1) "" else "s"}")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onClear) { Text("CLEAR LOG") }
                OutlinedButton(onClick = onExportLog) { Text("EXPORT LOG") }
                Button(onClick = onExportReport, enabled = canExportReport) { Text("EXPORT COMPLETE REPORT") }
            }
        }
        HorizontalDivider()
        if (logs.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("No packets recorded yet") }
        } else {
            LazyColumn(
                reverseLayout = true,
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(logs.asReversed(), key = { it.id }) { LogEntryCard(it) }
            }
        }
    }
}

@Composable
private fun LogEntryCard(entry: BleLogEntry) {
    val accent = when (entry.direction) {
        PacketDirection.TX -> MaterialTheme.colorScheme.tertiary
        PacketDirection.RX -> MaterialTheme.colorScheme.primary
        PacketDirection.LOCAL -> MaterialTheme.colorScheme.secondary
    }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(entry.direction.name, color = accent, fontWeight = FontWeight.Black)
                Spacer(Modifier.width(8.dp))
                Text(entry.formattedTime, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.width(8.dp))
                Text(entry.operation, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                entry.status?.let { Text("status $it", style = MaterialTheme.typography.labelSmall) }
            }
            entry.serviceUuid?.let { Text("S $it", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall) }
            entry.characteristicUuid?.let { Text("C $it", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall) }
            entry.bytesHex?.let { LabelledMonospace("HEX", it) }
            entry.decimalBytes?.let { LabelledMonospace("DEC", it) }
            entry.ascii?.let { LabelledMonospace("ASCII", it) }
            entry.parsedValue?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun EmptyConnectionState(gatt: GattState, onDisconnect: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                when (gatt.connectionState) {
                    GattConnectionState.CONNECTING -> "Connecting"
                    GattConnectionState.ERROR -> "Connection failed"
                    else -> "No GATT connection"
                },
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(gatt.statusMessage)
            if (gatt.connectionState == GattConnectionState.CONNECTING) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (gatt.connectionState != GattConnectionState.DISCONNECTED) {
                OutlinedButton(onClick = onDisconnect) { Text("DISCONNECT") }
            }
            Text("Return to Scan to select a device.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun LabelledMonospace(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodySmall,
            overflow = TextOverflow.Visible,
        )
    }
}

private fun friendlyUuidName(uuid: String): String = when (uuid.lowercase(Locale.ROOT)) {
    FtmsUuids.SERVICE -> "Fitness Machine Service (FTMS)"
    FtmsUuids.FITNESS_MACHINE_FEATURE -> "Fitness Machine Feature"
    FtmsUuids.TREADMILL_DATA -> "Treadmill Data"
    FtmsUuids.SUPPORTED_SPEED_RANGE -> "Supported Speed Range"
    FtmsUuids.CONTROL_POINT -> "Fitness Machine Control Point"
    FtmsUuids.FITNESS_MACHINE_STATUS -> "Fitness Machine Status"
    FtmsUuids.TRAINING_STATUS -> "Training Status"
    "00001800-0000-1000-8000-00805f9b34fb" -> "Generic Access"
    "00001801-0000-1000-8000-00805f9b34fb" -> "Generic Attribute"
    "0000180a-0000-1000-8000-00805f9b34fb" -> "Device Information"
    "0000180f-0000-1000-8000-00805f9b34fb" -> "Battery Service"
    "00002a00-0000-1000-8000-00805f9b34fb" -> "Device Name"
    "00002a19-0000-1000-8000-00805f9b34fb" -> "Battery Level"
    "00002a24-0000-1000-8000-00805f9b34fb" -> "Model Number"
    "00002a25-0000-1000-8000-00805f9b34fb" -> "Serial Number"
    "00002a26-0000-1000-8000-00805f9b34fb" -> "Firmware Revision"
    "00002a27-0000-1000-8000-00805f9b34fb" -> "Hardware Revision"
    "00002a28-0000-1000-8000-00805f9b34fb" -> "Software Revision"
    "00002a29-0000-1000-8000-00805f9b34fb" -> "Manufacturer Name"
    "00002902-0000-1000-8000-00805f9b34fb" -> "Client Characteristic Configuration"
    else -> if (uuid.startsWith("0000") && uuid.endsWith("-0000-1000-8000-00805f9b34fb")) {
        "Bluetooth SIG 0x${uuid.substring(4, 8).uppercase(Locale.ROOT)}"
    } else {
        "Vendor-specific UUID"
    }
}

private fun formatLocalDuration(elapsedMillis: Long): String {
    val totalSeconds = elapsedMillis.coerceAtLeast(0L) / 1_000L
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%d:%02d:%02d".format(Locale.ROOT, hours, minutes, seconds)
    } else {
        "%02d:%02d".format(Locale.ROOT, minutes, seconds)
    }
}
