package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A pocket shut by a lid of no thickness is a defect, however well its faces close. */
class LidCheckTest {
    private fun block(corner: Vec2, width: Double, deep: Double): Body =
        Solids.extrude(Profile.rectangle(width, deep, corner), Frame.WORLD, HIGH, "block").orThrow()

    /** A block with a pocket cut in from its front and through its top. */
    private fun notched(): Body =
        Booleans.subtract(block(Vec2(0.0, 0.0), WIDE, WIDE), block(Vec2(LEFT, -1.0), RIGHT - LEFT, DEEP + 1.0)).orThrow()

    private fun Body.top(): Face = faces.single { face -> face.surface is Plane && face.edges.all { abs(it.midpoint.z - HIGH) < NEAR } }

    /** The top of [body] left whole over its pocket, and under it a lid that shuts the pocket. */
    private fun shut(body: Body): Body {
        val top = body.top()
        val uses = top.loops.single().coedges
        val inPocket = { use: Coedge -> use.edge.midpoint.let { it.x in LEFT - NEAR..RIGHT + NEAR && it.y in NEAR..DEEP + NEAR } }
        val first = uses.indices.single { inPocket(uses[it]) && !inPocket(uses[(it + uses.size - 1) % uses.size]) }
        val (rim, rest) = (uses.drop(first) + uses.take(first)).partition(inPocket)
        val (from, to) = rim.first().startVertex to rim.last().endVertex
        val way = to.position - from.position
        val mouth = Edge(Line(from.position, way.normalized()), 0.0, way.length, from, to)
        val whole = Face(top.surface, top.forward, listOf(Loop(listOf(Coedge(mouth, true)) + rest)), top.name)
        val lid = Face(top.surface, !top.forward, listOf(Loop(rim + Coedge(mouth, false))), FaceName("lid"))
        return Body(body.faces.map { if (it === top) whole else it } + lid)
    }

    @Test
    fun aPocketShutByALidOfNoThicknessIsFound() {
        val open = notched()
        assertEquals(emptyList(), BodyCheck.findings(open))
        val shut = shut(open)
        assertEquals(open.properties.volume, shut.properties.volume, NEAR)
        val finding = BodyCheck.findings(shut).single()
        assertEquals(setOf(FaceName("lid"), open.top().name), finding.faces.toSet())
        assertEquals(1, BodyCheck.newFindings(shut, listOf(open), Tolerance.DEFAULT).size, "found of the changed faces alone")
    }

    /** What a cut round leaves beside the flat it touches thins to nothing at their edge, and is no lid. */
    @Test
    fun aRoundRunningOutOntoAFlatIsNoLid() {
        val side = ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(WIDE, 0.0)),
                Segment.LineTo(Vec2(WIDE, WIDE)),
                Segment.ArcTo(Vec2(0.0, 0.0), Vec2(0.0, WIDE), counterclockwise = false),
            ),
        )
        val horn = Solids.extrude(Profile(side), Frame.WORLD, HIGH, "horn").orThrow()
        assertTrue(BodyCheck.findings(horn).isEmpty(), "${BodyCheck.findings(horn)}")
    }

    private companion object {
        const val WIDE = 10.0
        const val HIGH = 4.0
        const val LEFT = 3.0
        const val RIGHT = 6.0
        const val DEEP = 2.0
        const val NEAR = 1e-9
    }
}
