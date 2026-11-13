package dittocad.ui

import dittocad.model.document.BlendFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.makerOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The faces made by each feature are read once a mesh, however often sizes, highlights and handles ask for them. */
class MadeFacesTest {
    private fun blocks(): Pair<Session, List<dittocad.model.document.FeatureId>> {
        var part = Part()
        val blocks = (0 until BLOCKS).map { i ->
            val block =
                ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm", origin = listOf("${i * 30} mm", "0 mm", "0 mm"))
            val (next, id) = part.adding("block $i", block)
            part = next
            id
        }
        return Session(part, "blocks") to blocks
    }

    @Test
    fun askingAgainOfTheSameSceneReadsNoFace() {
        val (session, blocks) = blocks()
        session.view.select(session.scene.faces.first { makerOf(it.face.name) == blocks[2] && it.face.name.value.endsWith("top") })
        val chamfer = checkNotNull(session.chamferPickedEdge("1 mm"))
        val scene = session.view.shown
        // The first ask reads each mesh's faces, once.
        val before = MadeFaces.work.count
        MadeFaces.of(scene).of(chamfer)
        assertTrue(MadeFaces.work.count - before <= scene.faces.size, "the first ask reads each face at most once")
        // A turn of the view asks again on every frame: sizes, highlights and handles each read nothing more.
        val asked = MadeFaces.work.count
        repeat(TURNS) {
            MadeFaces.of(scene).of(chamfer)
            highlightedFaces(session, Selection.Feature(blocks[it % BLOCKS]))
            session.view.highlightedLast = null
        }
        assertEquals(asked, MadeFaces.work.count, "faces read again while the scene stayed the same")
        // What each finds is what asking every face finds.
        assertEquals(
            scene.faces.filter { makerOf(it.face.name) == chamfer },
            MadeFaces.of(scene).of(chamfer).map { it.key },
        )
        assertEquals(
            scene.faces.filter { makerOf(it.face.name) == blocks[1] },
            highlightedFaces(session, Selection.Feature(blocks[1])),
        )
    }

    @Test
    fun anEditReadsOnlyTheMeshesItChanged() {
        val (session, blocks) = blocks()
        session.view.select(session.scene.faces.first { makerOf(it.face.name) == blocks[2] && it.face.name.value.endsWith("top") })
        val chamfer = checkNotNull(session.chamferPickedEdge("1 mm"))
        val before = session.view.shown
        MadeFaces.of(before).of(chamfer)
        session.update(chamfer) { it.copy(definition = (it.definition as BlendFeature).copy(size = "2 mm")) }
        val after = session.view.shown
        val kept = before.bodies.map { it.mesh }.toSet()
        val changed = after.bodies.filter { it.mesh !in kept }.sumOf { it.mesh.faces.size }
        val read = MadeFaces.work.count
        MadeFaces.of(after).of(chamfer)
        assertEquals(changed.toLong(), MadeFaces.work.count - read, "faces read for an edit of one volume")
        assertTrue(changed < after.faces.size, "the edit changed every volume")
    }

    private companion object {
        const val BLOCKS = 6
        const val TURNS = 20
    }
}
