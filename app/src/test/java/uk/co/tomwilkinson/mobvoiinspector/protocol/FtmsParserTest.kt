package uk.co.tomwilkinson.mobvoiinspector.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FtmsParserTest {
    @Test
    fun `fitness features parse two separate little endian bit fields`() {
        val parsed = FtmsParser.parseFitnessMachineFeatures(
            hex("24 16 00 00 01 00 00 00"),
        )

        assertEquals(0x00001624u, parsed.machineFeaturesBits)
        assertEquals(0x00000001u, parsed.targetSettingFeaturesBits)
        assertTrue("Total Distance" in parsed.machineFeatures)
        assertTrue("Pace" in parsed.machineFeatures)
        assertTrue("Expended Energy" in parsed.machineFeatures)
        assertTrue("Heart Rate Measurement" in parsed.machineFeatures)
        assertTrue("Elapsed Time" in parsed.machineFeatures)
        assertTrue(parsed.supportsTargetSpeed)
    }

    @Test
    fun `supported speed range uses hundredths of kilometres per hour`() {
        val parsed = FtmsParser.parseSupportedSpeedRange(hex("64 00 58 02 32 00"))

        assertEquals(1.0, parsed.minimumKmh, 0.0001)
        assertEquals(6.0, parsed.maximumKmh, 0.0001)
        assertEquals(0.5, parsed.incrementKmh, 0.0001)
    }

    @Test
    fun `complete treadmill record follows flag ordered field layout`() {
        val parsed = FtmsParser.parseTreadmillData(
            hex("84 05 FA 00 D2 04 00 7B 00 C8 01 08 82 2C 01"),
        )

        assertEquals(2.5, parsed.instantaneousSpeedKmh!!, 0.0001)
        assertEquals(1.234, parsed.totalDistanceKm!!, 0.0001)
        assertEquals(123, parsed.totalEnergyKcal)
        assertEquals(456, parsed.energyPerHourKcal)
        assertEquals(8, parsed.energyPerMinuteKcal)
        assertEquals(130, parsed.heartRateBpm)
        assertEquals(300, parsed.elapsedSeconds)
    }

    @Test
    fun `pace fields consume two bytes each`() {
        val parsed = FtmsParser.parseTreadmillData(
            // flags bits 5, 6 and 10; speed=1.00, instantaneous pace=300, average=400, time=30
            hex("60 04 64 00 2C 01 90 01 1E 00"),
        )

        assertEquals(300, parsed.instantaneousPaceRaw)
        assertEquals(400, parsed.averagePaceRaw)
        assertEquals(30, parsed.elapsedSeconds)
    }

    @Test
    fun `data not available sentinels become null`() {
        val parsed = FtmsParser.parseTreadmillData(
            // inclination/ramp, energy and force/power are all unavailable
            hex("88 10 64 00 FF 7F FF 7F FF FF FF FF FF FF 7F FF 7F"),
        )

        assertNull(parsed.inclinationPercent)
        assertNull(parsed.rampAngleDegrees)
        assertNull(parsed.totalEnergyKcal)
        assertNull(parsed.energyPerHourKcal)
        assertNull(parsed.energyPerMinuteKcal)
        assertNull(parsed.forceOnBeltNewtons)
        assertNull(parsed.powerOutputWatts)
    }

    @Test
    fun `verified N4092A extension decodes the measured raw step counter`() {
        val parsed = FtmsParser.parseTreadmillData(
            hex("84 24 64 00 12 00 00 01 00 00 00 00 42 00 35 00 00"),
            verifiedN4092a = true,
        )

        assertEquals(1.0, parsed.instantaneousSpeedKmh!!, 0.0001)
        assertEquals(0.018, parsed.totalDistanceKm!!, 0.0001)
        assertEquals(66, parsed.elapsedSeconds)
        assertEquals(53, parsed.n4092aRawStepCount)
    }

    @Test
    fun `N4092A extension remains opaque without explicit fingerprint verification`() {
        val parsed = FtmsParser.parseTreadmillData(
            hex("84 24 64 00 12 00 00 01 00 00 00 00 42 00 35 00 00"),
        )

        assertNull(parsed.n4092aRawStepCount)
    }

    @Test
    fun `reserved bit and exact extension length are both required for N4092A steps`() {
        val reservedBitMissing = FtmsParser.parseTreadmillData(
            hex("84 04 64 00 12 00 00 01 00 00 00 00 42 00 35 00 00"),
            verifiedN4092a = true,
        )
        val extensionLengthWrong = FtmsParser.parseTreadmillData(
            hex("84 24 64 00 12 00 00 01 00 00 00 00 42 00 35 00"),
            verifiedN4092a = true,
        )

        assertNull(reservedBitMissing.n4092aRawStepCount)
        assertNull(extensionLengthWrong.n4092aRawStepCount)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `truncated record is rejected rather than silently shifted`() {
        FtmsParser.parseTreadmillData(hex("84 05 FA 00 D2"))
    }

    @Test
    fun `control point result is correlated to request opcode`() {
        val parsed = FtmsParser.parseControlPointResponse(hex("80 02 01"))

        assertEquals(FtmsControlOpcode.SET_TARGET_SPEED, parsed.requestOpcode)
        assertTrue(parsed.successful)
        assertEquals("Success", parsed.resultLabel)
    }

    @Test
    fun `control point rejection is retained`() {
        val parsed = FtmsParser.parseControlPointResponse(hex("80 07 05"))

        assertFalse(parsed.successful)
        assertEquals("Control not permitted", parsed.resultLabel)
    }

    @Test
    fun `split treadmill data is accumulated until more data clears`() {
        val accumulator = FtmsTreadmillDataAccumulator()
        val first = FtmsParser.parseTreadmillData(hex("05 00 D2 04 00"))
        val second = FtmsParser.parseTreadmillData(hex("00 04 FA 00 2C 01"))

        assertNull(accumulator.accept(first))
        val complete = accumulator.accept(second)!!
        assertEquals(2.5, complete.instantaneousSpeedKmh!!, 0.0001)
        assertEquals(1.234, complete.totalDistanceKm!!, 0.0001)
        assertEquals(300, complete.elapsedSeconds)
    }

    @Test
    fun `zero speed does not erase an explicit paused state`() {
        val zeroSpeed = FtmsParser.parseTreadmillData(hex("00 00 00 00"))

        val state = FtmsParser.stateFrom(
            zeroSpeed,
            TreadmillState(runState = TreadmillRunState.PAUSED),
        )

        assertEquals(TreadmillRunState.PAUSED, state.runState)
    }

    @Test
    fun `positive telemetry detects possible motion without claiming authoritative running`() {
        val targetSpeedDuringCountdown = FtmsParser.parseTreadmillData(hex("00 00 64 00"))

        val state = FtmsParser.stateFrom(targetSpeedDuringCountdown)

        assertTrue(state.motionDetected)
        assertEquals(TreadmillRunState.UNKNOWN, state.runState)
        assertNull(state.machineStatusRunState)
    }
}

internal fun hex(value: String): ByteArray = value.trim().split(Regex("\\s+")).map {
    it.toInt(16).toByte()
}.toByteArray()
