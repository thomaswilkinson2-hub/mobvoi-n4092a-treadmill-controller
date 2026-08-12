package uk.co.tomwilkinson.mobvoiinspector.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    @Test
    fun measuredStepsAndTreadmillDistanceUseMonotonicSessionDeltas() {
        val accumulator = SessionStatsAccumulator(workoutIdFactory = { "workout-50-steps" })
        accumulator.onTelemetry(0.0, nowMs = 0L)
        accumulator.confirmLocalStartBeforeRunning()
        accumulator.onMachineStatus(
            TreadmillRunState.RUNNING,
            nowMs = 0L,
            timestampEpochMs = 1_000_000L,
        )
        accumulator.onTelemetry(
            observedSpeedKmh = 1.0,
            nowMs = 0L,
            n4092aRawStepCount = 2,
            reportedDistanceKm = 0.001,
        )
        val active = accumulator.onTelemetry(
            observedSpeedKmh = 1.0,
            nowMs = 62_396L,
            n4092aRawStepCount = 52,
            reportedDistanceKm = 0.018,
        )
        val completed = accumulator.onMachineStatus(
            TreadmillRunState.STOPPED,
            nowMs = 62_396L,
            timestampEpochMs = 1_062_396L,
        )

        assertEquals(50L, active.measuredSteps)
        assertEquals(SessionMetricValidity.VALID, active.stepCountValidity)
        assertEquals(0.017, active.treadmillDistanceKm!!, TOLERANCE)
        assertEquals(SessionMetricValidity.VALID, active.treadmillDistanceValidity)
        assertEquals("workout-50-steps", completed.workoutId)
        assertEquals(1_000_000L, completed.startTimeEpochMs)
        assertEquals(1_062_396L, completed.endTimeEpochMs)

        val workout = completed.completedWorkout!!
        assertEquals("workout-50-steps", workout.workoutId)
        assertEquals(50L, workout.measuredSteps)
        assertEquals(0.017, workout.treadmillDistanceKm!!, TOLERANCE)
        assertEquals(workout.treadmillDistanceKm, workout.preferredDistanceKm, TOLERANCE)
    }

    @Test
    fun decreasingStepCounterInvalidatesTheSessionRatherThanAssumingWraparound() {
        val accumulator = SessionStatsAccumulator(workoutIdFactory = { "no-wrap" })
        accumulator.onTelemetry(0.0, nowMs = 0L)
        accumulator.confirmLocalStartBeforeRunning()
        accumulator.onMachineStatus(TreadmillRunState.RUNNING, 0L, 1_000L)
        accumulator.onTelemetry(1.0, 0L, n4092aRawStepCount = 65_535)
        val invalid = accumulator.onTelemetry(1.0, 1_000L, n4092aRawStepCount = 0)
        val completed = accumulator.onMachineStatus(TreadmillRunState.STOPPED, 2_000L, 3_000L)

        assertEquals(SessionMetricValidity.INVALID, invalid.stepCountValidity)
        assertNull(invalid.measuredSteps)
        assertNull(completed.completedWorkout!!.measuredSteps)
    }

    @Test
    fun implausibleStepJumpIsRejectedInsteadOfBecomingHealthData() {
        val accumulator = SessionStatsAccumulator(workoutIdFactory = { "bad-step-jump" })
        accumulator.onTelemetry(0.0, nowMs = 0L)
        accumulator.confirmLocalStartBeforeRunning()
        accumulator.onMachineStatus(TreadmillRunState.RUNNING, 0L, 1_000L)
        accumulator.onTelemetry(1.0, 0L, n4092aRawStepCount = 10)
        val invalid = accumulator.onTelemetry(1.0, 500L, n4092aRawStepCount = 500)
        val completed = accumulator.onMachineStatus(TreadmillRunState.STOPPED, 1_000L, 2_000L)

        assertEquals(SessionMetricValidity.INVALID, invalid.stepCountValidity)
        assertNull(invalid.measuredSteps)
        assertNull(completed.completedWorkout!!.measuredSteps)
    }

    @Test
    fun decreasingTreadmillDistanceIsInvalidButPhoneEstimateRemainsAvailable() {
        val accumulator = SessionStatsAccumulator(workoutIdFactory = { "distance-reset" })
        accumulator.onTelemetry(0.0, nowMs = 0L)
        accumulator.confirmLocalStartBeforeRunning()
        accumulator.onMachineStatus(TreadmillRunState.RUNNING, 0L, 1_000L)
        accumulator.onTelemetry(1.0, 0L, reportedDistanceKm = 2.0)
        accumulator.onTelemetry(1.0, 10_000L, reportedDistanceKm = 2.001)
        val invalid = accumulator.onTelemetry(1.0, 20_000L, reportedDistanceKm = 0.0)
        val completed = accumulator.onMachineStatus(TreadmillRunState.STOPPED, 20_000L, 21_000L)

        assertEquals(SessionMetricValidity.INVALID, invalid.treadmillDistanceValidity)
        assertNull(invalid.treadmillDistanceKm)
        assertNull(completed.completedWorkout!!.treadmillDistanceKm)
        assertEquals(20_000.0 / 3_600_000.0, completed.distanceKm, TOLERANCE)
        assertEquals(completed.distanceKm, completed.completedWorkout!!.preferredDistanceKm, TOLERANCE)
    }

    @Test
    fun implausibleTreadmillDistanceJumpFallsBackToPhoneIntegration() {
        val accumulator = SessionStatsAccumulator(workoutIdFactory = { "bad-distance-jump" })
        accumulator.onTelemetry(0.0, nowMs = 0L)
        accumulator.confirmLocalStartBeforeRunning()
        accumulator.onMachineStatus(TreadmillRunState.RUNNING, 0L, 1_000L)
        accumulator.onTelemetry(1.0, 0L, reportedDistanceKm = 0.0)
        val invalid = accumulator.onTelemetry(1.0, 500L, reportedDistanceKm = 1.0)
        val completed = accumulator.onMachineStatus(TreadmillRunState.STOPPED, 1_000L, 2_000L)

        assertEquals(SessionMetricValidity.INVALID, invalid.treadmillDistanceValidity)
        assertNull(invalid.treadmillDistanceKm)
        assertEquals(completed.distanceKm, completed.completedWorkout!!.preferredDistanceKm, TOLERANCE)
    }

    @Test
    fun workoutIdentityAndStartTimeSurvivePauseAndResumeThenRotateForNextRun() {
        var workoutNumber = 0
        val accumulator = SessionStatsAccumulator(
            workoutIdFactory = { "workout-${++workoutNumber}" },
        )
        accumulator.onTelemetry(0.0, nowMs = 0L)
        accumulator.confirmLocalStartBeforeRunning()
        val started = accumulator.onMachineStatus(TreadmillRunState.RUNNING, 0L, 10_000L)
        accumulator.onMachineStatus(TreadmillRunState.PAUSED, 1_000L, 11_000L)
        val resumed = accumulator.onMachineStatus(TreadmillRunState.RUNNING, 2_000L, 12_000L)
        val completed = accumulator.onMachineStatus(TreadmillRunState.STOPPED, 3_000L, 13_000L)
        val next = accumulator.onMachineStatus(TreadmillRunState.RUNNING, 4_000L, 14_000L)

        assertEquals("workout-1", started.workoutId)
        assertEquals(started.workoutId, resumed.workoutId)
        assertEquals(started.startTimeEpochMs, resumed.startTimeEpochMs)
        assertEquals(13_000L, completed.completedWorkout!!.endTimeEpochMs)
        assertEquals("workout-2", next.workoutId)
        assertEquals(14_000L, next.startTimeEpochMs)
        assertNull(next.completedWorkout)
    }

    @Test
    fun unchangedRawMetricsRemainUnavailableAndAreNotExportedAsMeasuredZeroes() {
        val accumulator = SessionStatsAccumulator(workoutIdFactory = { "stationary-fields" })
        accumulator.onTelemetry(0.0, nowMs = 0L)
        accumulator.confirmLocalStartBeforeRunning()
        accumulator.onMachineStatus(TreadmillRunState.RUNNING, 0L, 1_000L)
        accumulator.onTelemetry(1.0, 0L, n4092aRawStepCount = 0, reportedDistanceKm = 0.0)
        accumulator.onTelemetry(1.0, 1_000L, n4092aRawStepCount = 0, reportedDistanceKm = 0.0)
        val completed = accumulator.onMachineStatus(TreadmillRunState.STOPPED, 2_000L, 3_000L)

        assertEquals(SessionMetricValidity.UNAVAILABLE, completed.stepCountValidity)
        assertEquals(SessionMetricValidity.UNAVAILABLE, completed.treadmillDistanceValidity)
        assertNull(completed.completedWorkout!!.measuredSteps)
        assertNull(completed.completedWorkout!!.treadmillDistanceKm)
    }

    @Test
    fun reconnectingIntoAnAlreadyRunningWorkoutNeverCreatesAPartialHealthExport() {
        val accumulator = SessionStatsAccumulator(workoutIdFactory = { "reattached-tail" })

        val running = accumulator.onMachineStatus(
            TreadmillRunState.RUNNING,
            nowMs = 0L,
            timestampEpochMs = 1_000L,
        )
        accumulator.onTelemetry(
            observedSpeedKmh = 1.0,
            nowMs = 20_000L,
            n4092aRawStepCount = 100,
            reportedDistanceKm = 1.0,
        )
        val stopped = accumulator.onMachineStatus(
            TreadmillRunState.STOPPED,
            nowMs = 21_000L,
            timestampEpochMs = 22_000L,
        )

        assertEquals(false, running.healthExportEligible)
        assertEquals(SessionPhase.COMPLETED, stopped.phase)
        assertNull(stopped.completedWorkout)
    }

    @Test
    fun acceptedLocalStartMakesTheFollowingFullRunHealthExportEligible() {
        val accumulator = SessionStatsAccumulator(workoutIdFactory = { "full-session" })
        accumulator.onTelemetry(0.0, nowMs = 0L)
        accumulator.confirmLocalStartBeforeRunning()

        val running = accumulator.onMachineStatus(
            TreadmillRunState.RUNNING,
            nowMs = 1_000L,
            timestampEpochMs = 2_000L,
        )
        val stopped = accumulator.onMachineStatus(
            TreadmillRunState.STOPPED,
            nowMs = 2_000L,
            timestampEpochMs = 3_000L,
        )

        assertEquals(true, running.healthExportEligible)
        assertEquals("full-session", stopped.completedWorkout?.workoutId)
    }

    @Test
    fun reconnectToPausedThenResumeCannotCreateAPartialHealthExport() {
        val accumulator = SessionStatsAccumulator(workoutIdFactory = { "paused-tail" })
        accumulator.onMachineStatus(TreadmillRunState.PAUSED, 0L, 1_000L)
        accumulator.onTelemetry(0.0, nowMs = 1_000L)

        val resumed = accumulator.onMachineStatus(TreadmillRunState.RUNNING, 2_000L, 3_000L)
        val stopped = accumulator.onMachineStatus(TreadmillRunState.STOPPED, 3_000L, 4_000L)

        assertEquals(false, resumed.healthExportEligible)
        assertNull(stopped.completedWorkout)
    }

    @Test
    fun fastRunningNotificationBeforeLocalStartConfirmationStillExportsTheFullLocalRun() {
        val accumulator = SessionStatsAccumulator(workoutIdFactory = { "fast-start" })
        val attempt = requireNotNull(accumulator.captureLocalStartHealthAttempt())
        val earlyRunning = accumulator.onMachineStatus(
            TreadmillRunState.RUNNING,
            nowMs = 1_000L,
            timestampEpochMs = 2_000L,
        )

        val armedRunning = accumulator.confirmLocalStartHealthAttempt(attempt)
        val stopped = accumulator.onMachineStatus(
            TreadmillRunState.STOPPED,
            nowMs = 2_000L,
            timestampEpochMs = 3_000L,
        )

        assertEquals(false, earlyRunning.healthExportEligible)
        assertEquals(true, armedRunning.healthExportEligible)
        assertEquals("fast-start", stopped.completedWorkout?.workoutId)
    }

    @Test
    fun stoppedStatusClearsAConfirmedStartThatNeverBecameRunning() {
        val accumulator = SessionStatsAccumulator(workoutIdFactory = { "cancelled-start" })
        accumulator.confirmLocalStartBeforeRunning()
        accumulator.onMachineStatus(TreadmillRunState.STOPPED, 1_000L, 2_000L)

        val laterExternalRun = accumulator.onMachineStatus(
            TreadmillRunState.RUNNING,
            nowMs = 2_000L,
            timestampEpochMs = 3_000L,
        )
        val stopped = accumulator.onMachineStatus(
            TreadmillRunState.STOPPED,
            nowMs = 3_000L,
            timestampEpochMs = 4_000L,
        )

        assertEquals(false, laterExternalRun.healthExportEligible)
        assertNull(stopped.completedWorkout)
    }

    @Test
    fun runningAndStoppedBeforeStartConfirmationCannotArmTheNextRun() {
        val accumulator = SessionStatsAccumulator(workoutIdFactory = { "workout" })
        val attempt = requireNotNull(accumulator.captureLocalStartHealthAttempt())
        accumulator.onMachineStatus(TreadmillRunState.RUNNING, 1_000L, 2_000L)
        val firstStop = accumulator.onMachineStatus(TreadmillRunState.STOPPED, 2_000L, 3_000L)

        val lateConfirmation = accumulator.confirmLocalStartHealthAttempt(attempt)
        val unrelatedRun = accumulator.onMachineStatus(TreadmillRunState.RUNNING, 3_000L, 4_000L)
        val unrelatedStop = accumulator.onMachineStatus(TreadmillRunState.STOPPED, 4_000L, 5_000L)

        assertNull(firstStop.completedWorkout)
        assertEquals(false, lateConfirmation.healthExportEligible)
        assertEquals(false, unrelatedRun.healthExportEligible)
        assertNull(unrelatedStop.completedWorkout)
    }

    @Test
    fun stationaryEvidenceBeforeDisconnectCannotAuthorizeAReattachedRunningTail() {
        val accumulator = SessionStatsAccumulator(workoutIdFactory = { "stale-zero" })
        accumulator.onTelemetry(0.0, nowMs = 0L)
        accumulator.onDisconnected(nowMs = 1_000L, timestampEpochMs = 2_000L)

        val running = accumulator.onMachineStatus(
            TreadmillRunState.RUNNING,
            nowMs = 2_000L,
            timestampEpochMs = 3_000L,
        )
        val stopped = accumulator.onMachineStatus(
            TreadmillRunState.STOPPED,
            nowMs = 3_000L,
            timestampEpochMs = 4_000L,
        )

        assertEquals(false, running.healthExportEligible)
        assertNull(stopped.completedWorkout)
    }

    private companion object {
        const val TOLERANCE = 1e-9
    }
}

private fun SessionStatsAccumulator.confirmLocalStartBeforeRunning(): LocalSessionStats {
    val attempt = requireNotNull(captureLocalStartHealthAttempt())
    return confirmLocalStartHealthAttempt(attempt)
}
