package dittocad.kernel

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.test.Test
import kotlin.test.assertEquals

private const val BASE = 10.0
private const val HEIGHT = 9.8
private const val TIP = 0.2
private const val DEEP = 4.0
private val KNOTS = listOf(0.0, 0.0, 1.0, 1.0)

/**
 * A narrow face between two that lean together, as the flat a file leaves at a wedge's tip, written as a B-spline
 * through its plane, one side upright and the other leaning: pulled out it narrows and closes where the two meet, and
 * goes no further. Pulled past that, the tip is gone and the wedge is sharp. (A plane there is a chamfer.)
 */
class FaceClosesTest {
    /** A wedge [BASE] wide at its foot, its tip cut flat [TIP] wide at [HEIGHT] up, one side upright and the other leaning in. */
    private fun wedge(): Body = written(
        Solids.extrude(
            Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(BASE, 0.0), Vec2(BASE, HEIGHT), Vec2(BASE - TIP, HEIGHT))),
            Frame.WORLD,
            DEEP,
            "w",
        ).orThrow(),
    )

    /** [body] with its tip on a B-spline of one degree each way spanning the tip's plane. */
    private fun written(body: Body): Body = body.faces.maxBy { it.bounds.center.y }.let { tip ->
        val frame = (tip.surface as Plane).frame
        val (o, x, y) = Triple(frame.origin, frame.x * BASE, frame.y * BASE)
        val flat = BSplineSurface(1, 1, KNOTS, KNOTS, listOf(listOf(o - x - y, o - x + y), listOf(o + x - y, o + x + y)))
        val middle = tip.edges.first().midpoint
        val written = Face(flat, (flat.normal(flat.parameters(middle)) dot tip.normalAt(middle)) > 0.0, tip.loops, tip.name)
        Body(body.faces.map { if (it === tip) written else it })
    }

    /** How far out the tip goes before it closes: where the leaning side, [BASE] less [TIP] in over [HEIGHT], meets the upright one. */
    private val closesAt = TIP * HEIGHT / (BASE - TIP)

    private fun tip(body: Body) = body.faces.maxBy { it.bounds.center.y }.name

    @Test
    fun aTipPulledShortOfWhereItClosesGetsNarrower() {
        val body = wedge()
        val by = closesAt / 2
        val moved = Shells.moveFace(body, tip(body), by).orThrow()
        val narrower = TIP - TIP * by / closesAt
        assertNear(checkedProperties(body).volume + (TIP + narrower) / 2 * by * DEEP, checkedProperties(moved).volume)
        assertEquals(body.faces.size, moved.faces.size, "every face is still there")
    }

    @Test
    fun aTipPulledPastWhereItClosesIsGoneAndTheWedgeSharp() {
        val body = wedge()
        val moved = Shells.moveFace(body, tip(body), 2 * closesAt).orThrow()
        assertNear(BASE * (HEIGHT + closesAt) / 2 * DEEP, checkedProperties(moved).volume, what = "the wedge closed to its edge")
        assertEquals(body.faces.size - 1, moved.faces.size, "the tip is gone")
    }
}
