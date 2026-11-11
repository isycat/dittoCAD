package dittocad.exchange.dxf

import dittocad.kernel.math.Vec2
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Drawings written as DXF and read back, and DXF as other programs write it: units, polylines, planes seen from behind. */
class DxfTest {
    private val outline = listOf(
        DxfCurve.Line(Vec2(0.0, 0.0), Vec2(70.0, 0.0)),
        DxfCurve.Line(Vec2(70.0, 0.0), Vec2(70.0, 30.0)),
        DxfCurve.Arc(Vec2(60.0, 30.0), 10.0, Vec2(70.0, 30.0), Vec2(60.0, 40.0)),
        DxfCurve.Line(Vec2(60.0, 40.0), Vec2(0.1, 40.0 / 3)),
        DxfCurve.Circle(Vec2(35.0, 20.0), 6.0 + 1e-9),
        DxfCurve.Line(Vec2(-5.0, 20.0), Vec2(75.0, 20.0), construction = true),
    )

    private fun drawing(vararg entities: String, units: Int? = null) = buildString {
        if (units != null) append("0\nSECTION\n2\nHEADER\n9\n\$INSUNITS\n70\n$units\n0\nENDSEC\n")
        append("0\nSECTION\n2\nENTITIES\n")
        entities.forEach { append(it.trimIndent()).append('\n') }
        append("0\nENDSEC\n0\nEOF\n")
    }

    private fun near(expected: Vec2, actual: Vec2, within: Double = 1e-12) =
        assertTrue(expected.distanceTo(actual) <= within, "$actual, not $expected")

    @Test
    fun aDrawingReadsBackAsWrittenItsPointsExactItsArcsEndsAsAnglesAllow() {
        val text = Dxf.write("bracket", outline)
        assertTrue(text.startsWith("999\ndittoCAD bracket: millimetres\n"))
        val read = Dxf.read(text)
        assertNull(read.notice, "millimetres, and all of it read")
        assertEquals(outline.filter { it !is DxfCurve.Arc }, read.curves.filter { it !is DxfCurve.Arc }, "lines and circles exactly")
        val arc = read.curves.filterIsInstance<DxfCurve.Arc>().single()
        assertEquals(Vec2(60.0, 30.0), arc.centre)
        assertEquals(10.0, arc.radius)
        near(Vec2(70.0, 30.0), arc.start)
        near(Vec2(60.0, 40.0), arc.end)
        assertTrue(read.curves.last().construction, "construction curves come back on their layer")
    }

    @Test
    fun aDrawingInInchesIsReadInMillimetresAndOneWithoutUnitsSaysSo() {
        val line = """
            0
            LINE
            8
            0
            10
            1
            20
            2
            11
            3
            21
            4
        """
        val inches = Dxf.read(drawing(line, units = 1))
        val inInches = inches.curves.single() as DxfCurve.Line
        assertEquals(Vec2(25.4, 50.8), inInches.start)
        near(Vec2(76.2, 101.6), inInches.end)
        assertNull(inches.notice)
        assertEquals("It does not say its units, so it was read as millimetres", Dxf.read(drawing(line)).notice)
    }

    @Test
    fun aClosedPolylinesBulgesAreItsArcs() {
        // A slot: two half turns (bulge 1) joined by straight sides.
        val slot = Dxf.read(
            drawing(
                """
                    0
                    LWPOLYLINE
                    8
                    0
                    90
                    4
                    70
                    1
                    10
                    0
                    20
                    0
                    10
                    20
                    20
                    0
                    42
                    1
                    10
                    20
                    20
                    10
                    10
                    0
                    20
                    10
                    42
                    1
                """,
                units = 4,
            ),
        )
        val (bottom, right, top, left) = slot.curves
        assertEquals(DxfCurve.Line(Vec2(0.0, 0.0), Vec2(20.0, 0.0)), bottom)
        assertEquals(DxfCurve.Arc(Vec2(20.0, 5.0), 5.0, Vec2(20.0, 0.0), Vec2(20.0, 10.0)), right)
        assertEquals(DxfCurve.Line(Vec2(20.0, 10.0), Vec2(0.0, 10.0)), top)
        assertEquals(DxfCurve.Arc(Vec2(0.0, 5.0), 5.0, Vec2(0.0, 10.0), Vec2(0.0, 0.0)), left)
    }

    @Test
    fun aClockwiseBulgeRunsTheArcTheOtherWay() {
        val arc = Dxf.read(
            drawing(
                """
                    0
                    LWPOLYLINE
                    90
                    2
                    70
                    0
                    10
                    0
                    20
                    0
                    42
                    -0.41421356237309503
                    10
                    10
                    20
                    0
                """,
            ),
        ).curves.single() as DxfCurve.Arc
        // A quarter turn clockwise from (0, 0) to (10, 0): about (5, -5), counterclockwise from (10, 0) back to (0, 0).
        near(Vec2(5.0, -5.0), arc.centre)
        assertTrue(kotlin.math.abs(arc.radius - 5 * sqrt(2.0)) <= 1e-12)
        assertEquals(Vec2(10.0, 0.0), arc.start)
        assertEquals(Vec2(0.0, 0.0), arc.end)
    }

    @Test
    fun anArcSeenFromBehindIsMirroredAndRunsTheOtherWay() {
        val arc = Dxf.read(
            drawing(
                """
                    0
                    ARC
                    10
                    10
                    20
                    0
                    40
                    5
                    50
                    0
                    51
                    90
                    210
                    0
                    220
                    0
                    230
                    -1
                """,
            ),
        ).curves.single() as DxfCurve.Arc
        // Seen from behind, x is mirrored: the centre is at (-10, 0), and the quarter from 0° to 90° runs clockwise there.
        assertEquals(Vec2(-10.0, 0.0), arc.centre)
        near(Vec2(-10.0, 5.0), arc.start)
        near(Vec2(-15.0, 0.0), arc.end)
    }

    @Test
    fun whatIsNotReadIsSaidAndWhatIsNotDxfIsRefused() {
        val read = Dxf.read(drawing("0\nSPLINE\n8\n0", "0\nSPLINE\n8\n0", "0\nCIRCLE\n10\n0\n20\n0\n40\n2", units = 4))
        assertEquals(1, read.curves.size)
        assertEquals("What was not read: 2 Spline entities", read.notice)
        assertFailsWith<IllegalArgumentException> { Dxf.read("AutoCAD Binary DXF\r\n") }
        assertFailsWith<IllegalArgumentException> { Dxf.read("hello\nworld\n") }
        assertFailsWith<IllegalArgumentException> { Dxf.read("0\nEOF\n") }
    }
}
