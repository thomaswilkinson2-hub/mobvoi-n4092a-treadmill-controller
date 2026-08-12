package uk.co.tomwilkinson.mobvoiinspector.protocol

import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.roundToInt

object FtmsParser {
    fun parseFitnessMachineFeatures(value: ByteArray): FitnessMachineFeatures {
        require(value.size >= 8) { "Fitness Machine Feature requires 8 bytes; received ${value.size}." }
        val machineBits = value.uInt32Le(0)
        val targetBits = value.uInt32Le(4)
        return FitnessMachineFeatures(
            machineFeaturesBits = machineBits,
            targetSettingFeaturesBits = targetBits,
            machineFeatures = featureNames(machineBits, MACHINE_FEATURE_NAMES),
            targetSettingFeatures = featureNames(targetBits, TARGET_FEATURE_NAMES),
        )
    }

    fun parseSupportedSpeedRange(value: ByteArray): SupportedSpeedRange {
        require(value.size >= 6) { "Supported Speed Range requires 6 bytes; received ${value.size}." }
        return SupportedSpeedRange(
            minimumKmh = value.uInt16Le(0) / 100.0,
            maximumKmh = value.uInt16Le(2) / 100.0,
            incrementKmh = value.uInt16Le(4) / 100.0,
        )
    }

    fun parseTreadmillData(
        value: ByteArray,
        verifiedN4092a: Boolean = false,
    ): TreadmillData {
        require(value.size >= 2) { "Treadmill Data requires at least a 2-byte flags field." }
        val flags = value.uInt16Le(0)
        val cursor = LittleEndianCursor(value, 2)

        // FTMS uses an inverted presence flag here: bit 0 means instantaneous speed is omitted.
        val speed = if (flags and FLAG_MORE_DATA == 0) cursor.u16() / 100.0 else null
        val averageSpeed = if (flags and FLAG_AVERAGE_SPEED != 0) cursor.u16() / 100.0 else null
        val totalDistance = if (flags and FLAG_TOTAL_DISTANCE != 0) cursor.u24() / 1000.0 else null

        var inclination: Double? = null
        var rampAngle: Double? = null
        if (flags and FLAG_INCLINATION_AND_RAMP != 0) {
            inclination = cursor.s16OrNull()?.div(10.0)
            rampAngle = cursor.s16OrNull()?.div(10.0)
        }

        var positiveElevation: Double? = null
        var negativeElevation: Double? = null
        if (flags and FLAG_ELEVATION_GAIN != 0) {
            positiveElevation = cursor.u16() / 10.0
            negativeElevation = cursor.u16() / 10.0
        }

        val instantaneousPace = if (flags and FLAG_INSTANTANEOUS_PACE != 0) cursor.u16() else null
        val averagePace = if (flags and FLAG_AVERAGE_PACE != 0) cursor.u16() else null

        var totalEnergy: Int? = null
        var energyPerHour: Int? = null
        var energyPerMinute: Int? = null
        if (flags and FLAG_EXPENDED_ENERGY != 0) {
            totalEnergy = cursor.u16().takeUnless { it == 0xFFFF }
            energyPerHour = cursor.u16().takeUnless { it == 0xFFFF }
            energyPerMinute = cursor.u8().takeUnless { it == 0xFF }
        }

        val heartRate = if (flags and FLAG_HEART_RATE != 0) cursor.u8() else null
        val metabolicEquivalent = if (flags and FLAG_METABOLIC_EQUIVALENT != 0) cursor.u8() / 10.0 else null
        val elapsedTime = if (flags and FLAG_ELAPSED_TIME != 0) cursor.u16() else null
        val remainingTime = if (flags and FLAG_REMAINING_TIME != 0) cursor.u16() else null

        var forceOnBelt: Int? = null
        var powerOutput: Int? = null
        if (flags and FLAG_FORCE_AND_POWER != 0) {
            forceOnBelt = cursor.s16OrNull()
            powerOutput = cursor.s16OrNull()
        }

        // The captured N4092A sets reserved flag bit 13 and appends a UInt16 LE step
        // counter plus one still-unknown byte. Never infer this layout from the reserved
        // bit alone: decoding is enabled only after the repository verifies the exact
        // controller fingerprint, and only for the observed three-byte extension.
        val n4092aRawStepCount = if (
            verifiedN4092a &&
            flags and FLAG_N4092A_VENDOR_EXTENSION != 0 &&
            cursor.remaining == N4092A_VENDOR_EXTENSION_LENGTH
        ) {
            cursor.u16().also { cursor.u8() }
        } else {
            null
        }

        return TreadmillData(
            flags = flags,
            instantaneousSpeedKmh = speed,
            averageSpeedKmh = averageSpeed,
            totalDistanceKm = totalDistance,
            inclinationPercent = inclination,
            rampAngleDegrees = rampAngle,
            positiveElevationGainMetres = positiveElevation,
            negativeElevationGainMetres = negativeElevation,
            instantaneousPaceRaw = instantaneousPace,
            averagePaceRaw = averagePace,
            totalEnergyKcal = totalEnergy,
            energyPerHourKcal = energyPerHour,
            energyPerMinuteKcal = energyPerMinute,
            heartRateBpm = heartRate,
            metabolicEquivalent = metabolicEquivalent,
            elapsedSeconds = elapsedTime,
            remainingSeconds = remainingTime,
            forceOnBeltNewtons = forceOnBelt,
            powerOutputWatts = powerOutput,
            n4092aRawStepCount = n4092aRawStepCount,
        )
    }

