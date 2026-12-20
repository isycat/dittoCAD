package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Camera
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.Picking
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The list under a held press (owner reports 512 and 514): vertices and edges hidden behind the model are in it too,
 * and after everything under the press, the volume, the element that made it and, looking at the document whole, the part.
 */
class HoldListTest {
    private val made = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm"))
    private val session = Session(made.first, "block")
    private val size = 800 to 600

    // Looking straight down on the block's top.
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2 - 1e-3)
    private val aim = Aim(session.scene, Picking(session.scene), camera, size, 8f)
    private val pickables = Pickables(session.view.shown)

    private fun pixelOf(point: Vec3) = checkNotNull(camera.project(point, size.first, size.second)).pixel.let {
        Offset(it.x.toFloat(), it.y.toFloat())
    }

    @Test
    fun aVertexBehindTheModelIsListedThoughNotPickedByAClick() {
        val bottom = pickables.vertices.keys.first { it.vertex.position.z < 1e-6 }
        val at = pixelOf(bottom.vertex.position)
        assertTrue(bottom !in pickables.verticesNear(at, aim, { true }, REACH), "a click does not reach it through the top")
        assertTrue(bottom in pickables.verticesNear(at, aim, { true }, REACH, hidden = true), "the held list does")
        val hiddenEdges =
            pickables.edgesNear(at, aim, { true }, REACH, hidden = true) - pickables.edgesNear(at, aim, { true }, REACH).toSet()
        assertTrue(hiddenEdges.isNotEmpty(), "and the edges behind, which a click does not")
    }

    @Test
    fun theListEndsWithTheVolumeOnceDrawnAsItsRow() {
        val body = session.view.shown.bodies.single()
        val face = FaceKey(body.id, body.body.faces.first())
        val wholes = session.wholesOf(listOf(Pick.OnFace(face)))
        // The volume once, as its row in the elements panel: never a volume and an element of one name (regression case 698).
        assertEquals(listOf<Selection>(Selection.Feature(made.second)), wholes)
        val look = session.wholeLook(wholes.single())
        val feature = session.part.feature(made.second)
        assertEquals(WholeLook(feature.name, iconOf(feature), kindOf(feature)), look, "drawn as its row is (regression case 699)")
        assertTrue(session.wholesOf(emptyList()).isEmpty(), "nothing under the press, nothing it is in")
    }

    /**
     * Looking at a document of two parts whole, where a click on a face picks its part: a face chosen from the list is
     * that face alone, Shift adds or takes out another, and an edge or a vertex chosen is itself.
     */
    @Test
    fun aFaceChosenFromTheListIsThatFaceNotItsPart() {
        val document = Document().updatingPart(PartId("P1")) {
            it.adding("base", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "5 mm")).first
        }.addingPart("Block").let { (two, block) ->
            two.updatingPart(block) {
                it.adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
            }
        }
        val whole = Session(document, "two parts").also { it.view.enterPart(null) }
        val body = whole.view.shown.bodies.last()
        val (top, side) = body.body.faces.take(2).map { FaceKey(body.id, it) }
        whole.view.select(Pick.OnFace(top))
        assertTrue(whole.view.selection is Selection.Part, "a click picks the part whole: ${whole.view.selection}")
        whole.pickThrough(Pick.OnFace(top), adding = false)
        assertEquals(Selection.Faces(listOf(top)), whole.view.selection, "chosen from the list, the face alone")
        whole.pickThrough(Pick.OnFace(side), adding = true)
        assertEquals(setOf(top, side), whole.view.selection.picks.faces.toSet(), "Shift adds another face")
        whole.pickThrough(Pick.OnFace(top), adding = true)
        assertEquals(Selection.Faces(listOf(side)), whole.view.selection, "and takes one out")
        val edge = body.body.faces.first().edges.first().let { e ->
            EdgeKey(body.id, e, body.body.faces.filter { e in it.edges }.map { it.name }.toSet())
        }
        whole.pickThrough(Pick.OnEdge(edge), adding = false)
        assertEquals(Selection.Edges(listOf(edge)), whole.view.selection, "an edge chosen is itself")
    }

    private companion object {
        const val REACH = 8f
    }
}
