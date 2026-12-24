package com.roomsense.ar

import java.time.Instant
import kotlin.math.abs

enum class ComparisonVerdict { BETTER, SIMILAR, WORSE }

/** Share of samples (0..1) in each fixed colour band. A visual band, not a safety threshold. */
data class BandShare(val good: Double, val fair: Double, val poor: Double)

/**
 * Compares the distribution of two completed sessions, never individual positions: every
 * session has its own local origin, so points from different sessions cannot be matched.
 */
data class SessionComparison(
    val unit: String,
    val before: SessionSummary,
    val after: SessionSummary,
    val worstBefore: Double,
    val worstAfter: Double,
    val bandsBefore: BandShare,
    val bandsAfter: BandShare,
    val verdict: ComparisonVerdict
) {
    /** A difference between two dBm, dBFS or dB SPL values is in dB. */
    val deltaUnit: String get() = if (unit == "ms") "ms" else "dB"
    val meanDelta: Double get() = after.mean - before.mean
    val worstDelta: Double get() = worstAfter - worstBefore

    companion object {
        /** Mean changes smaller than this are reported as similar. A display rule, not a statistical test. */
        fun similarWithin(mode: ScanMode): Double = when (mode) {
            ScanMode.SOUND, ScanMode.WIFI_RSSI -> 3.0
            ScanMode.TCP_PUBLIC, ScanMode.TCP_LOCAL -> 5.0
        }

        /** Completed sessions of the same mode that share a unit with [session], newest first. */
        fun candidates(session: ScanSession, all: List<ScanSession>): List<ScanSession> {
            if (session.endedAt == null) return emptyList()
            val units = units(session)
            return all.filter {
                it.id != session.id && it.endedAt != null && it.mode == session.mode &&
                    units(it).any(units::contains)
            }.sortedByDescending { startedAt(it) }
        }

        /** The earlier session is always "before", regardless of which one was opened first. */
        fun of(a: ScanSession, b: ScanSession): SessionComparison? {
            if (a.id == b.id || a.mode != b.mode || a.endedAt == null || b.endedAt == null) return null
            val (first, second) = ordered(a, b)
            val old = SpatialReview.eligible(first)
            val new = SpatialReview.eligible(second)
            val unit = old.map { it.reading.unit }.distinct()
                .firstOrNull { u -> new.any { it.reading.unit == u } } ?: return null
            val oldValues = old.filter { it.reading.unit == unit }
            val newValues = new.filter { it.reading.unit == unit }
            val before = SessionSummary.calculate(oldValues).single()
            val after = SessionSummary.calculate(newValues).single()
            val lowerIsWorse = a.mode == ScanMode.WIFI_RSSI
            val gain = (after.mean - before.mean) * (if (lowerIsWorse) 1 else -1)
            return SessionComparison(unit, before, after,
                worstBefore = if (lowerIsWorse) before.minimum else before.maximum,
                worstAfter = if (lowerIsWorse) after.minimum else after.maximum,
                bandsBefore = bands(oldValues), bandsAfter = bands(newValues),
                verdict = when {
                    abs(gain) < similarWithin(a.mode) -> ComparisonVerdict.SIMILAR
                    gain > 0 -> ComparisonVerdict.BETTER
                    else -> ComparisonVerdict.WORSE
                })
        }

        fun ordered(a: ScanSession, b: ScanSession): Pair<ScanSession, ScanSession> =
            if (startedAt(b) < startedAt(a)) b to a else a to b

        private fun startedAt(session: ScanSession): Instant =
            runCatching { Instant.parse(session.startedAt) }.getOrDefault(Instant.EPOCH)

        private fun units(session: ScanSession): Set<String> =
            SpatialReview.eligible(session).mapTo(HashSet()) { it.reading.unit }

        private fun bands(samples: List<RoomSample>): BandShare {
            val colors = samples.map { MeasurementMath.color(it.mode, it.reading) }
            fun share(color: Long) = colors.count { it == color }.toDouble() / colors.size
            return BandShare(share(HeatmapPalette.COOL), share(HeatmapPalette.MID), share(HeatmapPalette.HOT))
        }
    }
}
