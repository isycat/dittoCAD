package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A bore through a plate, coming out at its top into a groove across it, off the groove's middle: where they meet is a
 * traced ring all round the bore.
 * The bore widened, the rings it is laid between are boxed by their knots to see what they may cross, as an open
 * traced edge is: none is searched along for where it turns back on an axis.
 */
class TracedRingMoveWorkTest {
    @Test
    fun aBoreWidenedBetweenTracedRingsSearchesNoneOfThemForItsExtremes() {
        val plate = Solids.box(Vec3(20.0, 20.0, 6.0), "plate", Frame(Vec3(-10.0, -10.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val bore = Solids.cylinder(2.0, 10.0, "bore", Frame.fromZ(Vec3(0.0, 0.0, -2.0), Vec3.Z)).orThrow()
        val groove = Solids.cylinder(3.0, 30.0, "groove", Frame.fromZ(Vec3(-15.0, 0.5, 7.0), Vec3.X)).orThrow()
        val body = Booleans.subtract(Booleans.subtract(plate, bore).orThrow(), groove).orThrow()
        val wall = body.faces.single { it.surface is Cylinder && it.name.value.startsWith("bore") }
        assertTrue(wall.edges.any { it.curve is IntersectionCurve }, "the bore meets the groove in a traced ring")
        val before = TracingWork.extremeSearches
        Shells.moveFace(body, wall.name, WIDER).orThrow()
        assertEquals(0L, TracingWork.extremeSearches - before, "the rings searched for their extremes")
    }

    private companion object {
        const val WIDER = 0.05
    }
}
