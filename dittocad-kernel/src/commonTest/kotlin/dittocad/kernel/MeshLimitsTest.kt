package dittocad.kernel

import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.mesh.Triangulation
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Inputs no mesh can be made of within its limits: each is refused or stopped with a failure, never left running. */
class MeshLimitsTest {
    private fun failure(outcome: Outcome<*>) = (outcome as? Outcome.Failed)?.failure ?: error("expected a failure, got $outcome")

    @Test
    fun aChordSoFineThatAnEdgeAloneWouldPassTheBudgetIsRefusedBeforeAnyPointIsMade() {
        val failure = failure(Tessellator(1e-12).mesh(cylinder(10.0, 30.0)))
        assertEquals(FailureKind.INVALID_INPUT, failure.kind, failure.message)
        assertTrue("on its boundary" in failure.message, failure.message)
        assertTrue(failure.remedy != null)
    }

    @Test
    fun aChordSoFineThatTheSurfaceWouldPassTheBudgetIsRefusedBeforeItIsTriangulated() {
        val side = cylinder(10.0, 30.0).faces.single { it.name == FaceName("cylinder.side0") }
        val failure = failure(Tessellator(1e-7).mesh(Body(listOf(side))))
        assertEquals(FailureKind.INVALID_INPUT, failure.kind, failure.message)
        assertTrue("over its surface" in failure.message, failure.message)
        assertEquals(listOf(side.name), failure.faces)
    }

    /** So far out that coordinates round by more than the chord tolerance, no refinement can bring the mesh within it. */
    @Test
    fun refinementThatRoundingKeepsFromConvergingStopsAtItsLimit() {
        val far = cylinder(10.0, 30.0, Frame(Vec3(1e15, 0.0, 0.0), Vec3.X, Vec3.Y))
        val failure = failure(Tessellator(0.02).mesh(far))
        assertEquals(FailureKind.LIMIT_EXCEEDED, failure.kind, failure.message)
        assertEquals(listOf(FaceName("cylinder.side0")), failure.faces)
    }

    @Test
    fun aBoundaryThatCrossesItselfIsRefusedWhereItCrosses() {
        val corners = listOf(Vec3(0.0, 0.0, 0.0), Vec3(10.0, 10.0, 0.0), Vec3(10.0, 0.0, 0.0), Vec3(0.0, 10.0, 0.0)).map(::Vertex)
        val coedges = corners.indices.map { i ->
            val (from, to) = corners[i] to corners[(i + 1) % corners.size]
            val length = from.position.distanceTo(to.position)
            Coedge(Edge(Line(from.position, (to.position - from.position).normalized()), 0.0, length, from, to), true)
        }
        val bowTie = Face(Plane(Frame.WORLD), true, listOf(Loop(coedges)), FaceName("bow tie"))
        val failure = failure(Tessellator(0.02).mesh(Body(listOf(bowTie))))
        assertEquals(FailureKind.UNSUPPORTED_GEOMETRY, failure.kind, failure.message)
        assertNear(Vec3(5.0, 5.0, 0.0), failure.at.single())
    }

    /** A segment crossing one already kept cannot be recovered without undoing it: the flips stop at their bound. */
    @Test
    fun aConstraintCrossingAnotherStopsAtItsFlipLimit() {
        val square = listOf(Vec2(0.0, 0.0), Vec2(10.0, 0.0), Vec2(10.0, 10.0), Vec2(0.0, 10.0))
        val triangulation = Triangulation(square)
        val (a, b, c, d) = square.map(triangulation::insert)
        triangulation.constrain(a, c)
        val failure = assertFailsWith<FailureException> { triangulation.constrain(b, d) }.failure
        assertEquals(FailureKind.LIMIT_EXCEEDED, failure.kind, failure.message)
    }
}
