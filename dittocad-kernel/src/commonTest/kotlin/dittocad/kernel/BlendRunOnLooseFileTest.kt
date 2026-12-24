package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.over
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

private const val WIDE = 40.0
private const val DEEP = 30.0
private const val HIGH = 15.0
private const val CORNER = 6.0
private const val RADIUS = 2.0

/** How far a wall turns where it runs on into its corner's round: by less than the rest of the file is laid to over the fillet. */
private const val TURN = 1e-4

/** How far the plate's top slants, so its corner's edge is no arc. */
private const val SLANT = 0.05

/** A fillet along a wall and on round its corner and past it, in a file that lays one edge further off its faces than any fit holds. */
class BlendRunOnLooseFileTest {
    /** A plate with a slanted top, whose wall runs on into the round of its corner, all but smoothly. */
    private fun plate(): Body {
        val centre = Vec2(WIDE - CORNER * cos(TURN), DEEP - CORNER - CORNER * sin(TURN))
        val end = Vec2(centre.x, centre.y + CORNER)
        val outline = ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(WIDE, 0.0)),
                Segment.LineTo(Vec2(WIDE, DEEP - CORNER)),
                Segment.ArcTo(end, centre, true),
                Segment.LineTo(Vec2(0.0, end.y)),
                Segment.LineTo(Vec2(0.0, 0.0)),
            ),
        )
        val upright = Solids.extrude(Profile(outline), Frame.WORLD, HIGH, "plate").orThrow()
        val slanted = Frame(Vec3(-WIDE, -DEEP, HIGH / 2), Vec3(cos(SLANT), 0.0, sin(SLANT)), Vec3.Y)
        return Booleans.subtract(upright, Solids.box(Vec3(4 * WIDE, 3 * DEEP, 3 * HIGH), "above", slanted).orThrow()).orThrow()
    }

    /** A block away from the plate, its top laid [by] above the edges round it. */
    private fun laidLoosely(by: Double, x: Double, name: String): List<Face> {
        val block = box(HIGH, HIGH, HIGH, Vec3.X * x, name)
        val top = block.facesAnswering(FaceName("$name.top")).single()
        val plane = top.surface as Plane
        val raised = Face(Plane(plane.frame.copy(origin = plane.frame.origin + Vec3.Z * by)), top.forward, top.loops, top.name)
        return block.faces.map { if (it === top) raised else it }
    }

    @Test
    fun aFilletRunsOnAsNearlyAsTheRestOfAFileFitsWhereOneEdgeLiesFurtherOff() {
        val plate = plate()
        val filed = Body(plate.faces + laidLoosely(LOOSEST_FIT / 2, 2 * WIDE, "fitted") + laidLoosely(3 * LOOSEST_FIT, 3 * WIDE, "loose"))
        assertEquals(Tolerance.DEFAULT, Tolerance.DEFAULT.over(filed), "one edge too loose to work the whole file to")
        // The slanted top's edges but the two on the straight-cornered sides: the wall's, the round's and the one past it.
        val top = filed.facesAnswering(FaceName("above.bottom")).single()
        val run = top.edges.filter { edge -> edge.midpoint.let { it.x > 1.0 && it.y > 1.0 } }
        assertEquals(3, run.size, "the edges from the wall round the corner")
        val made = Blends.fillet(filed, run, RADIUS, "f").orThrow()
        val pieces = made.faces.filter { it.name.value.startsWith("f[") }.map { it.name.value }
        assertEquals(run.size, pieces.size, "a piece along each edge, and nothing between them: $pieces")
    }
}
