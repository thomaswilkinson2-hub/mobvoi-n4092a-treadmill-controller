package uk.co.tomwilkinson.mobvoiinspector.data

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import uk.co.tomwilkinson.mobvoiinspector.BuildConfig
import uk.co.tomwilkinson.mobvoiinspector.ble.AdvertisementSnapshot
import uk.co.tomwilkinson.mobvoiinspector.ble.AdvertisementObservation
import uk.co.tomwilkinson.mobvoiinspector.ble.BleLogEntry
import uk.co.tomwilkinson.mobvoiinspector.ble.GattState
import uk.co.tomwilkinson.mobvoiinspector.ble.PacketDirection
import uk.co.tomwilkinson.mobvoiinspector.protocol.ProtocolAnalysis
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class ExportedBleFile(
    val file: File,
    val uri: Uri,
    val mimeType: String = "application/json",
)

object BleReportExporter {
    fun exportCompleteReport(
        context: Context,
        advertisements: List<AdvertisementSnapshot>,
        advertisementObservations: List<AdvertisementObservation>,
        gatt: GattState,
        logs: List<BleLogEntry>,
        protocol: ProtocolAnalysis,
    ): ExportedBleFile {
        val selectedAdvertisement = advertisements.firstOrNull { it.address == gatt.deviceAddress }
        val root = JSONObject().apply {
            put("schema", "uk.co.tomwilkinson.mobvoi-ble-report")
            put("schemaVersion", 1)
            put("generatedAt", Instant.now().toString())
            put("app", JSONObject().apply {
                put("applicationId", BuildConfig.APPLICATION_ID)
                put("versionName", BuildConfig.VERSION_NAME)
                put("versionCode", BuildConfig.VERSION_CODE)
            })
            put("device", JSONObject().apply {
                putNullable("name", gatt.deviceName ?: selectedAdvertisement?.name)
                putNullable("address", gatt.deviceAddress ?: selectedAdvertisement?.address)
                put("connectionState", gatt.connectionState.name)
                put("sessionId", gatt.sessionId)
                put("mtu", gatt.mtu)
                put("status", gatt.statusMessage)
                put("inspectionComplete", gatt.inspectionComplete)
            })
            put("deviceSummaries", JSONArray().apply {
                advertisements.forEach { put(it.toJson()) }
            })
            put("advertisements", JSONArray().apply {
                advertisementObservations.forEach { put(it.toJson()) }
            })
            put("services", JSONArray().apply {
                gatt.services.forEach { service ->
                    put(JSONObject().apply {
                        put("uuid", service.uuid)
                        put("type", if (service.type == 0) "primary" else "secondary")
                        put("characteristics", JSONArray().apply {
                            service.characteristics.forEach { characteristic ->
                                put(JSONObject().apply {
                                    put("uuid", characteristic.uuid)
                                    put("properties", JSONArray(characteristic.propertyLabels))
                                    put("propertiesBitmask", characteristic.properties)
                                    putNullable("lastValueHex", characteristic.valueHex)
                                    putNullable("parsedValue", characteristic.parsedValue)
                                    put("notificationOrIndicationEnabled", characteristic.notificationEnabled)
                                    putNullable("lastError", characteristic.lastError)
                                    put("descriptors", JSONArray().apply {
                                        characteristic.descriptors.forEach { descriptor ->
                                            put(JSONObject().apply {
                                                put("uuid", descriptor.uuid)
                                                putNullable("lastValueHex", descriptor.valueHex)
                                            })
                                        }
                                    })
                                })
                            }
                        })
                    })
                }
            })
            put("protocolAnalysis", protocol.toJson())
            put("inspection", JSONObject().apply {
                put("complete", gatt.inspectionComplete)
                put(
                    "failedOperationCount",
                    logs.count { (it.status != null && it.status != 0) || it.operation.contains("FAILED") },
                )
                put("note", "Complete means all planned safe reads/subscription attempts finished; individual failures remain listed in the log.")
            })
            put("reads", JSONArray(logs.filter { it.operation.contains("READ_RESPONSE") }.map { it.toJson() }))
            put(
                "notifications",
                JSONArray(logs.filter { it.operation == "NOTIFICATION_OR_INDICATION" }.map { it.toJson() }),
            )
            put(
                "writes",
                JSONArray(
                    logs.filter {
                        it.direction == PacketDirection.TX &&
                            (it.operation.contains("WRITE") || it.operation.startsWith("ENABLE_"))
                    }.map { it.toJson() },
                ),
            )
            put(
                "responses",
                JSONArray(
                    logs.filter {
                        it.direction == PacketDirection.RX &&
                            (it.operation.contains("ACKNOWLEDGEMENT") || it.operation == "NOTIFICATION_OR_INDICATION")
                    }.map { it.toJson() },
                ),
            )
            put("sessionLog", JSONArray(logs.map { it.toJson() }))
        }
        return writeJson(context, "mobvoi-ble-report", root)
    }

    fun exportPacketLog(context: Context, logs: List<BleLogEntry>): ExportedBleFile {
        val root = JSONObject().apply {
            put("schema", "uk.co.tomwilkinson.mobvoi-ble-packet-log")
            put("schemaVersion", 1)
            put("generatedAt", Instant.now().toString())
            put("entries", JSONArray(logs.map { it.toJson() }))
        }
        return writeJson(context, "mobvoi-ble-packet-log", root)
    }

