package uk.co.tomwilkinson.mobvoiinspector.protocol

import kotlin.math.max

enum class SessionPhase {
    NOT_STARTED,
    RUNNING,
    PAUSED,
    COMPLETED,
    INTERRUPTED,
}

/**
 * Phone-side workout estimates. These intentionally remain separate from the treadmill's
 * reported elapsed-time and distance fields, which stayed at zero in the hardware capture.
 */
data class LocalSessionStats(
    val elapsedMillis: Long = 0L,
    val distanceKm: Double = 0.0,
    val phase: SessionPhase = SessionPhase.NOT_STARTED,
)

/**
 * Integrates observed speed only while Fitness Machine Status authoritatively reports Running.
 * All timestamps are monotonic values supplied by the caller, which keeps this class deterministic
 * in JVM tests and unaffected by wall-clock or timezone changes.
 */
internal class SessionStatsAccumulator {
    private var elapsedMillis = 0L
    private var distanceKm = 0.0
    private var phase = SessionPhase.NOT_STARTED
    private var speedKmh = 0.0
    private var lastUpdateMs: Long? = null

    @Synchronized
    fun onTelemetry(observedSpeedKmh: Double?, nowMs: Long): LocalSessionStats {
        advance(nowMs)
        speedKmh = observedSpeedKmh
            ?.takeIf(Double::isFinite)
            ?.coerceIn(0.0, FtmsCommands.HARD_MAXIMUM_SPEED_KMH)
            ?: 0.0
        return currentSnapshot()
    }

    @Synchronized
    fun onMachineStatus(runState: TreadmillRunState, nowMs: Long): LocalSessionStats {
        advance(nowMs)
        phase = when (runState) {
            TreadmillRunState.RUNNING -> when (phase) {
                SessionPhase.RUNNING -> SessionPhase.RUNNING
                SessionPhase.PAUSED -> SessionPhase.RUNNING
                SessionPhase.NOT_STARTED,
                SessionPhase.COMPLETED,
                SessionPhase.INTERRUPTED,
                -> {
                    elapsedMillis = 0L
                    distanceKm = 0.0
                    SessionPhase.RUNNING
                }
            }

            TreadmillRunState.PAUSED -> when (phase) {
                SessionPhase.RUNNING,
                SessionPhase.PAUSED,
                -> SessionPhase.PAUSED

                else -> phase
            }

            TreadmillRunState.STOPPED,
            TreadmillRunState.STANDBY,
            -> when (phase) {
                SessionPhase.RUNNING,
                SessionPhase.PAUSED,
                -> SessionPhase.COMPLETED

                else -> phase
            }

            TreadmillRunState.UNKNOWN -> phase
        }
        lastUpdateMs = monotonicNow(nowMs)
        return currentSnapshot()
    }

    @Synchronized
    fun onDisconnected(nowMs: Long): LocalSessionStats {
        advance(nowMs)
        if (phase == SessionPhase.RUNNING || phase == SessionPhase.PAUSED) {
            phase = SessionPhase.INTERRUPTED
        }
        lastUpdateMs = monotonicNow(nowMs)
        return currentSnapshot()
    }

    @Synchronized
    fun snapshot(nowMs: Long): LocalSessionStats {
        advance(nowMs)
        return currentSnapshot()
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

    private fun monotonicNow(nowMs: Long): Long = max(nowMs, lastUpdateMs ?: nowMs)

    private fun currentSnapshot() = LocalSessionStats(
        elapsedMillis = elapsedMillis,
        distanceKm = distanceKm,
        phase = phase,
    )

    private companion object {
        const val MILLIS_PER_HOUR = 3_600_000.0
    }
}
