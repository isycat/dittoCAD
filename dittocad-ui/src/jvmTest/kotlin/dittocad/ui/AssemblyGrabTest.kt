package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.addingAssembly
import dittocad.model.evaluation.movingPart
import dittocad.viewport.Ray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Report 578: an assembly picked whole is grabbed by any of its parts and dragged whole, its parts moved together; a
 * part picked, inside it or not, is dragged alone.
 */
class AssemblyGrabTest {
    private fun box(x: Int) =
        ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = listOf("$x mm", "0 mm", "0 mm"))

    // A loose box at x = 0, and an assembly of two boxes at x = 40 and x = 60.
    private val session: Session = run {
        val (withSub, sub) = Document.of(Part().adding("loose", box(0)).first).addingAssembly("Pair")
        val (withB, b) = withSub.addingPart("B")
        val (withC, c) = withB.movingPart(b, sub).addingPart("C")
        val document = withC.movingPart(c, sub).updatingPart(b) {
            it.adding("b", box(40)).first
        }.updatingPart(c) { it.adding("c", box(60)).first }
        Session(document, "doc").apply {
            view.enterPart(null)
            view.select(Selection.Empty)
        }
    }
    private val loose = session.document.parts[0].id
    private val b = session.document.parts[1].id
    private val c = session.document.parts[2].id
    private val down = Vec3(0.0, 0.0, -1.0)

    private fun topOf(part: PartId) =
        session.view.shown.faces.first { session.view.drawing.partOf(it.body) == part && it.face.name.value.endsWith("top") }

    private fun x(part: PartId) = Joining.placementOf(session.document, part).translation.x

    @Test
    fun anAssemblyPickedIsGrabbedByAnyOfItsPartsAndMovesWhole() {
        session.view.select(Selection.Assembly(session.document.assemblies.single().id))
        val drag = assertNotNull(session.partDragAt(Pick.OnFace(topOf(b)), Ray(Vec3(45.0, 5.0, 100.0), down), Vec3.Z))
        session.dragPart(drag, Ray(Vec3(45.0, 25.0, 100.0), down))
        session.endGesture()
        val assembly = session.document.assemblies.single().id
        assertEquals(Selection.Assembly(assembly), session.view.selection, "the assembly picked whole")
        listOf(b, c).forEach { assertEquals(20.0, Joining.placementOf(session.document, it).translation.y, 1e-6, "$it moved with it") }
        assertEquals(0.0, Joining.placementOf(session.document, loose).translation.y, 1e-6, "the loose box stays")
        session.undo()
        listOf(b, c).forEach { assertEquals(0.0, Joining.placementOf(session.document, it).translation.y, 1e-6, "one undo") }
    }

    @Test
    fun insideTheAssemblyItsPartsAreDraggedOneByOne() {
        session.view.enterAssembly(session.document.assemblies.single().id)
        session.view.select(Selection.Part(b))
        val drag = assertNotNull(session.partDragAt(Pick.OnFace(topOf(b)), Ray(Vec3(45.0, 5.0, 100.0), down), Vec3.Z))
        session.dragPart(drag, Ray(Vec3(45.0, 25.0, 100.0), down))
        session.endGesture()
        assertEquals(Selection.Part(b), session.view.selection)
        assertEquals(20.0, Joining.placementOf(session.document, b).translation.y, 1e-6)
        assertEquals(0.0, Joining.placementOf(session.document, c).translation.y, 1e-6, "its neighbour stays")
        assertEquals(0.0, x(loose), 1e-6)
    }
}
