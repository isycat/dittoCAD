package dittocad.ui

import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.CodeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Part
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What fails as it is made is not kept (regression case 308): no element is left in the list, nothing to undo or redo,
 * what was picked stays picked, and the heads-up says why. A value typed into what was made that fails is kept.
 */
class FailedMakingTest {
    /** A cube half a millimetre across, a top edge picked: a 2 mm chamfer leaves nothing of it, and cannot be made. */
    private fun small(): Session {
        val (part, _) = Part().adding("b", CodeFeature("volume(\"b\", box(0.5.mm, 0.5.mm, 0.5.mm))\n"))
        val session = Session(part, "small")
        val edge = Pickables(session.view.shown).edges.map { it.key }.first { key -> key.faces.any { it.value.endsWith(".top") } }
        session.view.select(Selection.Edges(listOf(edge)))
        return session
    }

    @Test
    fun aBlendThatFailsAsItIsMadeStaysOpenAndCancelTakesItBack() {
        // Regression case 637 (in place of 308): kept open to put right, more edges to pick or a smaller size to type.
        val session = small()
        val picked = session.view.selection
        BlendShape.entries.forEach { shape ->
            session.blend(Blended((picked as Selection.Edges).edges), shape)
            val made = session.part.features.last()
            assertTrue(made.definition is BlendFeature, "$shape: kept")
            assertEquals(made.id, session.view.operation, "$shape: its tool open")
            assertNotNull(session.failures().singleOrNull { it.feature == made.id }, "$shape: why, said")
            session.cancelTool()
            assertEquals(listOf("b"), session.part.features.map { it.name }, "$shape: cancelled, nothing left in the list")
            assertFalse(session.canUndo || session.canRedo, "$shape: nothing to undo or redo")
            assertEquals(picked, session.view.selection, "$shape: the edge still picked")
        }
    }

    @Test
    fun aValueTypedThatFailsIsKeptToFix() {
        val (part, _) = Part().adding("b", CodeFeature("volume(\"b\", box(40.mm, 30.mm, 20.mm))\n"))
        val session = Session(part, "block")
        val edge = Pickables(session.view.shown).edges.map { it.key }.first { key -> key.faces.any { it.value.endsWith(".top") } }
        session.blend(Blended(listOf(edge)), BlendShape.CHAMFER)
        val chamfer = session.part.features.last()
        session.change(
            session.part.updating(chamfer.id) {
                it.copy(definition = (it.definition as BlendFeature).copy(size = "500 mm"))
            },
        )
        assertEquals(2, session.part.features.size, "kept, the value the user's to fix")
        assertEquals(chamfer.id, session.evaluation.problems.single().feature)
        assertNull(session.view.refused)
    }
}