    fun parseControlPointResponse(value: ByteArray): FtmsControlPointResponse {
        require(value.size >= 3) { "FTMS Control Point response requires 3 bytes." }
        require(value.u8(0) == FtmsControlOpcode.RESPONSE_CODE) {
            "Expected response opcode 0x80; received 0x${value.u8(0).toString(16)}."
        }
        return FtmsControlPointResponse(
            requestOpcode = value.u8(1),
            resultCode = value.u8(2),
        )
    }

    fun describeStatus(value: ByteArray): String {
        if (value.isEmpty()) return "Empty Fitness Machine Status"
        val opcode = value.u8(0)
        val name = STATUS_NAMES[opcode] ?: "Unknown status"
        val parameters = if (value.size > 1) value.copyOfRange(1, value.size).joinToString(" ") {
            "%02X".format(it.toInt() and 0xFF)
        } else null
        return if (parameters == null) name else "$name (parameters: $parameters)"
    }

    fun describeTrainingStatus(value: ByteArray): String {
        if (value.size < 2) return "Training Status (${value.size} byte packet)"
        val status = value.u8(1)
        return TRAINING_STATUS_NAMES[status] ?: "Training status 0x${status.toString(16).padStart(2, '0')}"
    }

    fun stateFrom(data: TreadmillData, previous: TreadmillState = TreadmillState()): TreadmillState = previous.copy(
        speedKmh = data.instantaneousSpeedKmh ?: previous.speedKmh,
        averageSpeedKmh = data.averageSpeedKmh ?: previous.averageSpeedKmh,
        elapsedSeconds = data.elapsedSeconds ?: previous.elapsedSeconds,
        distanceKm = data.totalDistanceKm ?: previous.distanceKm,
        caloriesKcal = data.totalEnergyKcal ?: previous.caloriesKcal,
        heartRateBpm = data.heartRateBpm ?: previous.heartRateBpm,
        n4092aRawStepCount = data.n4092aRawStepCount ?: previous.n4092aRawStepCount,
        // The captured N4092A reports its target speed during the countdown, about
        // 3.5 seconds before its authoritative 2ADA Started status. Telemetry therefore
        // records possible motion but never promotes the controller to RUNNING by itself.
        motionDetected = data.instantaneousSpeedKmh?.let { it > 0.0 } ?: previous.motionDetected,
        runState = if (data.instantaneousSpeedKmh == 0.0 && previous.runState == TreadmillRunState.UNKNOWN) {
            TreadmillRunState.STANDBY
        } else {
            previous.runState
        },
    )

