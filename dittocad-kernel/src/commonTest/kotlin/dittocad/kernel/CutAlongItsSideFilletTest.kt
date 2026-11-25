package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A pocket with round corners, its floor rounded all the way round, then the front of the block cut off by a sloped
 * plane that runs through the top of the floor fillet where its sides meet the front corners: the front wall and the
 * corner walls go, and the fillet there keeps its floor edge alone (the door stop's radius 8 pocket fillet). Deleting the
 * fillet deletes the fillet, as Delete with heal does anywhere: the floor carries on flat out to the front, the side walls
 * run down to it and on to the front, and nothing stands where the cut-away walls stood. It is the block with a pocket
 * whose floor was never rounded, open to the front, cut by the same plane. A chamfer there comes off the same way.
 */
class CutAlongItsSideFilletTest {
    private val block = box(BLOCK_WIDE, BLOCK_BACK - BLOCK_FRONT, BLOCK_TALL, Vec3(-BLOCK_WIDE / 2, BLOCK_FRONT, 0.0), "block")

    /** The pocket's cutter from [front] to its back, its back corners rounded, and its front ones where [rounded]. */
    private fun pocket(front: Double, rounded: Boolean): Body {
        val cutter = box(WIDE, BACK - front, TALL, Vec3(-WIDE / 2, front, FLOOR), "pocket")
        val upright = cutter.edges.filter { edge -> isUpright(edge) && (rounded || edge.startVertex.position.y > 0.0) }
        return Blends.fillet(cutter, upright, CORNER, "corner").orThrow()
    }

    private fun isUpright(edge: Edge): Boolean {
        val (a, b) = edge.startVertex.position to edge.endVertex.position
        return abs(a.x - b.x) < 1e-9 && abs(a.y - b.y) < 1e-9
    }

    /**
     * All above the sloped plane through the top of the floor fillet where the pocket's straight sides end, rising to
     * the back: far below the floor at the block's front.
     */
    private val above: Body = run {
        val size = BLOCK_BACK * 8
        val rise = Vec3(0.0, 1.0, SLOPE).let { it / it.length }
        Solids.extrude(
            Profile.rectangle(size, size, Vec2(-size / 2, -size / 2)),
            Frame(Vec3(0.0, SIDE_ENDS, FLOOR + ROUND - BELOW), Vec3.X, rise),
            size,
            "slope",
        ).orThrow()
    }

    private fun rounded(): Body = treated { body, edges -> Blends.fillet(body, edges, ROUND, "round", chain = true) }

    private fun chamfered(): Body = treated { body, edges -> Blends.chamfer(body, edges, ROUND, "round", chain = true) }

    /** The pocketed block with its floor's edges [treat]ed, then cut by the slope. */
    private fun treated(treat: (Body, List<Edge>) -> dittocad.kernel.diagnostics.Outcome<Body>): Body {
        val pocketed = Booleans.subtract(block, pocket(POCKET_FRONT, rounded = true)).orThrow()
        val floor = pocketed.faces.single { face ->
            (face.surface as? Plane)?.let {
                abs(it.frame.origin.z - FLOOR) < 1e-9 &&
                    abs(abs(it.frame.z.z) - 1.0) < 1e-9
            } ==
                true
        }
        return Booleans.subtract(treat(pocketed, floor.edges).orThrow(), above).orThrow()
    }

    @Test
    fun theSlopeCutsTheFilletAlongItsSideAtTheFront() {
        val body = rounded()
        val round = body.faces.filter { it.name.value.startsWith("round") }
        assertTrue(
            round.any {
                it.surface is Cylinder
            } && round.any { it.surface is Torus },
            "the fillet's pieces: ${round.map { it.surface::class.simpleName }}",
        )
        val front = round.single { face ->
            face.surface is Cylinder &&
                face.edges.all { edge -> edge.startVertex.position.y < SIDE_ENDS + 1e-6 }
        }
        val onFloor = front.edges.count { edge -> listOf(edge.startVertex, edge.endVertex).all { abs(it.position.z - FLOOR) < 1e-9 } }
        val onWall = front.edges.count { edge -> listOf(edge.startVertex, edge.endVertex).all { abs(it.position.y - POCKET_FRONT) < 1e-9 } }
        assertEquals(1 to 0, onFloor to onWall, "the front piece keeps its floor edge alone")
    }

    @Test
    fun deletingTheFilletLeavesTheFloorFlatOutToTheFront() {
        val body = rounded()
        val round = body.faces.first { it.name.value.startsWith("round") && it.surface is Cylinder }.name
        val deleted = Heals.deleteFaces(body, setOf(round)).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(deleted).map { it.message }, "the check")
        assertEquals(emptyList(), deleted.faces.map { it.name.value }.filter { it.startsWith("round") }, "the fillet's faces left")
        // The pocket never rounded at its floor, its sides carried on straight out through the block's front.
        val open = Booleans.subtract(Booleans.subtract(block, pocket(BLOCK_FRONT * 2, rounded = false)).orThrow(), above).orThrow()
        assertNear(open.properties.volume, deleted.properties.volume, 1e-9, "beside the pocket never rounded, open to the front:")
    }

    @Test
    fun deletingAChamferCutTheSameWayLeavesTheFloorFlatOutToTheFront() {
        val body = chamfered()
        val chamfer = body.faces.first { it.name.value.startsWith("round") && it.surface is Plane }.name
        // Delete on one face of a chamfer takes the chamfer, round its corners.
        val all = body.faces.map { it.name }.filter { it.value.startsWith("round") }.toSet()
        val whole = assertNotNull(Heals.wholeOf(body, setOf(chamfer)), "the chamfer it is a piece of")
        assertEquals(all, whole, "the whole chamfer")
        val deleted = Heals.deleteFaces(body, whole).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(deleted).map { it.message }, "the check")
        assertEquals(emptyList(), deleted.faces.map { it.name.value }.filter { it.startsWith("round") }, "the chamfer's faces left")
        val open = Booleans.subtract(Booleans.subtract(block, pocket(BLOCK_FRONT * 2, rounded = false)).orThrow(), above).orThrow()
        assertNear(open.properties.volume, deleted.properties.volume, 1e-9, "beside the pocket never chamfered, open to the front:")
    }

    private companion object {
        const val BLOCK_WIDE = 50.0
        const val BLOCK_FRONT = -22.0
        const val BLOCK_BACK = 30.0
        const val BLOCK_TALL = 30.0
        const val WIDE = 40.0
        const val POCKET_FRONT = -20.0
        const val BACK = 25.0
        const val TALL = 40.0
        const val FLOOR = 15.0
        const val CORNER = 8.0
        const val ROUND = 4.0
        const val SLOPE = 0.3

        /** How far below the top of the fillet where the sides end the plane runs: it cuts the sides a little too. */
        const val BELOW = 0.5

        /** Where the pocket's straight sides end at the front, the front corners beginning. */
        const val SIDE_ENDS = POCKET_FRONT + CORNER
    }
}
