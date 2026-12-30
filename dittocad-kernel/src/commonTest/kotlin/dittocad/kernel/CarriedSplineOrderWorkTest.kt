package dittocad.kernel

import dittocad.kernel.blend.CarriedCut
import dittocad.kernel.blend.Section
import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CarriedSplineOrderWorkTest {
    private fun curvedBlockWithCylinderEdge(): Body {
        val curve = BSplineCurve(
            degree = 3,
            givenKnots = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
            givenPoints = listOf(
                Vec3(0.0, 0.0, 0.0),
                Vec3(4.0, 0.5, 0.0),
                Vec3(8.0, 0.5, 0.0),
                Vec3(12.0, 0.0, 0.0),
            ),
        )
        val profile = Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(
                    Segment.CurveTo(Vec2(12.0, 0.0), curve),
                    Segment.LineTo(Vec2(12.0, 10.0)),
                    Segment.LineTo(Vec2(0.0, 10.0)),
                    Segment.LineTo(Vec2(0.0, 0.0)),
                ),
            ),
        )
        val slab = Solids.extrude(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 10.0, "slab").orThrow()
        val drum = Solids.cylinder(6.0, 16.0, "drum", Frame(Vec3(-2.0, 5.0, 0.0), Vec3.Y, Vec3.Z)).orThrow()
        return Booleans.intersect(slab, drum).orThrow()
    }

    private fun Body.splineCylinderEdge(): Edge = edges.first { edge ->
        val sides = facesOn(edge).map { it.surface }
        sides.size == 2 && sides.any { it is BSplineSurface } && sides.any { it is Cylinder }
    }

    private fun withUnrelated(base: Body, count: Int): Body {
        val extras = (1..count).flatMap { index ->
            Solids.box(Vec3(1.0, 1.0, 1.0), "box$index", Frame(Vec3(100.0 + index * 2.0, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow().faces
        }
        return Body(base.faces + extras)
    }

    @Test
    fun openSplineCutSkipsRedundantUnstoppedBooleanAndScalesConstantly() {
        val base = curvedBlockWithCylinderEdge()
        val baseVolume = checkedProperties(base).volume
        fun measured(count: Int): Pair<Long, Double> {
            val stock = withUnrelated(base, count)
            val pick = stock.splineCylinderEdge()
            val before = BooleanWork.runs
            val made = assertNotNull(CarriedCut.of(stock, listOf(pick), Section.Round(0.5), "f", Tolerance.DEFAULT))
            val runs = BooleanWork.runs - before
            assertTrue(runs in 1L..3L, "expected at most 3 Booleans (ended + cut) without a redundant open try, got $runs")
            assertTrue(BodyCheck.findingsSince(made, listOf(stock), Tolerance.DEFAULT).isEmpty())
            val taken = (baseVolume + count) - checkedProperties(made).volume
            assertTrue(taken > 0.0)
            return runs to taken
        }
        val (smallRuns, smallTaken) = measured(10)
        val (largeRuns, largeTaken) = measured(1_000)
        assertEquals(smallRuns, largeRuns)
        assertNear(smallTaken, largeTaken)
    }
}
