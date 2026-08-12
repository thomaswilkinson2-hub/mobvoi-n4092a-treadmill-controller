package uk.co.tomwilkinson.mobvoiinspector.protocol

import java.util.UUID
import kotlin.math.ceil
import kotlin.math.max

enum class SessionPhase {
    NOT_STARTED,
    RUNNING,
    PAUSED,
    COMPLETED,
    INTERRUPTED,
}

enum class SessionMetricValidity {
    UNAVAILABLE,
    VALID,
    INVALID,
}

/**
 * Immutable, final values produced only by an authoritative FTMS stopped/ended status.
 * This is deliberately independent of Health Connect so the repository can persist it,
 * de-duplicate by [workoutId], and then map it to whichever health API is available.
 */
data class CompletedWorkoutSnapshot(
    val workoutId: String,
    val startTimeEpochMs: Long,
    val endTimeEpochMs: Long,
    val activeDurationMillis: Long,
    val phoneEstimatedDistanceKm: Double,
    val treadmillDistanceKm: Double?,
    val measuredSteps: Long?,
) {
    /** Display convenience only; Health Connect export uses treadmill distance exclusively. */
    val preferredDistanceKm: Double
        get() = treadmillDistanceKm ?: phoneEstimatedDistanceKm
}

/**
 * Phone-side workout estimates plus measurements proven for the verified N4092A.
 * [distanceKm] remains the original phone-integrated estimate; treadmill distance and steps
 * are exposed only after their raw counters have advanced monotonically in this workout.
 */
data class LocalSessionStats(
    val elapsedMillis: Long = 0L,
    val distanceKm: Double = 0.0,
    val phase: SessionPhase = SessionPhase.NOT_STARTED,
    val workoutId: String? = null,
    val startTimeEpochMs: Long? = null,
    val endTimeEpochMs: Long? = null,
    val measuredSteps: Long? = null,
    val stepCountValidity: SessionMetricValidity = SessionMetricValidity.UNAVAILABLE,
    val treadmillDistanceKm: Double? = null,
    val treadmillDistanceValidity: SessionMetricValidity = SessionMetricValidity.UNAVAILABLE,
    /** True only for a run started and accepted through this app's verified control path. */
    val healthExportEligible: Boolean = false,
    val completedWorkout: CompletedWorkoutSnapshot? = null,
)

/** Binds a correlated Start success to exactly the next authoritative running transition. */
internal data class LocalStartHealthAttempt(
    val expectedWorkoutGeneration: Long,
    val machineStatusSequenceAtCapture: Long,
)

/**
 * Integrates observed speed only while Fitness Machine Status authoritatively reports Running.
 * Elapsed-time arguments are monotonic values supplied by the caller; epoch timestamps are used
 * only as the stable workout boundaries required by a durable health record.
 */
