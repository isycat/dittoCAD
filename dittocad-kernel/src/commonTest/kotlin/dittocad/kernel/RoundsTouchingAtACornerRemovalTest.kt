package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A round pocket with a block standing in it whose wall at y -3 meets the pocket's side and floor: both those edges
 * rounded at 0.7, then the pocket's side and floor rounded at 0.5 on round into them. The wall's round along the floor
 * is a B-spline as a file writes one, which ends where its face ends. Taken off, the 0.5 round leaves the two 0.7
 * rounds to meet each other, down from the corner on the wall where both run out tangent to it, and so touch, to past
 * where the B-spline ended.
 */
class RoundsTouchingAtACornerRemovalTest {
    /** The block with a pocket of radius 22 cut from z -10 up, less the part of it at x under -10 and y over -3, which stands in the pocket. */
    private fun cut(): Body {
        val pocket = cylinder(22.0, 30.0, Frame(Vec3(0.0, 0.0, -10.0), Vec3.X, Vec3.Y), "pocket")
        val standing = Booleans.subtract(pocket, box(30.0, 40.0, 40.0, Vec3(-40.0, -3.0, -15.0), "standing")).orThrow()
        return Booleans.subtract(box(60.0, 60.0, 25.0, Vec3(-30.0, -30.0, -15.0), "block"), standing).orThrow()
    }

    /** The wall at y -3's edges with the pocket's side and floor. */
    private fun wallEdges(body: Body): List<Edge> {
        val wall = body.faces.single { face ->
            (face.surface as? Plane)?.let { abs(it.frame.origin.y + 3.0) < 1e-9 && abs(abs(it.frame.z.y) - 1.0) < 1e-9 } == true &&
                face.edges.any { it.midpoint.x < -21.0 }
        }
        return wall.edges.filter { edge -> edge.midpoint.z < 9.0 && edge.midpoint.x < -10.5 }
    }

    /** [cut] with the wall's edges with the side and floor rounded at 0.7. */
    private fun walled(): Body = cut().let { body ->
        val edges = wallEdges(body)
        assertEquals(2, edges.size, "the wall's edges with the pocket's side and floor")
        Blends.fillet(body, edges, 0.7, "wall").orThrow()
    }

    /** The pocket's edges between its side and floor. */
    private fun sideEdges(body: Body): List<Edge> = body.edges.filter { edge ->
        listOf(edge.startVertex.position, edge.endVertex.position, edge.midpoint).all {
            abs(Vec2(it.x, it.y).length - 22.0) < 1e-6 && abs(it.z + 10.0) < 1e-6
        }
    }

    @Test
    fun aRoundBetweenTwoThatTouchAtACornerComesOff() {
        val walled = walled()
        // Run on round the 0.7 rounds' ends, as the floor's whole tangent run.
        val rounded = Blends.fillet(walled, sideEdges(walled), 0.5, "floor", chain = true).orThrow()
        val alongFloor = { face: Face -> (face.surface as? Cylinder)?.let { abs(abs(it.frame.z.x) - 1.0) < 1e-9 } == true }
        assertEquals(1, rounded.faces.count(alongFloor), "the wall's round along the floor")
        val body = Body(rounded.faces.map { if (alongFloor(it)) splinedArc(it) else it })
        val rounds = Rounds.withSwept(body).filter { abs(it.radius - 0.5) < 1e-9 }
        assertTrue(rounds.isNotEmpty(), "the floor round is read as a round")
        val made = Rounds.remove(body, setOf(rounds.first().face)).orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT.over(body)), "sound")
        assertTrue(made.faces.none { face -> rounds.any { it.face == face.name } }, "the floor round is gone")
        assertNear(checkedProperties(walled).volume, checkedProperties(made).volume, 1e-9, "the volume, as rounded at the wall only:")
    }
}
