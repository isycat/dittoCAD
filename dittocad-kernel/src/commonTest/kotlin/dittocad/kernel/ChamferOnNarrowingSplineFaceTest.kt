package dittocad.kernel

import dittocad.kernel.blend.CarriedChamferContext
import dittocad.kernel.blend.ChamferAsk
import dittocad.kernel.blend.ChamferCurveSweep
import dittocad.kernel.blend.Section
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.runOnPastBorders
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A chamfer along the top of a curved wall narrower than the chamfer's distance (Felni's rim: 0.5 mm chamfers beside
 * B-spline faces from 0.17 mm to 1 mm wide). The chamfer's edge on the wall is found on the wall's surface carried on
 * past its foot: not on a straight line out from the edge, which along an edge where the wall is wide in places and
 * narrow in others left a step of microns between the two that the chamfer's swept face followed down to micron-long
 * spans, which a cut then searched for seconds.
 */
class ChamferOnNarrowingSplineFaceTest {
    @Test
    fun theChamfersEdgeOnACurvedWallNarrowerThanItsDistanceLiesOnTheWallCarriedOn() {
        val body = wall()
        val top = body.edges.single { edge ->
            val faces = body.facesOn(edge)
            faces.any { (it.surface as? Plane)?.frame?.origin?.z == HIGH } && faces.any { it.surface is BSplineSurface }
        }
        val faces = body.facesOn(top)
        val wall = faces.single { it.surface is BSplineSurface }
        val fit = Tolerance.DEFAULT
        val ask = ChamferAsk(body, listOf(top), emptySet(), Section.Flat(DISTANCE), "c", fit)
        val sweep = ChamferCurveSweep(CarriedChamferContext(ask, top, faces))
        val carriedOn = (wall.surface as BSplineSurface).runOnPastBorders(DISTANCE * 2, fit)
        val stations = (0..STATIONS).map { LONG * it / STATIONS }
        val off = stations.map { x ->
            val p = Vec3(x, TOP_IN, HIGH)
            val down = (wall.normalAt(p) cross Vec3.X).normalized().let { if (it.z > 0.0) -it else it }
            val q = sweep.offsetOnSurface(wall, p, Vec3.X, down, DISTANCE)
            x to abs(carriedOn.signedDistance(q))
        }
        assertTrue(off.all { (_, gap) -> gap <= fit.linear }, "off the wall carried on: ${off.filter { it.second > fit.linear }}")
    }

    /** A bar along x whose side wall, [DROP] tall, less than the chamfer's distance, leans out more as it falls from the top. */
    private fun wall(): Body {
        val bulge = BSplineCurve(
            3,
            listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
            listOf(
                Vec3(TOP_IN, HIGH, 0.0),
                Vec3(TOP_IN - LEAN, HIGH - DROP / 3, 0.0),
                Vec3(TOP_IN - LEAN * 3, HIGH - DROP * 2 / 3, 0.0),
                Vec3(
                    0.0,
                    HIGH - DROP,
                    0.0,
                ),
            ),
        )
        val outline = ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(DEEP, 0.0)),
                Segment.LineTo(Vec2(DEEP, HIGH)),
                Segment.LineTo(Vec2(TOP_IN, HIGH)),
                Segment.CurveTo(Vec2(0.0, HIGH - DROP), bulge),
                Segment.LineTo(Vec2(0.0, 0.0)),
            ),
        )
        return Solids.extrude(Profile(outline), Frame(Vec3.ZERO, Vec3.Y, Vec3.Z), LONG, "b").orThrow()
    }

    private companion object {
        const val LONG = 40.0
        const val LEAN = 0.05
        const val TOP_IN = 0.3
        const val DROP = 0.3
        const val DEEP = 10.0
        const val HIGH = 2.0
        const val DISTANCE = 0.5
        const val STATIONS = 16
    }
}
