package com.akeed.speed.data.pack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RoadMatcherTest {

    private var nearby: List<RoadCandidate> = emptyList()
    private val matcher = RoadMatcher { _, _, _ -> nearby }

    private fun road(
        id: Int,
        distance: Double,
        bearing: Double,
        forward: Int? = null,
        backward: Int? = null,
        direction: RoadDirection = RoadDirection.BOTH,
        name: String? = "road$id",
        roadClass: Int = 3
    ) = RoadCandidate(id, forward, backward, direction, roadClass, name, distance, bearing)

    private fun update(bearing: Float? = 0f, speed: Float? = 60f) =
        matcher.update(21.5, 39.2, bearing, speed, 10f)

    @Test
    fun `picks the carriageway matching travel direction`() {
        nearby = listOf(
            road(1, distance = 4.0, bearing = 180.0, forward = 60, direction = RoadDirection.FORWARD),
            road(2, distance = 12.0, bearing = 0.0, forward = 100, direction = RoadDirection.FORWARD)
        )
        assertEquals(100, update(bearing = 2f)?.limitKmh)
    }

    @Test
    fun `ignores crossing roads`() {
        nearby = listOf(road(1, distance = 2.0, bearing = 90.0, forward = 40, backward = 40))
        assertNull(update(bearing = 0f))
    }

    @Test
    fun `uses backward limit when travelling against digitisation on a two way road`() {
        nearby = listOf(road(1, distance = 3.0, bearing = 0.0, forward = 80, backward = 60))
        assertEquals(60, update(bearing = 178f)?.limitKmh)
    }

    @Test
    fun `without heading uses the lower limit`() {
        nearby = listOf(road(1, distance = 3.0, bearing = 0.0, forward = 80, backward = 60))
        assertEquals(60, update(bearing = null, speed = 0f)?.limitKmh)
    }

    @Test
    fun `untagged nearest road yields unknown limit instead of a neighbour's limit`() {
        nearby = listOf(
            road(1, distance = 3.0, bearing = 0.0),
            road(2, distance = 25.0, bearing = 0.0, forward = 120, direction = RoadDirection.FORWARD)
        )
        val match = update()
        assertNull(match?.limitKmh)
        assertEquals("road1", match?.roadName)
    }

    @Test
    fun `new road must win twice before replacing the current one`() {
        nearby = listOf(road(1, distance = 3.0, bearing = 0.0, forward = 80, direction = RoadDirection.FORWARD))
        assertEquals(80, update()?.limitKmh)

        nearby = listOf(
            road(1, distance = 20.0, bearing = 0.0, forward = 80, direction = RoadDirection.FORWARD),
            road(2, distance = 2.0, bearing = 0.0, forward = 50, direction = RoadDirection.FORWARD)
        )
        assertEquals(80, update()?.limitKmh)
        assertEquals(50, update()?.limitKmh)
    }

    @Test
    fun `keeps current road when the alternative is only slightly closer`() {
        nearby = listOf(road(1, distance = 3.0, bearing = 0.0, forward = 80, direction = RoadDirection.FORWARD))
        update()
        nearby = listOf(
            road(1, distance = 9.0, bearing = 0.0, forward = 80, direction = RoadDirection.FORWARD),
            road(2, distance = 4.0, bearing = 0.0, forward = 50, direction = RoadDirection.FORWARD)
        )
        repeat(3) { assertEquals(80, update()?.limitKmh) }
    }

    @Test
    fun `continues across chunks of the same road`() {
        nearby = listOf(road(1, distance = 3.0, bearing = 0.0, forward = 80, name = "x"))
        update()
        nearby = listOf(
            road(7, distance = 6.0, bearing = 0.0, forward = 80, name = "x"),
            road(8, distance = 1.0, bearing = 0.0, forward = 50, name = "y")
        )
        assertEquals(80, update()?.limitKmh)
    }

    @Test
    fun `switches immediately when the current road is gone`() {
        nearby = listOf(road(1, distance = 3.0, bearing = 0.0, forward = 80))
        update()
        nearby = listOf(road(2, distance = 3.0, bearing = 0.0, forward = 50))
        assertEquals(50, update()?.limitKmh)
        nearby = emptyList()
        assertNull(update())
    }
}
