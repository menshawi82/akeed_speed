package com.akeed.speed.data.pack

import kotlin.math.abs

data class RoadMatch(
    val limitKmh: Int?,
    val roadName: String?
)

/**
 * Picks the road the vehicle is on from nearby pack roads, using travel heading to tell apart
 * carriageways, crossing roads and one-way directions, and requiring a new road to win twice in a
 * row before replacing the current one so the limit does not flicker at junctions.
 */
class RoadMatcher(private val roadsNear: (Double, Double, Double) -> List<RoadCandidate>) {

    constructor(pack: SpeedPack) : this(pack::roadsNear)

    private data class Scored(val key: RoadKey, val match: RoadMatch, val score: Double)

    private data class RoadKey(val name: String?, val limitKmh: Int?, val roadClass: Int)

    private var current: RoadKey? = null
    private var pending: RoadKey? = null

    fun reset() {
        current = null
        pending = null
    }

    fun update(
        latitude: Double,
        longitude: Double,
        bearingDegrees: Float?,
        speedKmh: Float?,
        accuracyMeters: Float?
    ): RoadMatch? {
        val radius = ((accuracyMeters ?: DEFAULT_ACCURACY_METERS) + RADIUS_PADDING_METERS)
            .toDouble()
            .coerceIn(MIN_RADIUS_METERS, MAX_RADIUS_METERS)
        val heading = bearingDegrees?.takeIf {
            it.isFinite() && (speedKmh ?: 0f) >= MIN_HEADING_SPEED_KMH
        }?.toDouble()

        val scored = roadsNear(latitude, longitude, radius).mapNotNull { score(it, heading) }
        if (scored.isEmpty()) {
            reset()
            return null
        }
        val best = scored.minBy { it.score }
        val currentKey = current
        val currentBest = currentKey?.let { key -> scored.filter { it.key == key }.minByOrNull { it.score } }

        if (currentBest == null) {
            current = best.key
            pending = null
            return best.match
        }
        if (best.key == currentKey || currentBest.score <= best.score + STICKY_MARGIN_METERS) {
            pending = null
            return currentBest.match
        }
        if (pending == best.key) {
            current = best.key
            pending = null
            return best.match
        }
        pending = best.key
        return currentBest.match
    }

    private fun score(candidate: RoadCandidate, heading: Double?): Scored? {
        val limit: Int?
        var penalty = 0.0
        if (heading == null) {
            limit = listOfNotNull(candidate.limitForwardKmh, candidate.limitBackwardKmh).minOrNull()
        } else {
            val deviation = angleBetween(heading, candidate.segmentBearingDegrees)
            val travellingForward = deviation <= MAX_ALIGNED_DEVIATION
            val travellingBackward = deviation >= 180.0 - MAX_ALIGNED_DEVIATION
            limit = when {
                travellingForward && candidate.direction != RoadDirection.BACKWARD -> {
                    penalty = deviation * HEADING_PENALTY_PER_DEGREE
                    candidate.limitForwardKmh
                }
                travellingBackward && candidate.direction != RoadDirection.FORWARD -> {
                    penalty = (180.0 - deviation) * HEADING_PENALTY_PER_DEGREE
                    candidate.limitBackwardKmh
                }
                else -> return null
            }
        }
        val name = candidate.name?.takeIf { it.isNotBlank() }
        return Scored(
            key = RoadKey(name, limit, candidate.roadClass),
            match = RoadMatch(limitKmh = limit, roadName = name),
            score = candidate.distanceMeters + penalty
        )
    }

    private fun angleBetween(a: Double, b: Double): Double {
        val diff = abs((a - b) % 360.0)
        return if (diff > 180.0) 360.0 - diff else diff
    }

    companion object {
        private const val DEFAULT_ACCURACY_METERS = 15f
        private const val RADIUS_PADDING_METERS = 10f
        private const val MIN_RADIUS_METERS = 20.0
        private const val MAX_RADIUS_METERS = 40.0
        private const val MIN_HEADING_SPEED_KMH = 8f
        private const val MAX_ALIGNED_DEVIATION = 50.0
        private const val HEADING_PENALTY_PER_DEGREE = 0.3
        private const val STICKY_MARGIN_METERS = 8.0
    }
}
