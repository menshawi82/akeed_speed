package com.akeed.speed.update

import com.akeed.speed.data.pack.GridCell
import com.akeed.speed.data.pack.RegionGrid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeedPackIndexTest {

    private val sha = "a".repeat(64)

    private fun cellJson(
        row: Int = 202,
        col: Int = 398,
        version: Int = 20261225,
        url: String = "https://example.com/r202_c398.bin.gz",
        hash: String = sha,
        bytes: Long = 1234L
    ): String = """{"row":$row,"col":$col,"version":$version,"url":"$url","sha256":"$hash","bytes":$bytes}"""

    private fun indexJson(
        version: Int = 20261225,
        gridDegrees: Double = 0.5,
        cells: String = cellJson()
    ): String = """{"version":$version,"gridDegrees":$gridDegrees,"cells":[$cells]}"""

    @Test
    fun `parses a valid index and normalizes hashes`() {
        val index = SpeedPackIndex.parse(indexJson(cells = cellJson(hash = sha.uppercase())))
        assertEquals(20261225, index?.version)
        assertEquals(0.5, index?.gridDegrees)
        val cell = index?.cellFor(GridCell(202, 398))
        assertEquals(
            SpeedPackCell(
                202,
                398,
                20261225,
                "https://example.com/r202_c398.bin.gz",
                sha,
                1234L
            ),
            cell
        )
        assertNull(index?.cellFor(GridCell(0, 0)))
    }

    @Test
    fun `accepts a cell at the maximum allowed size`() {
        val index = SpeedPackIndex.parse(indexJson(cells = cellJson(bytes = RegionGrid.MAX_CELL_BYTES)))
        assertEquals(RegionGrid.MAX_CELL_BYTES, index?.cellFor(GridCell(202, 398))?.bytes)
    }

    @Test
    fun `rejects invalid indexes`() {
        assertNull(SpeedPackIndex.parse("not json"))
        assertNull(SpeedPackIndex.parse("""{"version":1,"gridDegrees":0.5}"""))
        assertNull(SpeedPackIndex.parse(indexJson(version = 0)))
        assertNull(SpeedPackIndex.parse(indexJson(gridDegrees = 0.25)))
    }

    @Test
    fun `rejects invalid cell entries`() {
        assertNull(SpeedPackIndex.parse(indexJson(cells = cellJson(url = "http://example.com/p"))))
        assertNull(SpeedPackIndex.parse(indexJson(cells = cellJson(hash = "abc"))))
        assertNull(SpeedPackIndex.parse(indexJson(cells = cellJson(version = 0))))
        assertNull(SpeedPackIndex.parse(indexJson(cells = cellJson(bytes = 0))))
        assertNull(SpeedPackIndex.parse(indexJson(cells = cellJson(bytes = RegionGrid.MAX_CELL_BYTES + 1))))
        assertNull(SpeedPackIndex.parse(indexJson(cells = cellJson(row = 202) + "," + cellJson(row = 202))))
        assertNull(
            SpeedPackIndex.parse(
                indexJson(cells = """{"col":398,"version":1,"url":"https://e/p","sha256":"$sha","bytes":1}""")
            )
        )
        val tooMany = (0 until 2001).joinToString(",") { cellJson(row = it) }
        assertNull(SpeedPackIndex.parse(indexJson(cells = tooMany)))
    }
}
