package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.SectionCut
import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SectionCutBatchWorkTest {
    private fun notchedPlate(notches: Int): Body {
        val width = NOTCH_STRIDE * notches + MARGIN
        var plate = Solids.box(Vec3(width, PLATE_DEPTH, PLATE_HEIGHT), "plate").orThrow()
        for (i in 0 until notches) {
            val ox = MARGIN + i * NOTCH_STRIDE
            val cut = Solids.box(
                Vec3(NOTCH_WIDTH, NOTCH_DEPTH + 1.0, PLATE_HEIGHT + 2.0),
                "cut$i",
                Frame(Vec3(ox, -1.0, -1.0), Vec3.X, Vec3.Y),
            ).orThrow()
            plate = Booleans.subtract(plate, cut, Tolerance.DEFAULT).orThrow()
        }
        return plate
    }

    @Test
    fun insideCornerSectionCutScalesIndependentlyOfUnrelatedSolids() {
        fun measured(unrelated: Int): Pair<Long, Double> {
            val plate = notchedPlate(2)
            val boxes = (0 until unrelated).flatMap { i ->
                Solids.box(Vec3(1.0, 1.0, 1.0), "u$i", Frame(Vec3(OFFSET_X + i * SPACING, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow().faces
            }
            val stock = Body(plate.faces + boxes)
            val topPerimeter = stock.edges.filter { edge ->
                edge.curve is Line &&
                    abs(edge.midpoint.z - PLATE_HEIGHT) <= 1e-6 &&
                    edge.midpoint.x < OFFSET_X - 1.0 &&
                    edge.midpoint.y < PLATE_DEPTH - 1e-6
            }
            assertTrue(topPerimeter.size >= 4)
            val runsBefore = BooleanWork.runs
            val cut = assertNotNull(SectionCut.of(stock, topPerimeter, Section.Round(FILLET_RADIUS), "f", Tolerance.DEFAULT)).result()
            val runs = BooleanWork.runs - runsBefore
            assertEquals(emptyList(), BodyCheck.findingsSince(cut, listOf(stock), Tolerance.DEFAULT))
            return runs to cut.properties.volume
        }
        val (smallRuns, smallVol) = measured(SMALL_DOC)
        val (largeRuns, largeVol) = measured(LARGE_DOC)
        assertTrue(smallRuns > 0)
        assertEquals(smallRuns, largeRuns)
        assertEquals(largeVol - smallVol, (LARGE_DOC - SMALL_DOC).toDouble(), Tolerance.DEFAULT.linear)
    }

    @Test
    fun disjointInsideCornersBatchIntoSharedSubtractionPasses() {
        val one = notchedPlate(1)
        val four = notchedPlate(FOUR_NOTCHES)
        fun runCut(plate: Body): Long {
            val edges = plate.edges.filter { edge ->
                edge.curve is Line &&
                    abs(edge.midpoint.z - PLATE_HEIGHT) <= 1e-6 &&
                    edge.midpoint.y < PLATE_DEPTH - 1e-6
            }
            val expected = Blends.fillet(plate, edges, FILLET_RADIUS, "e", Tolerance.DEFAULT).orThrow()
            val before = BooleanWork.runs
            val made = assertNotNull(SectionCut.of(plate, edges, Section.Round(FILLET_RADIUS), "f", Tolerance.DEFAULT)).result()
            val runs = BooleanWork.runs - before
            assertEquals(emptyList(), BodyCheck.findings(made))
            assertEquals(expected.faces.size, made.faces.size)
            assertEquals(expected.properties.volume, made.properties.volume, Tolerance.DEFAULT.linear)
            return runs
        }
        val runsOne = runCut(one)
        val runsFour = runCut(four)
        assertTrue(runsOne > 0)
        assertTrue(runsFour < runsOne * FOUR_NOTCHES, "expected batched passes ($runsFour < ${runsOne * FOUR_NOTCHES})")
    }

    private companion object {
        const val PLATE_DEPTH = 12.0
        const val PLATE_HEIGHT = 6.0
        const val NOTCH_WIDTH = 4.0
        const val NOTCH_DEPTH = 4.0
        const val NOTCH_STRIDE = 10.0
        const val MARGIN = 3.0
        const val FILLET_RADIUS = 1.0
        const val FOUR_NOTCHES = 4
        const val OFFSET_X = 200.0
        const val SPACING = 3.0
        const val SMALL_DOC = 10
        const val LARGE_DOC = 1_000
    }
}