    private fun featureNames(bits: UInt, names: Map<Int, String>): Set<String> = buildSet {
        names.forEach { (bit, name) -> if (bits and (1u shl bit) != 0u) add(name) }
    }

    private const val FLAG_MORE_DATA = 1 shl 0
    private const val FLAG_AVERAGE_SPEED = 1 shl 1
    private const val FLAG_TOTAL_DISTANCE = 1 shl 2
    private const val FLAG_INCLINATION_AND_RAMP = 1 shl 3
    private const val FLAG_ELEVATION_GAIN = 1 shl 4
    private const val FLAG_INSTANTANEOUS_PACE = 1 shl 5
    private const val FLAG_AVERAGE_PACE = 1 shl 6
    private const val FLAG_EXPENDED_ENERGY = 1 shl 7
    private const val FLAG_HEART_RATE = 1 shl 8
    private const val FLAG_METABOLIC_EQUIVALENT = 1 shl 9
    private const val FLAG_ELAPSED_TIME = 1 shl 10
    private const val FLAG_REMAINING_TIME = 1 shl 11
    private const val FLAG_FORCE_AND_POWER = 1 shl 12
    private const val FLAG_N4092A_VENDOR_EXTENSION = 1 shl 13
    private const val N4092A_VENDOR_EXTENSION_LENGTH = 3

    private val MACHINE_FEATURE_NAMES = mapOf(
        0 to "Average Speed",
        1 to "Cadence",
        2 to "Total Distance",
        3 to "Inclination",
        4 to "Elevation Gain",
        5 to "Pace",
        6 to "Step Count",
        7 to "Resistance Level",
        8 to "Stride Count",
        9 to "Expended Energy",
        10 to "Heart Rate Measurement",
        11 to "Metabolic Equivalent",
        12 to "Elapsed Time",
        13 to "Remaining Time",
        14 to "Power Measurement",
        15 to "Force on Belt and Power Output",
        16 to "User Data Retention",
    )

    private val TARGET_FEATURE_NAMES = mapOf(
        0 to "Speed Target Setting",
        1 to "Inclination Target Setting",
        2 to "Resistance Target Setting",
        3 to "Power Target Setting",
        4 to "Heart Rate Target Setting",
        5 to "Targeted Expended Energy",
        6 to "Targeted Step Count",
        7 to "Targeted Stride Count",
        8 to "Targeted Distance",
        9 to "Targeted Training Time",
        10 to "Targeted Time in Two Heart Rate Zones",
        11 to "Targeted Time in Three Heart Rate Zones",
        12 to "Targeted Time in Five Heart Rate Zones",
        13 to "Indoor Bike Simulation Parameters",
        14 to "Wheel Circumference Configuration",
        15 to "Spin Down Control",
        16 to "Targeted Cadence",
    )

    private val STATUS_NAMES = mapOf(
        0x01 to "Reset",
        0x02 to "Fitness machine stopped or paused by user",
        0x03 to "Fitness machine stopped by safety key",
        0x04 to "Fitness machine started or resumed by user",
        0x05 to "Target speed changed",
        0x06 to "Target inclination changed",
        0x07 to "Target resistance level changed",
        0x08 to "Target power changed",
        0x09 to "Target heart rate changed",
        0x0A to "Targeted expended energy changed",
        0x0B to "Targeted number of steps changed",
        0x0C to "Targeted number of strides changed",
        0x0D to "Targeted distance changed",
        0x0E to "Targeted training time changed",
        0x0F to "Targeted time in two heart rate zones changed",
        0x10 to "Targeted time in three heart rate zones changed",
        0x11 to "Targeted time in five heart rate zones changed",
        0x12 to "Indoor bike simulation parameters changed",
        0x13 to "Wheel circumference changed",
        0x14 to "Spin down status",
        0x15 to "Targeted cadence changed",
        0xFF to "Control permission lost",
    )