internal class SessionStatsAccumulator(
    private val workoutIdFactory: () -> String = { UUID.randomUUID().toString() },
) {
    private enum class CounterTracking {
        NONE,
        BASELINED,
        VALID,
        INVALID,
    }

    private var elapsedMillis = 0L
    private var distanceKm = 0.0
    private var phase = SessionPhase.NOT_STARTED
    private var speedKmh = 0.0
    private var lastUpdateMs: Long? = null

    private var workoutId: String? = null
    private var startTimeEpochMs: Long? = null
    private var endTimeEpochMs: Long? = null
    private var completedWorkout: CompletedWorkoutSnapshot? = null
    private var workoutGeneration = 0L
    private var activeWorkoutGeneration: Long? = null
    private var machineStatusSequence = 0L
    private var confirmedStartGeneration: Long? = null
    private var healthExportEligible = false

    private var stepTracking = CounterTracking.NONE
    private var lastRawStepCount: Int? = null
    private var lastStepObservationMs: Long? = null
    private var measuredSteps = 0L

    private var treadmillDistanceTracking = CounterTracking.NONE
    private var lastRawTreadmillDistanceKm: Double? = null
    private var lastTreadmillDistanceObservationMs: Long? = null
    private var treadmillDistanceDeltaKm = 0.0

    @Synchronized
    fun onTelemetry(
        observedSpeedKmh: Double?,
        nowMs: Long,
        n4092aRawStepCount: Int? = null,
        reportedDistanceKm: Double? = null,
    ): LocalSessionStats {
        advance(nowMs)
        speedKmh = observedSpeedKmh
            ?.takeIf(Double::isFinite)
            ?.coerceIn(0.0, FtmsCommands.HARD_MAXIMUM_SPEED_KMH)
            ?: 0.0

        when (phase) {
            SessionPhase.RUNNING -> {
                observeStepCounter(n4092aRawStepCount, accrue = true, nowMs = nowMs)
                observeTreadmillDistance(reportedDistanceKm, accrue = true, nowMs = nowMs)
            }

            SessionPhase.PAUSED -> {
                // Keep baselines current so movement during a formal pause is not charged to
                // the active workout, while still invalidating a counter that moves backwards.
                observeStepCounter(n4092aRawStepCount, accrue = false, nowMs = nowMs)
                observeTreadmillDistance(reportedDistanceKm, accrue = false, nowMs = nowMs)
            }

            else -> Unit
        }
        return currentSnapshot()
    }

    @Synchronized
    fun onMachineStatus(
        runState: TreadmillRunState,
        nowMs: Long,
        timestampEpochMs: Long = nowMs,
    ): LocalSessionStats {
        advance(nowMs)
        if (runState != TreadmillRunState.UNKNOWN) machineStatusSequence += 1L
        phase = when (runState) {
            TreadmillRunState.RUNNING -> when (phase) {
                SessionPhase.RUNNING -> SessionPhase.RUNNING
                SessionPhase.PAUSED -> SessionPhase.RUNNING
                SessionPhase.NOT_STARTED,
                SessionPhase.COMPLETED,
                SessionPhase.INTERRUPTED,
                -> startWorkout(timestampEpochMs)
            }

            TreadmillRunState.PAUSED -> when (phase) {
                SessionPhase.RUNNING,
                SessionPhase.PAUSED,
                -> SessionPhase.PAUSED

                else -> phase
            }

            TreadmillRunState.STOPPED,
            TreadmillRunState.STANDBY,
            -> {
                confirmedStartGeneration = null
                when (phase) {
                    SessionPhase.RUNNING,
                    SessionPhase.PAUSED,
                    -> completeWorkout(timestampEpochMs)

                    else -> phase
                }
            }

            TreadmillRunState.UNKNOWN -> phase
        }
        lastUpdateMs = monotonicNow(nowMs)
        return currentSnapshot()
    }

    @Synchronized
    fun onDisconnected(
        nowMs: Long,
        timestampEpochMs: Long = nowMs,
    ): LocalSessionStats {
        advance(nowMs)
        if (phase == SessionPhase.RUNNING || phase == SessionPhase.PAUSED) {
            phase = SessionPhase.INTERRUPTED
            endTimeEpochMs = safeEndTime(timestampEpochMs)
            completedWorkout = null
        }
        // Health-export provenance is scoped to one live GATT session. It must never authorize
        // a partial workout after the treadmill changes state while disconnected.
        confirmedStartGeneration = null
        healthExportEligible = false
        lastUpdateMs = monotonicNow(nowMs)
        return currentSnapshot()
    }

    @Synchronized
    fun snapshot(nowMs: Long): LocalSessionStats {
        advance(nowMs)
        return currentSnapshot()
    }

    /**
     * Captures the status/workout generation immediately before this app transmits Start.
     * This does not authorize export by itself; a correlated successful Start indication must
     * later confirm the same attempt.
     */
    @Synchronized
    fun captureLocalStartHealthAttempt(): LocalStartHealthAttempt? {
        if (phase != SessionPhase.NOT_STARTED && phase != SessionPhase.COMPLETED) return null
        return LocalStartHealthAttempt(
            expectedWorkoutGeneration = workoutGeneration + 1L,
            machineStatusSequenceAtCapture = machineStatusSequence,
        )
    }

    /**
     * Confirms only the captured attempt. If Running arrived before the indication, it must be
     * the expected active generation. If no Running arrived yet, there must have been no
     * intervening machine-status event. A completed early run can never arm the following run.
     */
    @Synchronized
    fun confirmLocalStartHealthAttempt(attempt: LocalStartHealthAttempt): LocalSessionStats {
        when {
            (phase == SessionPhase.RUNNING || phase == SessionPhase.PAUSED) &&
                activeWorkoutGeneration == attempt.expectedWorkoutGeneration -> {
                healthExportEligible = true
            }

            (phase == SessionPhase.NOT_STARTED || phase == SessionPhase.COMPLETED) &&
                workoutGeneration + 1L == attempt.expectedWorkoutGeneration &&
                machineStatusSequence == attempt.machineStatusSequenceAtCapture -> {
                confirmedStartGeneration = attempt.expectedWorkoutGeneration
            }
        }
        return currentSnapshot()
    }

    private fun startWorkout(timestampEpochMs: Long): SessionPhase {
        workoutGeneration += 1L
        activeWorkoutGeneration = workoutGeneration
        elapsedMillis = 0L
        distanceKm = 0.0
        workoutId = workoutIdFactory()
        startTimeEpochMs = timestampEpochMs
        endTimeEpochMs = null
        completedWorkout = null
        healthExportEligible = confirmedStartGeneration == workoutGeneration
        if (healthExportEligible) confirmedStartGeneration = null
        stepTracking = CounterTracking.NONE
        lastRawStepCount = null
        lastStepObservationMs = null
        measuredSteps = 0L
        treadmillDistanceTracking = CounterTracking.NONE
        lastRawTreadmillDistanceKm = null
        lastTreadmillDistanceObservationMs = null
        treadmillDistanceDeltaKm = 0.0
        return SessionPhase.RUNNING
    }

    private fun completeWorkout(timestampEpochMs: Long): SessionPhase {
        val id = workoutId
        val start = startTimeEpochMs
        val end = safeEndTime(timestampEpochMs)
        endTimeEpochMs = end
        completedWorkout = if (healthExportEligible && id != null && start != null) {
            CompletedWorkoutSnapshot(
                workoutId = id,
                startTimeEpochMs = start,
                endTimeEpochMs = end,
                activeDurationMillis = elapsedMillis,
                phoneEstimatedDistanceKm = distanceKm,
                treadmillDistanceKm = validTreadmillDistance(),
                measuredSteps = validMeasuredSteps(),
            )
        } else {
            null
        }
        return SessionPhase.COMPLETED
    }

    private fun observeStepCounter(rawValue: Int?, accrue: Boolean, nowMs: Long) {
        val current = rawValue?.takeIf { it in 0..MAX_UINT16 } ?: return
        if (stepTracking == CounterTracking.INVALID) return
        val previous = lastRawStepCount
        val observationMs = max(nowMs, lastStepObservationMs ?: nowMs)
        if (previous == null) {
            lastRawStepCount = current
            lastStepObservationMs = observationMs
            stepTracking = CounterTracking.BASELINED
            return
        }
        if (current < previous) {
            // Do not guess that a decrease is UInt16 wraparound: it can equally be a reset,
            // reconnect, or corrupt packet, any of which would make a health total unsafe.
            stepTracking = CounterTracking.INVALID
            lastRawStepCount = current
            lastStepObservationMs = observationMs
            measuredSteps = 0L
            return
        }
        val delta = current - previous
        val elapsedSincePreviousMs = observationMs - (lastStepObservationMs ?: observationMs)
        val maximumPlausibleDelta = MAX_STEP_PACKET_BURST + ceil(
            elapsedSincePreviousMs * MAX_PLAUSIBLE_STEPS_PER_SECOND / 1_000.0,
        ).toInt()
        lastRawStepCount = current
        lastStepObservationMs = observationMs
        if (delta > maximumPlausibleDelta) {
            stepTracking = CounterTracking.INVALID
            measuredSteps = 0L
            return
        }
        if (accrue && delta > 0) {
            measuredSteps += delta.toLong()
            stepTracking = CounterTracking.VALID
        }
    }

    private fun observeTreadmillDistance(rawValue: Double?, accrue: Boolean, nowMs: Long) {
        val current = rawValue
            ?.takeIf(Double::isFinite)
            ?.takeIf { it >= 0.0 }
            ?: return
        if (treadmillDistanceTracking == CounterTracking.INVALID) return
        val previous = lastRawTreadmillDistanceKm
        val observationMs = max(nowMs, lastTreadmillDistanceObservationMs ?: nowMs)
        if (previous == null) {
            lastRawTreadmillDistanceKm = current
            lastTreadmillDistanceObservationMs = observationMs
            treadmillDistanceTracking = CounterTracking.BASELINED
            return
        }
        if (current + DISTANCE_TOLERANCE_KM < previous) {
            treadmillDistanceTracking = CounterTracking.INVALID
            lastRawTreadmillDistanceKm = current
            lastTreadmillDistanceObservationMs = observationMs
            treadmillDistanceDeltaKm = 0.0
            return
        }
        val delta = (current - previous).coerceAtLeast(0.0)
        val elapsedSincePreviousMs = observationMs -
            (lastTreadmillDistanceObservationMs ?: observationMs)
        val maximumPlausibleDelta = DISTANCE_PACKET_BURST_KM +
            FtmsCommands.HARD_MAXIMUM_SPEED_KMH * elapsedSincePreviousMs / MILLIS_PER_HOUR
        lastRawTreadmillDistanceKm = current
        lastTreadmillDistanceObservationMs = observationMs
        if (delta > maximumPlausibleDelta + DISTANCE_TOLERANCE_KM) {
            treadmillDistanceTracking = CounterTracking.INVALID
            treadmillDistanceDeltaKm = 0.0
            return
        }
        if (accrue && delta > 0.0) {
            treadmillDistanceDeltaKm += delta
            treadmillDistanceTracking = CounterTracking.VALID
        }
    }

    private fun advance(nowMs: Long) {
        val previous = lastUpdateMs
        val safeNow = monotonicNow(nowMs)
        if (phase == SessionPhase.RUNNING && previous != null) {
            val deltaMs = safeNow - previous
            elapsedMillis += deltaMs
            distanceKm += speedKmh * deltaMs / MILLIS_PER_HOUR
        }
        lastUpdateMs = safeNow
    }

    private fun safeEndTime(timestampEpochMs: Long): Long {
        val start = startTimeEpochMs ?: return timestampEpochMs
        return max(timestampEpochMs, start + 1L)
    }

    private fun monotonicNow(nowMs: Long): Long = max(nowMs, lastUpdateMs ?: nowMs)

    private fun validMeasuredSteps(): Long? =
        measuredSteps.takeIf { stepTracking == CounterTracking.VALID }

    private fun validTreadmillDistance(): Double? =
        treadmillDistanceDeltaKm.takeIf { treadmillDistanceTracking == CounterTracking.VALID }

    private fun stepValidity(): SessionMetricValidity = when (stepTracking) {
        CounterTracking.VALID -> SessionMetricValidity.VALID
        CounterTracking.INVALID -> SessionMetricValidity.INVALID
        CounterTracking.NONE,
        CounterTracking.BASELINED,
        -> SessionMetricValidity.UNAVAILABLE
    }

    private fun treadmillDistanceValidity(): SessionMetricValidity =
        when (treadmillDistanceTracking) {
            CounterTracking.VALID -> SessionMetricValidity.VALID
            CounterTracking.INVALID -> SessionMetricValidity.INVALID
            CounterTracking.NONE,
            CounterTracking.BASELINED,
            -> SessionMetricValidity.UNAVAILABLE
        }

    private fun currentSnapshot() = LocalSessionStats(
        elapsedMillis = elapsedMillis,
        distanceKm = distanceKm,
        phase = phase,
        workoutId = workoutId,
        startTimeEpochMs = startTimeEpochMs,
        endTimeEpochMs = endTimeEpochMs,
        measuredSteps = validMeasuredSteps(),
        stepCountValidity = stepValidity(),
        treadmillDistanceKm = validTreadmillDistance(),
        treadmillDistanceValidity = treadmillDistanceValidity(),
        healthExportEligible = healthExportEligible,
        completedWorkout = completedWorkout,
    )

    private companion object {
        const val MAX_UINT16 = 0xFFFF
        const val MAX_STEP_PACKET_BURST = 4
        const val MAX_PLAUSIBLE_STEPS_PER_SECOND = 6.0
        const val MILLIS_PER_HOUR = 3_600_000.0
        const val DISTANCE_TOLERANCE_KM = 1e-9
        const val DISTANCE_PACKET_BURST_KM = 0.005
    }
}
