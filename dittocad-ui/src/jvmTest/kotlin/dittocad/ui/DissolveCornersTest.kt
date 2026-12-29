package dittocad.ui

import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceDeleteFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.EdgeKey
import dittocad.viewport.VertexKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Dissolve on edges and vertices (docs/ux-standards.md §10): the edge or vertex goes and the faces left are joined.
 * One standing into the solid is closed over by the faces round it running on until they meet; one standing out of it
 * is replaced by one flat slope through the corners next to it. Nothing of the Dissolve is kept.
 */
class DissolveCornersTest {
    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first

    // The block with a strip 20 wide and 10 deep cut along one top edge: an L, its inside corner an edge.
    private val stepped = block.adding(
        "step",
        ExtrudeFeature(
            ProfileDefinition.Rectangle("20 mm", "40 mm"),
            "10 mm",
            origin = listOf("20 mm", "0 mm", "10 mm"),
            operation = Operation.Cut(),
        ),
    ).first

    private fun Session.solid() = evaluation.solids.getValue(BodyId("F1"))

    private fun Session.volume() = evaluation.solids.values.sumOf { MassProperties.of(it).volume }

    private fun Session.pickEdge(between: (Set<String>) -> Boolean) {
        val edge = solid().edges.single { edge -> between(solid().facesOn(edge).map { it.name.value }.toSet()) }
        view.select(Selection.Edges(listOf(EdgeKey("F1", edge, solid().facesOn(edge).mapTo(LinkedHashSet()) { it.name }))))
    }

    @Test
    fun anEdgeStandingOutIsReplacedByOneSlopeFromCornerToCorner() {
        val session = Session(block, "block")
        val workspace = Workspace(session)
        session.pickEdge { it == setOf("F1.top", "F1.side2") }
        val stood = session.solid().bounds
        assertTrue(workspace.runCommand(Commands.DISSOLVE))
        assertEquals(emptyList(), session.evaluation.problems.map { it.said.toString() })
        // The slope runs from the far edge of the top to the far edge of the side: half the block.
        assertEquals(16000.0, session.volume(), 1e-6)
        val stands = session.evaluation.solids.values.single().bounds
        assertTrue((stands.min - stood.min).length + (stands.max - stood.max).length < 1e-9, "$stood, and what is left $stands")
        assertEquals(5, session.evaluation.solids.values.single().faces.size)
        val left = session.part.features.map { it.definition }
        assertEquals(2, left.size, "the block and one element more: $left")
        val plane = assertNotNull(left.last() as? ConstructionFeature)
        assertNotNull(plane.cutting, "a cutting plane")
        assertIs<Datum.Plane>(plane.datum)
        assertTrue(session.document.snapLinks.any { it.to is Anchor.Corner })
        assertTrue(session.document.snapLinks.any { it.to is Anchor.Square })
        assertTrue(workspace.runCommand(Commands.UNDO))
        assertEquals(32000.0, session.volume(), 1e-6, "one undo, the block whole")
    }

    @Test
    fun theSlopeFollowsTheCornersAsTheSolidChanges() {
        val session = Session(block, "block")
        session.pickEdge { it == setOf("F1.top", "F1.side2") }
        assertTrue(Workspace(session).runCommand(Commands.DISSOLVE))
        session.change(
            session.part.updating(session.part.features.first().id) {
                it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "30 mm"))
            },
        )
        assertEquals(
            session.document.snapLinks.toSet(),
            session.evaluation.links.held,
            "its links hold, though the cut takes the corners off",
        )
        assertEquals(emptyList(), session.evaluation.problems.map { it.said.toString() })
        assertEquals(24000.0, session.volume(), 1e-6, "the block 30 deep, still cut corner to corner")
    }

    @Test
    fun anEdgeStandingInIsClosedOverByTheFacesRoundItMeetingSquare() {
        val session = Session(stepped, "stepped")
        val workspace = Workspace(session)
        assertEquals(24000.0, session.volume(), 1e-6)
        session.pickEdge { faces -> faces.size == 2 && faces.all { it.startsWith("F2") } }
        assertTrue(workspace.runCommand(Commands.DISSOLVE))
        assertEquals(emptyList(), session.evaluation.problems.map { it.said.toString() })
        assertEquals(32000.0, session.volume(), 1e-6, "the top and the side run on until they meet: the block whole")
        val deleted = assertNotNull(session.part.features.last().definition as? FaceDeleteFeature, "it leaves the solid's deleted faces")
        assertEquals(2, deleted.faces.size)
        assertTrue(session.part.features.none { it.definition is ConstructionFeature }, "and no cut")
    }

    @Test
    fun aVertexStandingOutIsCutOffThroughTheCornersNextToIt() {
        val session = Session(block, "block")
        val workspace = Workspace(session)
        val corner = session.solid().vertices.first { it.position.distanceTo(Vec3(40.0, 40.0, 20.0)) < 1e-9 }
        val faces = session.solid().edgesEnding(corner).flatMap(session.solid()::facesOn).mapTo(LinkedHashSet<FaceName>()) { it.name }
        session.view.select(Selection.Vertices(listOf(VertexKey("F1", corner, faces))))
        assertTrue(workspace.runCommand(Commands.DISSOLVE))
        assertEquals(emptyList(), session.evaluation.problems.map { it.said.toString() })
        assertEquals(32000.0 - 40.0 * 40.0 * 20.0 / 6, session.volume(), 1e-6, "the corner's tetrahedron cut away")
        assertEquals(7, session.evaluation.solids.values.single().faces.size)
    }
}
