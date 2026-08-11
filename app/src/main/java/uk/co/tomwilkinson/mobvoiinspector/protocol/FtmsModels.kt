package uk.co.tomwilkinson.mobvoiinspector.protocol

data class FitnessMachineFeatures(
    val machineFeaturesBits: UInt,
    val targetSettingFeaturesBits: UInt,
    val machineFeatures: Set<String>,
    val targetSettingFeatures: Set<String>,
) {
    val supportsTargetSpeed: Boolean
        get() = targetSettingFeaturesBits and 0x1u != 0u
}

data class SupportedSpeedRange(
    val minimumKmh: Double,
    val maximumKmh: Double,
    val incrementKmh: Double,
)

data class TreadmillData(
    val flags: Int,
    val instantaneousSpeedKmh: Double? = null,
    val averageSpeedKmh: Double? = null,
    val totalDistanceKm: Double? = null,
    val inclinationPercent: Double? = null,
    val rampAngleDegrees: Double? = null,
    val positiveElevationGainMetres: Double? = null,
    val negativeElevationGainMetres: Double? = null,
    val instantaneousPaceRaw: Int? = null,
    val averagePaceRaw: Int? = null,
    val totalEnergyKcal: Int? = null,
    val energyPerHourKcal: Int? = null,
    val energyPerMinuteKcal: Int? = null,
    val heartRateBpm: Int? = null,
    val metabolicEquivalent: Double? = null,
    val elapsedSeconds: Int? = null,
    val remainingSeconds: Int? = null,
    val forceOnBeltNewtons: Int? = null,
    val powerOutputWatts: Int? = null,
)

data class FtmsControlPointResponse(
    val requestOpcode: Int,
    val resultCode: Int,
) {
    val successful: Boolean
        get() = resultCode == FtmsResultCode.SUCCESS

    val resultLabel: String
        get() = when (resultCode) {
            FtmsResultCode.SUCCESS -> "Success"
            FtmsResultCode.OPCODE_NOT_SUPPORTED -> "Opcode not supported"
            FtmsResultCode.INVALID_PARAMETER -> "Invalid parameter"
            FtmsResultCode.OPERATION_FAILED -> "Operation failed"
            FtmsResultCode.CONTROL_NOT_PERMITTED -> "Control not permitted"
            else -> "Unknown result 0x${resultCode.toString(16).padStart(2, '0')}"
        }
}