    private val TRAINING_STATUS_NAMES = mapOf(
        0x00 to "Other",
        0x01 to "Idle",
        0x02 to "Warming up",
        0x03 to "Low intensity interval",
        0x04 to "High intensity interval",
        0x05 to "Recovery interval",
        0x06 to "Isometric",
        0x07 to "Heart-rate control",
        0x08 to "Fitness test",
        0x09 to "Speed outside control region (low)",
        0x0A to "Speed outside control region (high)",
        0x0B to "Cool down",
        0x0C to "Watt control",
        0x0D to "Manual mode",
        0x0E to "Pre-workout",
        0x0F to "Post-workout",
    )
}

object FtmsCommands {
    const val HARD_MINIMUM_SPEED_KMH = 1.0
    const val HARD_MAXIMUM_SPEED_KMH = 6.0

    fun requestControl(): ByteArray = byteArrayOf(FtmsControlOpcode.REQUEST_CONTROL.toByte())

    fun startOrResume(): ByteArray = byteArrayOf(FtmsControlOpcode.START_OR_RESUME.toByte())

    fun stop(): ByteArray = byteArrayOf(FtmsControlOpcode.STOP_OR_PAUSE.toByte(), 0x01)

    fun setTargetSpeed(kmh: Double): ByteArray {
        require(kmh.isFinite()) { "Speed must be a finite number." }
        require(kmh in HARD_MINIMUM_SPEED_KMH..HARD_MAXIMUM_SPEED_KMH) {
            "Speed must be between 1.0 and 6.0 km/h."
        }
        require(kotlin.math.abs(kmh * 2.0 - (kmh * 2.0).roundToInt()) < 0.0001) {
            "Speed changes must use 0.5 km/h increments."
        }
        val hundredthsKmh = (kmh * 100.0).roundToInt()
        return byteArrayOf(
            FtmsControlOpcode.SET_TARGET_SPEED.toByte(),
            (hundredthsKmh and 0xFF).toByte(),
            ((hundredthsKmh ushr 8) and 0xFF).toByte(),
        )
    }
}

object KnownGattParser {
    fun describe(characteristicUuid: String, value: ByteArray): String? = runCatching {
        when (characteristicUuid.lowercase(Locale.ROOT)) {
            FtmsUuids.FITNESS_MACHINE_FEATURE -> {
                val features = FtmsParser.parseFitnessMachineFeatures(value)
                "Machine features: ${features.machineFeatures.ifEmpty { setOf("none declared") }.joinToString()}; " +
                    "target settings: ${features.targetSettingFeatures.ifEmpty { setOf("none declared") }.joinToString()}"
            }

            FtmsUuids.SUPPORTED_SPEED_RANGE -> {
                val range = FtmsParser.parseSupportedSpeedRange(value)
                "Speed range %.2f–%.2f km/h; increment %.2f km/h".format(
                    Locale.ROOT,
                    range.minimumKmh,
                    range.maximumKmh,
                    range.incrementKmh,
                )
            }

            FtmsUuids.TREADMILL_DATA -> {
                val data = FtmsParser.parseTreadmillData(value)
                buildList {
                    data.instantaneousSpeedKmh?.let { add("speed=%.2f km/h".format(Locale.ROOT, it)) }
                    data.elapsedSeconds?.let { add("time=${it}s") }
                    data.totalDistanceKm?.let { add("distance=%.3f km".format(Locale.ROOT, it)) }
                    data.totalEnergyKcal?.let { add("energy=$it kcal") }
                    data.heartRateBpm?.let { add("heartRate=$it bpm") }
                }.joinToString().ifEmpty { "Treadmill Data flags=0x${data.flags.toString(16)}" }
            }

            FtmsUuids.CONTROL_POINT -> {
                if (value.firstOrNull()?.toInt()?.and(0xFF) == FtmsControlOpcode.RESPONSE_CODE) {
                    val response = FtmsParser.parseControlPointResponse(value)
                    "Control response for opcode 0x${response.requestOpcode.toString(16).padStart(2, '0')}: ${response.resultLabel}"
                } else {
                    "FTMS Control Point command"
                }
            }

            FtmsUuids.FITNESS_MACHINE_STATUS -> FtmsParser.describeStatus(value)
            FtmsUuids.TRAINING_STATUS -> FtmsParser.describeTrainingStatus(value)
            DEVICE_NAME_UUID,
            MANUFACTURER_NAME_UUID,
            MODEL_NUMBER_UUID,
            SERIAL_NUMBER_UUID,
            HARDWARE_REVISION_UUID,
            FIRMWARE_REVISION_UUID,
            SOFTWARE_REVISION_UUID,
            -> value.toString(StandardCharsets.UTF_8).trimEnd('\u0000')

            BATTERY_LEVEL_UUID -> value.firstOrNull()?.let { "${it.toInt() and 0xFF}%" }
            else -> null
        }
    }.getOrElse { "Parse error: ${it.message}" }

