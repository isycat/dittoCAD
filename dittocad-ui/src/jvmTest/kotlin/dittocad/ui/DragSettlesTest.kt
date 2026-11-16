package dittocad.ui

import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * While a cut is dragged it is applied after the later cuts that lie clear of it, so a step of the drag computes that
 * cut alone, and a flat face is meshed round the hole dragged alone; once the drag is over, or the tool it was made in
 * is applied or cancelled, the document is evaluated with every cut in its place and meshed as from nothing, and what is
 * shown is what opening the document shows.
 */
class DragSettlesTest {
    private fun hole(x: Double, y: Double) = ExtrudeFeature(
        ProfileDefinition.Circle("3 mm"),
        "30 mm",
        operation = Operation.Cut(),
        origin = listOf("$x mm", "$y mm", "-10 mm"),
    )

    /** A plate with [HOLES] round holes in a row, each a cut of its own: the plate is F1, hole k is F(k + 1). */
    private val plate: Part = (1..HOLES).fold(
        Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("${PITCH * (HOLES + 1)} mm", "40 mm"), "10 mm")).first,
    ) { part, k -> part.adding("hole $k", hole(PITCH * k, MIDDLE)).first }

    private val first = FeatureId("F2")

    private fun faces(evaluation: Evaluation) = evaluation.bodies.mapValues { (_, body) -> body.faces.map { it.name.value } }

    private fun Session.shown() = resultOf(active).evaluation

    private fun Session.meshes() = resultOf(active).meshes.byBody.values.map { it.first }

    /** Each face's points and triangles, volume by volume. */
    private fun Session.triangles() = meshes().map { mesh -> mesh.faces.map { Triple(it.face.name, it.positions, it.triangles.toList()) } }

    private fun Session.dragFirstHole() = (1..STEPS).forEach { step -> update(first) { it.copy(definition = hole(PITCH, MIDDLE + step)) } }

    @Test
    fun aDragOverEveryCutIsInItsPlaceAsOpeningTheDocumentShowsIt() {
        val session = Session(plate, "plate")
        val before = faces(session.shown())
        session.beginGesture()
        session.dragFirstHole()
        assertFalse(session.shown().inOrder, "the hole dragged applied after the rest while the drag goes on")
        session.endGesture()
        assertTrue(session.shown().inOrder, "every cut in its place once the drag is over")
        assertEquals(faces(Evaluator().evaluate(session.part)), faces(session.shown()), "as a fresh evaluation makes it")
        assertEquals(faces(Session(session.part, "plate").shown()), faces(session.shown()), "as opening the document shows it")
        session.undo()
        assertTrue(session.shown().inOrder)
        assertEquals(before, faces(session.shown()), "and undone, as it was")
    }

    @Test
    fun aDragOverTheMeshIsAsOpeningTheDocumentMakesIt() {
        listOf(1, HOLES).forEach { k ->
            val session = Session(plate, "plate")
            session.beginGesture()
            (1..STEPS).forEach { step -> session.update(FeatureId("F${k + 1}")) { it.copy(definition = hole(PITCH * k, MIDDLE + step)) } }
            assertTrue(session.meshes().any { it.passing }, "the plate's flat faces patched round hole $k while the drag goes on")
            session.endGesture()
            assertFalse(session.meshes().any { it.passing }, "no patched mesh once the drag is over")
            assertEquals(Session(session.part, "plate").triangles(), session.triangles(), "meshed as opening the document meshes it")
        }
    }

    @Test
    fun aToolAppliedOrCancelledLeavesEveryCutInItsPlace() {
        val session = Session(plate, "plate")
        val before = faces(session.shown())
        session.toolEdit.open()
        session.dragFirstHole()
        assertFalse(session.shown().inOrder, "the hole changed applied after the rest while the tool is open")
        session.toolEdit.apply()
        assertTrue(session.shown().inOrder, "every cut in its place once the tool is applied")
        assertEquals(faces(Evaluator().evaluate(session.part)), faces(session.shown()), "as a fresh evaluation makes it")
        session.toolEdit.open()
        session.update(first) { it.copy(definition = hole(PITCH, MIDDLE)) }
        session.toolEdit.cancel()
        assertTrue(session.shown().inOrder, "every cut in its place once the tool is cancelled")
        assertEquals(faces(Evaluator().evaluate(session.part)), faces(session.shown()), "as a fresh evaluation makes it")
        session.undo()
        assertEquals(before, faces(session.shown()), "and undone, as it was")
    }

    private companion object {
        const val HOLES = 6
        const val PITCH = 20.0
        const val MIDDLE = 20.0
        const val STEPS = 3
    }
}
