package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

/** How far the block's sides stand from its axis where the lip starts. */
private const val ACROSS = 34.0

/** How high the block stands under its lip. */
private const val HIGH = 60.0

/** The lip's height. */
private const val LIP = 6.0

/** How far, in degrees, the block's sides lean out going up. */
private const val DRAFT = 3.0

/** How far, in degrees, the lip's walls lean out going up. */
private const val FLARE = 20.0

/** The block's sides, round its axis. */
private const val SIDES = 6

/** Far enough to cut past the whole block. */
private const val FAR = 300.0

/** The round in the bend under the lip. */
private const val BEND = 8.0

/** How nearly, as a share, the rounded block grows as the sharp one does: rounds each ended on its own corner miss by 0.25%. */
private const val ALIKE = 1e-3

/** How far a lip wall is moved. */
private const val MOVE = 0.05

/**
 * A six-sided block, its sides leaning out a little, with a lip leaning out more above it, as the cut bench cup's rim
 * flares over its sides (solid 15, faces 79, 81, 104, 106): at each corner two lip walls and two sides meet at one point.
 * Moved a little, a lip wall parts each of its corners in two, joined by an edge shorter than the bend's rounds set back
 * from the corner, between a lip wall and a side. The bend's rounds, put back, meet each other over that edge, as they met
 * at the corner (refused: each ran on past the short edge's far end).
 */
class PartedRimCornerTest {
    /** The way out of the block's [side]th side. */
    private fun way(side: Int): Vec3 = (2 * PI * side / SIDES).let { Vec3(cos(it), sin(it), 0.0) }

    /** Cuts away all beyond the plane through the block's [side]th side where the lip starts, leaning out [lean] degrees. */
    private fun cutter(side: Int, lean: Double, name: String): Body {
        val tilt = lean * PI / 180
        val out = way(side) * cos(tilt) - Vec3.Z * sin(tilt)
        val along = Vec3.Z cross way(side)
        val up = out cross along
        val origin = way(side) * ACROSS + Vec3.Z * HIGH - along * (FAR / 2) - up * (FAR / 2)
        return Solids.box(Vec3(FAR, FAR, FAR), "$name$side", Frame(origin, out, along)).orThrow()
    }

    private fun cut(body: Body, lean: Double, name: String): Body =
        (0 until SIDES).fold(body) { made, side -> Booleans.subtract(made, cutter(side, lean, name)).orThrow() }

    private val sharp: Body = run {
        val wide = 2 * ACROSS
        val block = cut(box(2 * wide, 2 * wide, HIGH, Vec3(-wide, -wide, 0.0), "block"), DRAFT, "side")
        val lip = cut(box(2 * wide, 2 * wide, LIP, Vec3(-wide, -wide, HIGH), "lip"), FLARE, "wall")
        Booleans.union(block, lip).orThrow()
    }

    private fun isSide(normal: Vec3?) = normal != null && normal.z in -0.1..-1e-3
    private fun isWall(normal: Vec3?) = normal != null && normal.z in -0.5..-0.2

    /** The edges where the lip's walls meet the block's sides: the bend under the lip. */
    private fun bend(body: Body): List<Edge> = body.edges.filter { edge ->
        val normals = body.faces.filter { edge in it.edges }.map(::outward)
        normals.size == 2 && normals.count(::isSide) == 1 && normals.count(::isWall) == 1 &&
            edge.startVertex.position.distanceTo(edge.endVertex.position) > ACROSS / 2
    }

    /** [face]'s outward normal where it is a plane. */
    private fun outward(face: Face): Vec3? = (face.surface as? Plane)?.let { if (face.forward) it.frame.z else -it.frame.z }

    private fun lipWall(body: Body): Face = body.faces.single { face -> outward(face)?.let { it.x > 0.9 && isWall(it) } == true }

    @Test
    fun theBendRoundsMeetOverTheShortEdgeALipWallMovedPartsItsCornersBy() {
        assertEquals(SIDES, bend(sharp).size, "a bend edge under each lip wall")
        val unmoved = Blends.fillet(sharp, bend(sharp), BEND, "bend").orThrow()
        for (by in listOf(MOVE, -MOVE)) {
            val moved = Shells.moveFace(sharp, lipWall(sharp).name, by).orThrow()
            assertEquals(SIDES, bend(moved).size, "the bend's long edges, with a short edge at each corner of the moved wall")
            val rounded = Blends.fillet(moved, bend(moved), BEND, "bend").orThrow()
            assertEquals(emptyList(), BodyCheck.findings(rounded).map { it.message }, "rounded after moving $by")
            val grown = checkedProperties(rounded).volume - checkedProperties(unmoved).volume
            val sharpGrown = checkedProperties(moved).volume - checkedProperties(sharp).volume
            assertNear(sharpGrown, grown, ALIKE, "grown with its bend rounded as without, moved $by:")
        }
    }

    /**
     * The block with its bend rounded, a lip wall moved: the rounds beside it come off, it moves, and they go back, meeting
     * over the short edges as they meet when put on anew. They were mitred into each other, not running on: none rounds
     * the short edge (refused: the round run along it ran past its neighbours).
     */
    @Test
    fun theBendRoundsPutBackMeetOverTheShortEdgeTheMovedWallLeaves() {
        val bent = Blends.fillet(sharp, bend(sharp), BEND, "bend").orThrow()
        for (by in listOf(MOVE, -MOVE)) {
            val wall = lipWall(bent).name
            val moved = Rounds.around(bent, setOf(wall)) { Shells.moveFace(it, wall, by) }.orThrow()
            assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "moved $by")
            val sharpMoved = Shells.moveFace(sharp, lipWall(sharp).name, by).orThrow()
            val sharpGrown = checkedProperties(sharpMoved).volume - checkedProperties(sharp).volume
            val grown = checkedProperties(moved).volume - checkedProperties(bent).volume
            assertNear(sharpGrown, grown, ALIKE, "grown as the sharp block, moved $by:")
        }
    }
}
