package dittocad.kernel

import dittocad.kernel.blend.CarriedChamferContext
import dittocad.kernel.blend.CarriedWalls
import dittocad.kernel.blend.ChamferAsk
import dittocad.kernel.blend.ChamferCurveSweep
import dittocad.kernel.blend.RolledChamfer
import dittocad.kernel.blend.Section
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class RefusedChamferEarlyRejectWorkTest {
    private val fit = Tolerance.DEFAULT

    @Test
    fun rolledChamferSkipsPlanarEdgesAndCarriedWallsCachesPlainWalls() {
        val box = Solids.box(Vec3(8.0, 4.0, 4.0), "box").orThrow()
        val picked = box.edges.single { it.midpoint == Vec3(4.0, 0.0, 0.0) }
        val ask = ChamferAsk(box, listOf(picked), emptySet(), Section.Flat(0.5), "ch", fit)
        val ctx = CarriedChamferContext(ask, picked, box.facesOn(picked))
        val runsBefore = Booleans.runs
        assertNull(RolledChamfer(ctx, ChamferCurveSweep(ctx)).applyTo(box))
        assertEquals(runsBefore, Booleans.runs, "RolledChamfer must do zero Booleans between two planes")
        val walls = CarriedWalls(box, listOf(picked), 0.5, fit)
        assertSame(walls.round, walls.round)
        assertNull(walls.flat)
    }

    @Test
    fun singleStandingEndInOpenSweepSkipsBooleanCutAcrossScale() {
        val small = singleStandingEndWork(10)
        val large = singleStandingEndWork(1_000)
        assertEquals(0L, small, "standing end on one side of an open sweep must skip the Boolean cut")
        assertEquals(small, large)
    }

    private fun singleStandingEndWork(unrelatedCount: Int): Long {
        val outline = ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(4.0, 0.0)),
                Segment.ArcTo(Vec2(6.0, -2.0), Vec2(4.0, -2.0), counterclockwise = false),
                Segment.LineTo(Vec2(8.0, -2.0)),
                Segment.LineTo(Vec2(8.0, 4.0)),
                Segment.LineTo(Vec2(0.0, 4.0)),
                Segment.LineTo(Vec2(0.0, 0.0)),
            ),
        )
        val plate = Solids.extrude(Profile(outline), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 4.0, "plate", fit).orThrow()
        val extras = List(unrelatedCount) { i ->
            Solids.box(Vec3(1.0, 1.0, 1.0), "far$i", Frame(Vec3(20.0 + 2.0 * i, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        }
        val stock = Body(plate.faces + extras.flatMap { it.faces })
        val picked = plate.edges.single { it.curve is Line && it.midpoint == Vec3(2.0, 0.0, 0.0) }
        val ask = ChamferAsk(stock, listOf(picked), emptySet(), Section.Flat(0.5), "ch", fit)
        val ctx = CarriedChamferContext(ask, picked, stock.facesOn(picked))
        val runsBefore = Booleans.runs
        assertNull(ChamferCurveSweep(ctx).applyGeneralCurve(stock, picked.curve))
        return Booleans.runs - runsBefore
    }
}
