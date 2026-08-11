package uk.co.tomwilkinson.mobvoiinspector.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

class SessionStatsAccumulatorTest {
    @Test
    fun countdownTelemetryDoesNotAccrueBeforeAuthoritativeRunning() {
        val accumulator = SessionStatsAccumulator()

        accumulator.onTelemetry(1.0, 0L)
        val countdown = accumulator.snapshot(3_500L)
        accumulator.onMachineStatus(TreadmillRunState.RUNNING, 3_500L)
        val running = accumulator.snapshot(39_500L)

        assertEquals(SessionPhase.NOT_STARTED, countdown.phase)
        assertEquals(0L, countdown.elapsedMillis)
        assertEquals(0.0, countdown.distanceKm, TOLERANCE)
        assertEquals(36_000L, running.elapsedMillis)
        assertEquals(0.01, running.distanceKm, TOLERANCE)
    }

    @Test
    fun changingSpeedIntegratesThePreviousObservedSpeed() {
        val accumulator = SessionStatsAccumulator()
        accumulator.onTelemetry(1.0, 0L)
        accumulator.onMachineStatus(TreadmillRunState.RUNNING, 0L)

        accumulator.onTelemetry(2.0, 18_000L)
        val result = accumulator.onMachineStatus(TreadmillRunState.STOPPED, 36_000L)

        assertEquals(36_000L, result.elapsedMillis)
        assertEquals(0.015, result.distanceKm, TOLERANCE)
        assertEquals(SessionPhase.COMPLETED, result.phase)
    }

    @Test
    fun decelerationAccruesUntilStoppedStatus() {
        val accumulator = SessionStatsAccumulator()
        accumulator.onTelemetry(1.0, 0L)
        accumulator.onMachineStatus(TreadmillRunState.RUNNING, 0L)

        accumulator.onTelemetry(0.5, 10_000L)
        accumulator.onTelemetry(0.0, 20_000L)
        val result = accumulator.onMachineStatus(TreadmillRunState.STOPPED, 25_000L)

        assertEquals(25_000L, result.elapsedMillis)
        assertEquals((1.0 * 10_000 + 0.5 * 10_000) / 3_600_000.0, result.distanceKm, TOLERANCE)
    }

    @Test
    fun pauseExcludesTheGapAndResumePreservesTotals() {
        val accumulator = SessionStatsAccumulator()
        accumulator.onTelemetry(1.0, 0L)
        accumulator.onMachineStatus(TreadmillRunState.RUNNING, 0L)
        accumulator.onMachineStatus(TreadmillRunState.PAUSED, 10_000L)

        assertEquals(10_000L, accumulator.snapshot(20_000L).elapsedMillis)

        accumulator.onMachineStatus(TreadmillRunState.RUNNING, 20_000L)
        val result = accumulator.onMachineStatus(TreadmillRunState.STOPPED, 30_000L)

        assertEquals(20_000L, result.elapsedMillis)
        assertEquals(20_000.0 / 3_600_000.0, result.distanceKm, TOLERANCE)
    }

    @Test
    fun completedStatsSurviveCountdownAndResetAtNextRunningStatus() {
        val accumulator = SessionStatsAccumulator()
        accumulator.onTelemetry(1.0, 0L)
        accumulator.onMachineStatus(TreadmillRunState.RUNNING, 0L)
        val completed = accumulator.onMachineStatus(TreadmillRunState.STOPPED, 10_000L)

        accumulator.onTelemetry(1.0, 15_000L)
        val countdown = accumulator.snapshot(20_000L)
        val nextRun = accumulator.onMachineStatus(TreadmillRunState.RUNNING, 20_000L)

        assertEquals(completed, countdown)
        assertEquals(SessionPhase.RUNNING, nextRun.phase)
        assertEquals(0L, nextRun.elapsedMillis)
        assertEquals(0.0, nextRun.distanceKm, TOLERANCE)
    }

    @Test
    fun disconnectFreezesAndMarksAnActiveSessionInterrupted() {
        val accumulator = SessionStatsAccumulator()
        accumulator.onTelemetry(1.0, 0L)
        accumulator.onMachineStatus(TreadmillRunState.RUNNING, 0L)

        val interrupted = accumulator.onDisconnected(10_000L)
        val later = accumulator.snapshot(60_000L)

        assertEquals(SessionPhase.INTERRUPTED, interrupted.phase)
        assertEquals(interrupted, later)
    }

    @Test
    fun backwardsTimestampsCannotReduceOrInflateTotals() {
        val accumulator = SessionStatsAccumulator()
        accumulator.onTelemetry(1.0, 1_000L)
        accumulator.onMachineStatus(TreadmillRunState.RUNNING, 1_000L)
        val first = accumulator.snapshot(2_000L)

        accumulator.onTelemetry(2.0, 500L)
        val second = accumulator.snapshot(2_000L)

        assertEquals(first.elapsedMillis, second.elapsedMillis)
        assertEquals(first.distanceKm, second.distanceKm, TOLERANCE)
    }

    @Test
    fun invalidAndOutOfRangeSpeedsAreSanitised() {
        val accumulator = SessionStatsAccumulator()
        accumulator.onTelemetry(Double.NaN, 0L)
        accumulator.onMachineStatus(TreadmillRunState.RUNNING, 0L)
        accumulator.onTelemetry(-4.0, 10_000L)
        accumulator.onTelemetry(99.0, 20_000L)
        val result = accumulator.onMachineStatus(TreadmillRunState.STOPPED, 21_000L)

        assertEquals(6.0 / 3_600.0, result.distanceKm, TOLERANCE)
    }

    private companion object {
        const val TOLERANCE = 1e-9
    }
}