    private fun writeJson(context: Context, prefix: String, json: JSONObject): ExportedBleFile {
        val directory = File(context.cacheDir, "ble-exports").apply { mkdirs() }
        val timestamp = FILE_TIME_FORMATTER.format(Instant.now())
        val file = File(directory, "$prefix-$timestamp.json")
        file.writeText(json.toString(2), Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.files", file)
        return ExportedBleFile(file, uri)
    }

    private fun AdvertisementSnapshot.toJson(): JSONObject = JSONObject().apply {
        put("name", name ?: JSONObject.NULL)
        put("address", address)
        put("rssi", rssi)
        put("connectable", connectable)
        put("likelyTreadmill", isLikelyTreadmill)
        put("serviceUuids", JSONArray(serviceUuids))
        put("manufacturerData", JSONObject().apply {
            manufacturerData.forEach { (companyId, hex) -> put("0x${companyId.toString(16).padStart(4, '0')}", hex) }
        })
        put("serviceData", JSONObject(serviceData))
        putNullable("rawAdvertisementHex", rawBytesHex)
        put("firstSeen", Instant.ofEpochMilli(firstSeenEpochMs).toString())
        put("lastSeen", Instant.ofEpochMilli(lastSeenEpochMs).toString())
        put("sightings", sightings)
    }

    private fun AdvertisementObservation.toJson(): JSONObject = JSONObject().apply {
        putNullable("name", name)
        put("address", address)
        put("rssi", rssi)
        put("connectable", connectable)
        put("serviceUuids", JSONArray(serviceUuids))
        put("manufacturerData", JSONObject().apply {
            manufacturerData.forEach { (companyId, hex) ->
                put("0x${companyId.toString(16).padStart(4, '0')}", hex)
            }
        })
        put("serviceData", JSONObject(serviceData))
        putNullable("rawAdvertisementHex", rawBytesHex)
        put("firstSeen", Instant.ofEpochMilli(firstSeenEpochMs).toString())
        put("lastSeen", Instant.ofEpochMilli(lastSeenEpochMs).toString())
        put("count", count)
    }

    private fun BleLogEntry.toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("timestamp", Instant.ofEpochMilli(timestampEpochMs).toString())
        put("direction", direction.name)
        put("operation", operation)
        putNullable("deviceAddress", deviceAddress)
        putNullable("serviceUuid", serviceUuid)
        putNullable("characteristicUuid", characteristicUuid)
        putNullable("descriptorUuid", descriptorUuid)
        putNullable("hex", bytesHex)
        putNullable("decimalBytes", decimalBytes)
        putNullable("ascii", ascii)
        putNullable("parsedValue", parsedValue)
        putNullable("gattStatus", status)
    }

    private fun ProtocolAnalysis.toJson(): JSONObject = JSONObject().apply {
        put("kind", kind.name)
        put("summary", summary)
        put("hasFtmsService", hasFtmsService)
        put("hasTreadmillTelemetry", hasTreadmillTelemetry)
        put("hasWritableControlPoint", hasWritableControlPoint)
        put("hasWriteWithoutResponseControlPoint", hasWriteWithoutResponseControlPoint)
        put("hasIndicatingControlPoint", hasIndicatingControlPoint)
        put("hasFitnessMachineStatus", hasFitnessMachineStatus)
        put("featureValueRead", featureValueRead)
        putNullable("supportsTargetSpeed", supportsTargetSpeed)
        putNullable("trainingStatusCode", trainingStatusCode)
        put("speedControlClaimed", speedControlClaimed)
        put("motorControlReady", motorControlReady)
        put("nonConformingRequestControlProbeReady", nonConformingRequestControlProbeReady)
        put("nonConformingMotorTestReady", nonConformingMotorTestReady)
        put("capturedN4092aControllerReady", capturedN4092aControllerReady)
        put("productionControllerReady", productionControllerReady)
        put("treadmillTelemetrySubscribed", treadmillTelemetrySubscribed)
        put("machineStatusSubscribed", machineStatusSubscribed)
        put("controlPointSubscribed", controlPointSubscribed)
        put("matchesCapturedN4092aFingerprint", matchesCapturedN4092aFingerprint)
        put("supportedSpeedRange", supportedSpeedRange?.let { range ->
            JSONObject().apply {
                put("minimumKmh", range.minimumKmh)
                put("maximumKmh", range.maximumKmh)
                put("incrementKmh", range.incrementKmh)
            }
        } ?: JSONObject.NULL)
        put("vendorSpecificServiceUuids", JSONArray(vendorSpecificServiceUuids))
        put("vendorSpecificCharacteristicUuids", JSONArray(vendorSpecificCharacteristicUuids))
        put(
            "evidenceCaveat",
            "Capability flags alone are not per-command proof. Use correlated Control Point indications plus fresh machine-status and telemetry evidence.",
        )
    }

    private fun JSONObject.putNullable(name: String, value: Any?) {
        put(name, value ?: JSONObject.NULL)
    }

    private val FILE_TIME_FORMATTER = DateTimeFormatter
        .ofPattern("yyyyMMdd-HHmmss")
        .withZone(ZoneId.systemDefault())
}
