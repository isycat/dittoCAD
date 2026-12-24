package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.meeting
import dittocad.kernel.topology.transformed
import kotlin.math.abs
import kotlin.math.atan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val LONG = 10.0
private const val HIGH = 8.0

/** The height of the edge the front of the block bends at, its lower face rising to it, curved, a little over one in two. */
private const val BEND = 4.0

/** How far a file's edge at the block's foot strays off its faces: the cut is worked at that fit. */
private const val STRAY = 9e-4

/** How far under the bend the cut passes at either end, of the tolerance the two solids meet at: within it at both. */
private const val LITTLE = 0.2
private const val MOST = 0.9

/** What the stray edge itself may move the volume by, of a block 400 mm3 large. */
private const val SAME_VOLUME = 0.1

/** A block along x whose curved front leans back up to a bend at [BEND], and on more steeply from there. */
private fun bentBlock(): Body {
    val (top, bend, brow) = listOf(Vec2(3.0, HIGH), Vec2(2.0, BEND), Vec2(0.0, BEND - 1.0))
    val sides = listOf(
        Segment.LineTo(Vec2(8.0, 0.0)),
        Segment.LineTo(Vec2(8.0, HIGH)),
        Segment.LineTo(top),
        curved(top, Vec2(2.4, 6.1), bend),
        curved(bend, Vec2(1.1, 3.4), brow),
        Segment.LineTo(Vec2(0.0, 0.0)),
    )
    return Solids.extrude(Profile(ProfileLoop.Path(Vec2(0.0, 0.0), sides)), Frame(Vec3.ZERO, Vec3.Y, Vec3.Z), LONG, "block").orThrow()
}

private fun curved(from: Vec2, by: Vec2, to: Vec2): Segment.CurveTo {
    val points = listOf(from, by, to).map { Vec3(it.x, it.y, 0.0) }
    return Segment.CurveTo(to, BSplineCurve(2, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), points))
}

/** [block] with its edge along x at the foot of its back moved [STRAY] out of both faces, as a file's fitted edge lies. */
private fun loosenedAtTheFoot(block: Body): Body {
    val foot = block.edges.single { edge -> edge.midpoint.let { abs(it.y - 8.0) < 1e-9 && abs(it.z) < 1e-9 } }
    val line = foot.curve as Line
    val moved = Edge(Line(line.origin + Vec3(0.0, STRAY, -STRAY), line.direction), foot.start, foot.end, foot.startVertex, foot.endVertex)
    val retraced = { loop: Loop -> Loop(loop.coedges.map { if (it.edge === foot) Coedge(moved, it.forward) else it }) }
    return Body(block.faces.map { Face(it.surface, it.forward, it.loops.map(retraced), it.name, it.origins) })
}

class PlaneByACornerTest {
    /**
     * A flat cut level with a bend in a block's front, under it by less than the accuracy its file is worked at. The
     * lower face reaches past the cut by no more than that and was taken to lie on one side of it, while an end of it
     * crossed the cut further from the bend than that: the cuts on the block's sides led to none across it.
     */
    @Test
    fun aCutPassingABendWithinAFilesFitIsMade() {
        listOf(MOST to MOST, LITTLE to MOST, MOST to LITTLE).forEach { (near, far) -> requireCut(near, far) }
    }

    /** The cut under the bend by [near] of the tolerance at the block's one end, and by [far] of it at the other. */
    private fun requireCut(near: Double, far: Double) {
        val block = loosenedAtTheFoot(bentBlock())
        val fit = Tolerance.DEFAULT.meeting(block).linear
        assertTrue(fit > Tolerance.DEFAULT.linear, "the block is worked on at its file's fit")
        val fall = atan((far - near) * fit / LONG)
        val corner = Vec3(0.0, 0.0, BEND - near * fit)
        val tool = box(LONG + 2.0, 12.0, HIGH, corner - Vec3(1.0, 1.0, 0.0)).transformed(Transform.rotation(Vec3.Y, fall, corner))
        val left = Booleans.subtract(block, tool).orThrow()
        assertEquals(
            emptyList(),
            BodyCheck.findingsSince(left, listOf(block), Tolerance.DEFAULT.meeting(block)).map {
                it.message
            },
            "a sound solid",
        )
        val (made, right) = listOf(left, Booleans.subtract(bentBlock(), tool).orThrow()).map { MassProperties.of(it).volume }
        assertTrue(abs(made - right) <= SAME_VOLUME, "the loose block keeps $made, the true one $right")
    }
}
