package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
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

/** How far the pocket's sides stand from its axis where the lip starts. */
private const val ACROSS = 32.0

/** How deep the pocket is under its lip. */
private const val DEEP = 60.0

/** The lip's height. */
private const val LIP = 6.0

/** How far, in degrees, the pocket's sides lean out going up. */
private const val DRAFT = 3.0

/** How far, in degrees, the lip's walls lean out going up. */
private const val FLARE = 20.0

/** The pocket's sides, round its axis. */
private const val SIDES = 6

/** Far enough to cut past the whole pocket. */
private const val FAR = 300.0

/** The round on the bend from a side up to the lip wall over it. */
private const val BEND = 10.0

/** How nearly, as a share, the rounded pocket grows as the sharp one does. */
private const val ALIKE = 1e-3

/** How far a lip wall is moved. */
private const val MOVE = 0.05

/**
 * A block with a six-sided pocket, its sides leaning out a little, with a lip leaning out more above them, as the inside of
 * the cut bench cup flares at its rim (solid 15, faces 16, 18, 42, 44): at each corner two lip walls and two sides meet at
 * one point, and the bends between them are rounded outward. Moved a little, a lip wall parts each of its corners in two,
 * joined by a short edge between a lip wall and a side. The bends' rounds meet each other over that edge in one seam, on
 * either side of the moved wall (refused on one side: a face that runs along the short edge from its far end lost the
 * cut its round ends on, the short edge gone).
 */
class PartedPocketCornerTest {
    /** The way out of the pocket's [side]th side. */
    private fun way(side: Int): Vec3 = (2 * PI * side / SIDES).let { Vec3(cos(it), sin(it), 0.0) }

    /** Cuts away all beyond the plane through the pocket's [side]th side where the lip starts, leaning out [lean] degrees. */
    private fun cutter(side: Int, lean: Double, name: String): Body {
        val tilt = lean * PI / 180
        val out = way(side) * cos(tilt) - Vec3.Z * sin(tilt)
        val along = Vec3.Z cross way(side)
        val up = out cross along
        val origin = way(side) * ACROSS + Vec3.Z * DEEP - along * (FAR / 2) - up * (FAR / 2)
        return Solids.box(Vec3(FAR, FAR, FAR), "$name$side", Frame(origin, out, along)).orThrow()
    }

    private fun cut(body: Body, lean: Double, name: String): Body =
        (0 until SIDES).fold(body) { made, side -> Booleans.subtract(made, cutter(side, lean, name)).orThrow() }

    private val sharp: Body = run {
        val wide = 2 * ACROSS
        val hole = cut(box(2 * wide, 2 * wide, DEEP, Vec3(-wide, -wide, 0.0), "hole"), DRAFT, "side")
        val lip = cut(box(2 * wide, 2 * wide, 2 * LIP, Vec3(-wide, -wide, DEEP), "lip"), FLARE, "wall")
        val block = box(3 * wide, 3 * wide, DEEP + LIP + ACROSS, Vec3(-1.5 * wide, -1.5 * wide, -ACROSS), "block")
        Booleans.subtract(block, Booleans.union(hole, lip).orThrow()).orThrow()
    }

    private fun isSide(normal: Vec3?) = normal != null && normal.z in 1e-3..0.1
    private fun isWall(normal: Vec3?) = normal != null && normal.z in 0.2..0.5

    private fun normals(body: Body, edge: Edge) = body.faces.filter { edge in it.edges }.map(::outward)

    /** The edges where the lip's walls meet the pocket's sides: the bend under the lip. */
    private fun bend(body: Body): List<Edge> = body.edges.filter { edge ->
        val normals = normals(body, edge)
        normals.size == 2 && normals.count(::isSide) == 1 && normals.count(::isWall) == 1 &&
            edge.startVertex.position.distanceTo(edge.endVertex.position) > ACROSS / 2
    }

    /** [face]'s outward normal where it is a plane. */
    private fun outward(face: Face): Vec3? = (face.surface as? Plane)?.let { if (face.forward) it.frame.z else -it.frame.z }

    private fun lipWall(body: Body): Face = body.faces.single { face -> outward(face)?.let { it.x < -0.9 && isWall(it) } == true }

    @Test
    fun theBendRoundsMeetOverTheShortEdgeOnBothSidesOfAMovedLipWall() {
        assertEquals(SIDES, bend(sharp).size, "a bend edge under each lip wall")
        val unmoved = Blends.fillet(sharp, bend(sharp), BEND, "bend").orThrow()
        for (by in listOf(MOVE, -MOVE)) {
            val moved = Shells.moveFace(sharp, lipWall(sharp).name, by).orThrow()
            val rounded = Blends.fillet(moved, bend(moved), BEND, "bend").orThrow()
            assertEquals(emptyList(), BodyCheck.findings(rounded).map { it.message }, "rounded after moving $by")
            val grown = checkedProperties(rounded).volume - checkedProperties(unmoved).volume
            val sharpGrown = checkedProperties(moved).volume - checkedProperties(sharp).volume
            assertNear(sharpGrown, grown, ALIKE, "grown with its bend rounded as without, moved $by:")
        }
    }
}
