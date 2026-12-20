package dittocad.ui

import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.CodeFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Dragging a face a fillet or a chamfer made sizes that blend, the face following the pointer, and adds nothing to the
 * elements list (regression case 310): each shape.
 */
class BlendFaceDragTest {
    private fun blended(shape: BlendShape): Session {
        val (part, _) = Part().adding("b", CodeFeature("volume(\"b\", box(40.mm, 30.mm, 20.mm))\n"))
        val edge = EdgeReference(FaceReference("F1/b.box0.side0"), FaceReference("F1/b.box0.top"))
        return Session(part.adding("blend", BlendFeature(listOf(edge), "4 mm", shape)).first, "blended")
    }

    private fun Session.blendFace() = scene.faces.single { it.face.name.value.startsWith("F2[") }

    @Test
    fun aBlendsFaceDraggedSizesTheBlendItsFaceFollowingThePointer() {
        BlendShape.entries.forEach { shape ->
            val session = blended(shape)
            val face = session.blendFace()
            session.view.select(face)
            val (key, handles) = assertNotNull(handlesShown(session), "$shape: its face has a handle")
            val handle = handles.single()
            assertEquals(FeatureId("F2"), key, "$shape: the blend's own size")
            val before = assertNotNull(
                middleOf(
                    face.face,
                    session.view.shown.bodies.flatMap { it.mesh.faces }.single {
                        it.face ===
                            face.face
                    },
                ),
            )
            val features = session.part.features.size
            session.dragTo(key, assertNotNull(handle.drag(handle.length + 1.0)))
            assertEquals(features, session.part.features.size, "$shape: nothing added")
            assertEquals(emptyList(), session.evaluation.problems, "$shape")
            val size = (session.part.features.last().definition as BlendFeature).size
            assertTrue(size != "4 mm", "$shape: sized, now $size")
            val moved = session.blendFace()
            val after = assertNotNull(
                middleOf(
                    moved.face,
                    session.view.shown.bodies.flatMap { it.mesh.faces }.single {
                        it.face ===
                            moved.face
                    },
                ),
            )
            val along = (after - before) dot handle.direction
            assertTrue(abs(along - 1.0) < 0.02, "$shape: the face went 1 mm along the arrow, $along, at $size")
        }
    }
}
