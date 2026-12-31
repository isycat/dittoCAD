package dittocad.ui

import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Plane
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A composite element is one volume outside its own edit context: a face of it picked lights the
 * composite's row, never a child's; a double click and Move see the composite. Its handle and the inspector's sizes are
 * those of what made the face, unless the composite's contents are locked: then it moves alone, after the composite.
 * Inside its edit context its children are pieces of their own again.
 */
class CompositeIsOneVolumeTest {
    private val wide = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "10 mm")
    private val narrow = ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "30 mm"), "10 mm", origin = listOf("30 mm", "20 mm", "0 mm"))

    /** Two blocks that overlap, grouped: one solid, Combine children on. */
    private fun session(): Session {
        val part = Part().adding("blockz", wide).first.adding("block 2", narrow).first
        val session = Session(Document.of(part), "composite")
        session.view.select(rowsOf(session.part.features.map { Selection.Feature(it.id) }))
        session.group()
        return session
    }

    private fun Session.composite() = part.elements.single().id

    /** A side of the first block's: the face at its least X, square to X, which only it makes. */
    private fun Session.side(): FaceKey = scene.faces.first { face ->
        makerOf(face.face.name) == part.features.first().id && face.face.surface is Plane &&
            face.face.normalAt(face.face.edges.first().startVertex.position).x < -0.99
    }

    private fun Session.volume() = evaluation.solids.values.sumOf { MassProperties.of(it).volume }

    @Test
    fun aFacePickedLightsTheCompositeAndNoChild() {
        val session = session()
        val side = session.side()
        session.view.select(side)
        assertTrue(session.holdsPick(Selection.Element(session.composite())), "the composite holds what is picked")
        session.part.features.forEach { assertTrue(!session.holdsPick(Selection.Feature(it.id)), "${it.name} is not lit") }
        assertEquals(session.part.features.first().id, session.featureShownFor(session.view.selection), "the sizes of what made it")
        assertEquals(session.composite(), session.compositeOf(side))
    }

    @Test
    fun aFaceDragMovesThatFaceAloneAfterACompositeWithItsContentsLocked() {
        val session = session()
        session.setContentsLocked(session.composite(), true)
        val before = session.part.features.map { it.definition }
        val volume = session.volume()
        session.view.select(session.side())
        assertTrue(session.dragPickedFace(5.0), "the face has a handle")
        assertEquals(before, session.part.features.filter { it.definition !is FaceMoveFeature }.map { it.definition }, "no child's number")
        val moved = session.part.features.single { it.definition is FaceMoveFeature }
        assertNull(moved.element, "made after the composite, on its one solid")
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(volume + 30.0 * 10.0 * 5.0, session.volume(), 1e-6 * volume, "that face alone went 5 mm out")
    }

    @Test
    fun aDoubleClickOpensTheCompositeAndMoveTakesIt() {
        val session = session()
        val side = session.side()
        assertEquals(listOf<Mover>(Mover.Element(session.composite())), session.moversOf(Selection.Faces(listOf(side))), "Move takes it")
        session.view.select(side)
        climb(session, Pick.OnFace(side), session.view.selection)
        assertEquals(Selection.Element(session.composite()), session.view.selection, "a double click selects the composite whole")
        assertNull(session.view.editing, "and opens nothing yet (owner, 2026-11-20)")
        climb(session, Pick.OnFace(side), session.view.selection)
        assertEquals(session.composite(), session.view.editing, "the next opens the composite, as a volume's face opens its tool")
        assertNull(session.view.operation, "and no child's tool")
    }

    @Test
    fun insideItsEditContextItsChildrenArePiecesOfTheirOwn() {
        val session = session()
        session.view.enter(session.composite())
        val side = session.side()
        assertNull(session.compositeOf(side))
        session.view.select(side)
        val (key, _) = assertNotNull(handlesShown(session))
        assertEquals(session.part.features.first().id, key, "the child's own size")
    }
}
