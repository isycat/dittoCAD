package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals

private const val ROOT = 0.4
private const val FLOOR = 14.0
private const val OUT = 20.0
private const val AT = 20.0
private const val LEAN = 20.0 * PI / 180.0
private const val PAST = 0.5
private const val SPAN = 200.0
private val KNOTS = listOf(0.0, 0.0, 1.0, 1.0)

/**
 * A groove's flank moved further than the flat root beside it is wide (the teeth of a rack cut in a file's column, a
 * scale's marks: half the flat faces of such solids would not be moved half a millimetre). The root closes and the
 * flank meets the one across it, where the two lean apart; where they stand square to the root, moved past the one
 * across it, it fills the groove.
 */
class GrooveFlankTest {
    /** A groove across the way out from the Z axis at [AT] up it, its root [root] wide at [FLOOR] out and its far flank [nearer]. */
    private fun groove(lean: Double, root: Double = ROOT, nearer: Double = 0.0): Body {
        val slope = tan(lean)
        // The far flank moved towards the near one along its own normal lies that much nearer along the root, and
        // the two meet above the root's level once it is nearer by more than the root is wide.
        val shift = nearer / cos(lean)
        val foot = if (shift > root) FLOOR + (shift - root) / (2 * slope) else FLOOR
        val near = { out: Double -> AT - root / 2 - (out - FLOOR) * slope }
        val far = { out: Double -> AT + root / 2 + (out - FLOOR) * slope - shift }
        val corners = listOf(Vec2(near(foot), foot), Vec2(near(OUT), OUT), Vec2(far(OUT), OUT), Vec2(far(foot), foot))
            .distinctBy { (it.x * 1e9).toLong() to (it.y * 1e9).toLong() }
        val path = (corners.drop(1) + corners.first()).map(Segment::LineTo)
        return Solids.extrude(
            Profile(ProfileLoop.Path(corners.first(), path)),
            Frame(Vec3(0.0, -OUT, 0.0), Vec3.Z, Vec3.X),
            2 * OUT,
            "g",
        ).orThrow()
    }

    private fun column(groove: Body): Body =
        Booleans.subtract(cylinder(17.5, 60.0, Frame(Vec3.ZERO, -Vec3.X, -Vec3.Y), "col"), groove).orThrow()

    private fun block(groove: Body): Body = Booleans.subtract(box(17.0, 30.0, 60.0, Vec3(0.0, -15.0, 0.0), "col"), groove).orThrow()

    /** [body] with each of its groove's flat faces on a B-spline of one degree each way spanning its plane. */
    private fun splined(body: Body): Body = Body(
        body.faces.map { face ->
            val plane = face.surface as? Plane
            if (plane == null || !face.name.value.startsWith("g.")) return@map face
            val (o, x, y) = Triple(plane.frame.origin, plane.frame.x * SPAN, plane.frame.y * SPAN)
            val flat = BSplineSurface(1, 1, KNOTS, KNOTS, listOf(listOf(o - x - y, o - x + y), listOf(o + x - y, o + x + y)))
            val middle = face.edges.first().midpoint
            Face(flat, (flat.normal(flat.parameters(middle)) dot face.normalAt(middle)) > 0.0, face.loops, face.name)
        },
    )

    /** The flank of [body]'s groove further up the axis. */
    private fun farFlank(body: Body): FaceName = body.faces.filter { it.name.value.startsWith("g.") }
        .maxBy { face -> face.edges.sumOf { it.midpoint.z } / face.edges.size }.name

    @Test
    fun aFlankMovedPastTheRootOfAGrooveInABlockMeetsTheFlankAcrossIt() {
        val block = block(groove(LEAN))
        val moved = Shells.moveFace(block, farFlank(block), PAST).orThrow()
        assertNear(checkedProperties(block(groove(LEAN, nearer = PAST))).volume, checkedProperties(moved).volume, what = "the groove a V:")
        assertEquals(block.faces.size - 1, moved.faces.size, "the root is gone")
    }

    @Test
    fun aFlankMovedPastTheRootOfAGrooveInAColumnMeetsTheFlankAcrossIt() {
        val column = column(groove(LEAN))
        val moved = Shells.moveFace(column, farFlank(column), PAST).orThrow()
        assertNear(checkedProperties(column(groove(LEAN, nearer = PAST))).volume, checkedProperties(moved).volume, what = "the groove a V:")
        assertEquals(column.faces.size - 1, moved.faces.size, "the root is gone")
    }

    /** The same, the groove's flat faces written as B-splines through their planes, as a file may write them. */
    @Test
    fun aFlankMovedPastTheRootOfAGrooveWrittenAsSplinesMeetsTheFlankAcrossIt() {
        val block = splined(block(groove(LEAN)))
        val moved = Shells.moveFace(block, farFlank(block), PAST).orThrow()
        assertNear(checkedProperties(block(groove(LEAN, nearer = PAST))).volume, checkedProperties(moved).volume, what = "the groove a V:")
        assertEquals(block.faces.size - 1, moved.faces.size, "the root is gone")
    }

    @Test
    fun aFlankMovedShortOfTheRootsWidthLeavesTheRootNarrower() {
        val column = column(groove(LEAN))
        val moved = Shells.moveFace(column, farFlank(column), ROOT / 2).orThrow()
        assertNear(
            checkedProperties(column(groove(LEAN, nearer = ROOT / 2))).volume,
            checkedProperties(moved).volume,
            what = "a narrower root:",
        )
        assertEquals(column.faces.size, moved.faces.size, "every face is still there")
    }

    @Test
    fun aWallMovedPastTheWallAcrossASquareGrooveFillsIt() {
        val column = column(groove(0.0))
        val moved = Shells.moveFace(column, farFlank(column), PAST).orThrow()
        val whole = cylinder(17.5, 60.0, Frame(Vec3.ZERO, -Vec3.X, -Vec3.Y), "col")
        assertNear(checkedProperties(whole).volume, checkedProperties(moved).volume, what = "no groove left:")
        assertEquals(whole.faces.size, moved.faces.size, "a plain column: ${moved.faces.map { it.name.value }}")
    }
}
