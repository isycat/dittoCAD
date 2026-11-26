package dittocad.ui

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.evaluation.instancingPart
import dittocad.viewport.seenAfter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An instance opened is edited where it stands, every edit
 * made on its source.
 */
class InstanceInPlaceTest {
    private val sample = Document.of(SampleModel.document())
    private val source = sample.parts.first().id
    private val placed = sample.instancingPart(source, "instance", Transform.translation(Vec3(200.0, 0.0, 0.0)))
    private val session = Session(placed.first, "instances")
    private val instance = placed.second

    @Test
    fun anInstanceOpenedIsSeenWhereItStandsAndItsEditsGoToItsSource() {
        session.view.enterPart(instance)
        assertEquals(source, session.active, "edits go to the source")
        assertEquals(instance, session.seenAs, "seen from the instance")
        val drawing = session.view.drawing
        val own = drawing.every.filterNot { drawing.ofAnother(it.id) }
        assertTrue(own.isNotEmpty() && own.all { drawing.partOf(it.id) == instance }, "what is edited is drawn as the instance")
        val ofSource = drawing.every.filter { drawing.partOf(it.id) == source }
        assertTrue(ofSource.isNotEmpty(), "the source is drawn too, where it stands")
        // The others stand where the assembly places them, carried to where the part opened is drawn.
        val offset = ofSource.minOf { drawing.scene.seenAfter(it.body.bounds).min.x } - own.minOf { it.body.bounds.min.x }
        assertEquals(-200.0, offset, 1e-6, "the source stands 200 mm to the instance's left, seen from it")
        val name = session.part.features.first().name
        session.update(session.part.features.first().id) { it.copy(name = "$name renamed") }
        assertEquals(
            "$name renamed",
            session.document.parts.first {
                it.id == source
            }.features.first().name,
            "an edit is made on the source",
        )
    }

    @Test
    fun goingBackToTheInstanceKeepsItSeenAsItself() {
        session.view.enterPart(instance)
        session.view.enterPart(null)
        assertEquals(instance, session.seenAs, "the document looked at whole is still seen from the instance last opened")
        session.view.enterPart(source)
        assertEquals(source, session.seenAs)
        assertEquals(source, session.active)
    }
}