    private const val DEVICE_NAME_UUID = "00002a00-0000-1000-8000-00805f9b34fb"
    private const val MANUFACTURER_NAME_UUID = "00002a29-0000-1000-8000-00805f9b34fb"
    private const val MODEL_NUMBER_UUID = "00002a24-0000-1000-8000-00805f9b34fb"
    private const val SERIAL_NUMBER_UUID = "00002a25-0000-1000-8000-00805f9b34fb"
    private const val HARDWARE_REVISION_UUID = "00002a27-0000-1000-8000-00805f9b34fb"
    private const val FIRMWARE_REVISION_UUID = "00002a26-0000-1000-8000-00805f9b34fb"
    private const val SOFTWARE_REVISION_UUID = "00002a28-0000-1000-8000-00805f9b34fb"
    private const val BATTERY_LEVEL_UUID = "00002a19-0000-1000-8000-00805f9b34fb"
}

private class LittleEndianCursor(
    private val bytes: ByteArray,
    private var offset: Int,
) {
    val remaining: Int
        get() = bytes.size - offset

    fun u8(): Int {
        requireAvailable(1)
        return bytes[offset++].toInt() and 0xFF
    }

    fun u16(): Int {
        requireAvailable(2)
        val value = bytes.uInt16Le(offset)
        offset += 2
        return value
    }

    fun s16(): Int {
        val value = u16()
        return if (value and 0x8000 != 0) value - 0x10000 else value
    }

    fun s16OrNull(): Int? {
        val raw = u16()
        if (raw == 0x7FFF) return null
        return if (raw and 0x8000 != 0) raw - 0x10000 else raw
    }

    fun u24(): Int {
        requireAvailable(3)
        val value = (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16)
        offset += 3
        return value
    }

    private fun requireAvailable(count: Int) {
        require(offset + count <= bytes.size) {
            "Packet ended at byte $offset; $count more byte(s) required (size=${bytes.size})."
        }
    }
}

private fun ByteArray.u8(offset: Int): Int = this[offset].toInt() and 0xFF

private fun ByteArray.uInt16Le(offset: Int): Int {
    require(offset + 2 <= size)
    return u8(offset) or (u8(offset + 1) shl 8)
}

private fun ByteArray.uInt32Le(offset: Int): UInt {
    require(offset + 4 <= size)
    return u8(offset).toUInt() or
        (u8(offset + 1).toUInt() shl 8) or
        (u8(offset + 2).toUInt() shl 16) or
        (u8(offset + 3).toUInt() shl 24)
}
