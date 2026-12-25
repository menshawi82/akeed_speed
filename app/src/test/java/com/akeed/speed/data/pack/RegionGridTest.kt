package com.akeed.speed.data.pack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RegionGridTest {

    @Test
    fun `maps coordinates to grid cells`() {
        assertEquals(GridCell(229, 438), RegionGrid.cellAt(24.5, 39.0))
        assertEquals(GridCell(228, 437), RegionGrid.cellAt(24.49999, 38.99999))
        assertEquals(GridCell(131, 268), RegionGrid.cellAt(-24.5, -46.0))
        assertEquals(GridCell(229, 438), RegionGrid.cellAt(24.6, 39.2))
        val cell = GridCell(229, 438)
        assertEquals(24.5, cell.minLat, 1e-9)
        assertEquals(25.0, cell.maxLat, 1e-9)
        assertEquals(39.0, cell.minLon, 1e-9)
        assertEquals(39.5, cell.maxLon, 1e-9)
        assertEquals("r229_c438", cell.id)
    }

    @Test
    fun `parses cell ids and rejects malformed ids`() {
        assertEquals(GridCell(229, 438), GridCell.fromId("r229_c438"))
        assertEquals(GridCell(-3, -12), GridCell.fromId("r-3_c-12"))
        assertNull(GridCell.fromId("r229_438"))
        assertNull(GridCell.fromId("x229_c438"))
        assertNull(GridCell.fromId("r229_c438.bin.gz"))
        assertNull(GridCell.fromId("r229_c999999999999"))
    }

    @Test
    fun `selects cells intersecting the location circle nearest first`() {
        val cells = RegionGrid.cellsForLocation(21.5433, 39.1728)
        assertEquals(
            listOf(GridCell(223, 438), GridCell(222, 438), GridCell(223, 437), GridCell(222, 437)),
            cells
        )
    }

    @Test
    fun `returns only the containing cell for a tiny radius`() {
        assertEquals(
            listOf(GridCell(223, 438)),
            RegionGrid.cellsForLocation(21.5433, 39.1728, radiusMeters = 10.0)
        )
    }

    @Test
    fun `returns empty for invalid location or radius`() {
        assertTrue(RegionGrid.cellsForLocation(91.0, 39.0).isEmpty())
        assertTrue(RegionGrid.cellsForLocation(21.5, 181.0).isEmpty())
        assertTrue(RegionGrid.cellsForLocation(Double.NaN, 39.0).isEmpty())
        assertTrue(RegionGrid.cellsForLocation(21.5, 39.0, radiusMeters = 0.0).isEmpty())
        assertTrue(RegionGrid.cellsForLocation(21.5, 39.0, radiusMeters = Double.POSITIVE_INFINITY).isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun `cellAt rejects invalid coordinates`() {
        RegionGrid.cellAt(Double.NaN, 39.0)
    }
}
