package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.BallCut
import dittocad.kernel.construct.BallEnd
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BallEndTest {
    private val fit = Tolerance.DEFAULT

    private fun socket(lip: Double): Body {
        val centre = Vec2(0.0, 0.0)
        val start = Vec2(sqrt(21.0), -2.0)
        val rim = listOf(
            Segment.ArcTo(Vec2(start.x, 2.0), centre, true),
            Segment.LineTo(Vec2(lip, 2.0)),
            Segment.LineTo(Vec2(2.4, 1.8)),
            Segment.ArcTo(Vec2(2.4, -1.8), centre, false),
            Segment.LineTo(Vec2(lip, -2.0)),
            Segment.LineTo(start),
        )
        val profile = Profile(ProfileLoop.Path(start, rim))
        val side = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        return Solids.revolve(profile, side, Axis2(centre, Vec2(0.0, 1.0)), TWO_PI, "socket").orThrow()
    }

    @Test
    fun onlyACompleteWallClosesBothRims() {
        val stock = socket(2.6)
        val flats = stock.faces.filter { it.surface is Plane }
        val outer = stock.faces.single { it.forward && it.surface is Sphere }.surface as Sphere
        val inner = stock.faces.single { !it.forward && it.surface is Sphere }
        val mouths = stock.faces.filter { it.surface is Cone }.toSet()
        assertNull(BallEnd(stock, 0.9, fit).socket(flats, outer))
        val wide = socket(3.5)
        assertNull(BallEnd(wide, 1.0, fit).socket(wide.faces.filter { it.surface is Plane }, outer))
        val counts = listOf(10, 1000).map { count ->
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
            val body = Body(stock.faces + boxes)
            var seen = 0
            val end = BallEnd(body, 1.0, fit) { face ->
                seen++
                body.facesBeside(face)
            }
            assertEquals(mouths to inner, end.socket(flats, outer))
            seen
        }
        assertEquals(listOf(4, 4), counts)
    }

    @Test
    fun theOffsetTaperRunsFromTheShaftToTheTangentCircle() {
        val sphere = Sphere(Frame.WORLD, 5.0)
        val taper = Cone(Frame.WORLD, 6.25, 0.75)
        val base = Circle(Frame.WORLD.copy(origin = Vec3.Z * -5.0), 2.5)
        val cut = BallCut(sphere, taper, base, 1.0, fit)
        val tool = assertNotNull(cut.tool())
        val neck = 1.5 * 1.5 / 3.0
        val frustum = (3.2 * 3.2 + 3.2 * 1.5 + 1.5 * 1.5) * (5.0 - 2.4 - 1.0 / 3.0) / 3.0
        assertNear(PI * (6.0 * 6.0 * 11.0 - neck - frustum), checkedProperties(tool).volume)
        assertNull(cut.isolated(box(1.0, 1.0, 1.0, Vec3.Z * 3.0), emptySet()))
    }
}
