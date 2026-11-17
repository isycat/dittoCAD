package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val RADIUS = 20.0
private const val HIGH = 10.0
private const val ROUND = 0.5
private const val HOLE = 4.0
private const val HOLE_AT = 17.0

// Where a hole stands that only nicks the round: it crosses the line the round touches the wall along twice, 0.65 mm apart.
private const val NICK_AT = 23.3
private const val NICK_MOVE = 0.5
private const val SHORT_MOVE = 0.05

// The Wabeco plate's draft, one degree, as the slope of its cones.
private const val DRAFT = 0.017455064928217624

// The Wabeco plate's resolution as its file holds it, in millimetres.
private const val FILE_RESOLUTION = 0.0015411169065072672

/**
 * Report: the Wabeco round plate's raised ring ("Plateau rond", Extrusion3.face121) pushed down 1 or 2 mm was refused.
 * The ring's wall leans by a degree and its top rim is rounded, so the round is made anew beside the wall as the top
 * moves; holes that narrow upwards cut through the round. Each corner of round, wall and hole lies where the hole
 * crosses the line the round touches the wall along. It was put at the round's foot nearest where it stood, as far off
 * the hole as the move takes it round the hole's lean: at a file's resolution that passed for on it, and the edge
 * between wall and hole then missed its corner.
 */
class SlottedPlatePullTest {
    /** A disc [HIGH] tall whose wall leans in by [DRAFT], its top rim rounded [ROUND], two holes narrowing upwards through that round. */
    private fun plate(holeAt: Double = HOLE_AT): Body {
        val outline = ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(Segment.LineTo(Vec2(RADIUS + HIGH * DRAFT, 0.0)), Segment.LineTo(Vec2(RADIUS, HIGH)), Segment.LineTo(Vec2(0.0, HIGH))),
        )
        val disc = Solids.revolve(Profile(outline), Frame(Vec3.ZERO, Vec3.X, Vec3.Z), Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "disc")
            .orThrow()
        val rim = disc.edges.single { edge -> (edge.curve as? Circle)?.let { abs(it.frame.origin.z - HIGH) < 1e-9 } == true }
        val rounded = Blends.fillet(disc, listOf(rim), ROUND, "round").orThrow()
        val rise = HIGH + 2
        val bore = ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(Segment.LineTo(Vec2(HOLE, 0.0)), Segment.LineTo(Vec2(HOLE - rise * DRAFT, rise)), Segment.LineTo(Vec2(0.0, rise))),
        )
        return listOf(Vec2(holeAt, 0.0), Vec2(-holeAt, 0.0)).foldIndexed(rounded) { i, body, at ->
            val frame = Frame(Vec3(at.x, at.y, -1.0), Vec3.X, Vec3.Z)
            val hole = Solids.revolve(Profile(bore), frame, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "hole$i")
            Booleans.subtract(body, hole.orThrow()).orThrow()
        }
    }

    @Test
    fun theTopMovedAtAFilesResolutionKeepsItsCornersOnTheHoles() {
        val body = plate()
        val top = body.faces.single { face -> face.surface is Plane && face.edges.all { abs(it.midpoint.z - HIGH) < 1e-9 } }.name
        val resolution = Tolerance(linear = FILE_RESOLUTION)
        listOf(0.5, -0.5, 1.0, -1.0, 2.0, -2.0).forEach { by ->
            val moved = Shells.moveFace(body, top, by, resolution).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(moved, resolution).map { it.message }, "the top moved $by: the check")
            assertEquals(body.faces.map { it.name }.toSet(), moved.faces.map { it.name }.toSet(), "the top moved $by: its faces")
            val back = Shells.moveFace(moved, top, -by, resolution).orThrow()
            body.vertices.forEach { vertex ->
                val nearest = back.vertices.minOf { it.position.distanceTo(vertex.position) }
                assertTrue(nearest <= FILE_RESOLUTION, "the top moved $by and back: a corner at ${vertex.position} is $nearest off")
            }
        }
    }

    /**
     * A hole that only nicks the round crosses the line the round touches the wall along twice, close together. Each
     * corner is the crossing its own side of the hole: sought as any crossing from the round's foot, one was put where
     * its neighbour belongs, and the top moved half a millimetre and back left a corner 0.011 mm off with no finding.
     */
    @Test
    fun aHoleThatNicksTheRoundKeepsEachCornerOnItsOwnSide() {
        val body = plate(NICK_AT)
        val top = body.faces.single { face -> face.surface is Plane && face.edges.all { abs(it.midpoint.z - HIGH) < 1e-9 } }.name
        val resolution = Tolerance(linear = FILE_RESOLUTION)
        val moved = Shells.moveFace(body, top, NICK_MOVE, resolution).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(moved, resolution).map { it.message }, "the top moved: the check")
        val back = Shells.moveFace(moved, top, -NICK_MOVE, resolution).orThrow()
        body.vertices.forEach { vertex ->
            val nearest = back.vertices.minOf { it.position.distanceTo(vertex.position) }
            assertTrue(nearest <= FILE_RESOLUTION, "the top moved and back: a corner at ${vertex.position} is $nearest off")
        }
    }

    /**
     * A move shorter than the resolution over the holes' lean still draws the top's edges where the holes are at its new
     * height. Whether a hole ran on along the move was asked over the move's own length: under a tenth of a millimetre
     * a hole that narrows by a degree passed for one that does not, the edge round it was carried as it was, 0.0009 mm
     * off the hole at a move of 0.05, and the plate's volume came out 0.06 mm³ short with no finding.
     */
    @Test
    fun aMoveShorterThanTheResolutionStillNarrowsTheHolesEdges() {
        val body = plate()
        val top = body.faces.single { face -> face.surface is Plane && face.edges.all { abs(it.midpoint.z - HIGH) < 1e-9 } }.name
        val resolution = Tolerance(linear = FILE_RESOLUTION)
        listOf(SHORT_MOVE, -SHORT_MOVE).forEach { by ->
            val moved = Shells.moveFace(body, top, by, resolution).orThrow()
            moved.faces.forEach { face ->
                face.edges.forEach { edge ->
                    val off = abs(face.surface.signedDistance(edge.midpoint))
                    assertTrue(off <= 1e-9, "the top moved $by: an edge of ${face.name.value} lies $off off it at ${edge.midpoint}")
                }
            }
        }
    }
}
