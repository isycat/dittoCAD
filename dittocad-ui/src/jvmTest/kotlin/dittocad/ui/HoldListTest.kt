package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Camera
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
    fun theListEndsWithTheVolumeAndTheElementThatMadeIt() {
        val body = session.view.shown.bodies.single()
        val face = FaceKey(body.id, body.body.faces.first())
        val wholes = session.wholesOf(listOf(Pick.OnFace(face)))
        assertEquals(listOf(Selection.Body(BodyId(body.id)), Selection.Feature(made.second)), wholes)
        assertTrue(session.wholesOf(emptyList()).isEmpty(), "nothing under the press, nothing it is in")
    }

    private companion object {
        const val REACH = 8f
    }
}
