package com.roomsense.ar

/** Descriptive statistics of measured samples only; never mix units or inferred cells. */
data class SessionSummary(val unit: String, val count: Int, val minimum: Double, val mean: Double, val maximum: Double) {
    companion object {
        fun calculate(samples: List<RoomSample>): List<SessionSummary> =
            samples.asSequence().map { it.reading }
                .filter { it.status == ReadingStatus.VALID && it.value?.isFinite() == true && it.unit.isNotBlank() }
                .groupBy { it.unit }.map { (unit, readings) ->
                    val values = readings.map { checkNotNull(it.value) }
                    SessionSummary(unit, values.size, values.min(), values.average(), values.max())
                }
    }
}
