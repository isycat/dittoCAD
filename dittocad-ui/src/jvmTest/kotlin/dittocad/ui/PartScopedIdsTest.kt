package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.StepSplit
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ImportedFeature
import dittocad.model.exchange.assemblyOf
import dittocad.viewport.SceneBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import dittocad.model.evaluation.makerOf as makerOfName

/**
 * Feature ids are a part's own, so in an assembly every imported part's solid is F1: what finds bodies or faces by the
 * feature that made them finds the part being edited's alone. Owner report 571: in the RC buggy, one solid's eye hid
 * every part in the document, and the pointer on its row lit them all.
 */
class PartScopedIdsTest {
    private val text = StepExport.writeAssembly(
        "stand",
        listOf(
            StepPart("Base", listOf(StepSolid("base", Solids.box(Vec3(40.0, 30.0, 5.0), "base", Frame.WORLD).orThrow()))),
            StepPart("Block", listOf(StepSolid("block", Solids.box(Vec3(10.0, 4.0, 2.0), "block", Frame.WORLD).orThrow()))),
        ),
        "2026-11-18T00:00:00",
    )

    private fun opened(): Session {
        val session = Session(checkNotNull(assemblyOf(StepSplit.of(text, "stand"), "stand.step")), "stand")
        val base = session.document.parts.first { it.name == "Base" }.id
        session.view.enterPart(base)
        return session
    }

    @Test
    fun theSameIdInTwoPartsIsTheirsAlone() {
        val session = opened()
        val view = session.view
        val solid = session.part.features.single { it.definition is ImportedFeature }.id
        val block = session.document.parts.first { it.name == "Block" }.id
        assertTrue(session.resultOf(block).scene.bodies.isNotEmpty())
        assertTrue(
            view.drawing.every.any { ofAnotherPart(it.id) && makerOfAny(it) == solid },
            "the block's solid is made by a feature of the same id, the case this guards",
        )
        val own = view.drawing.every.filterNot { ofAnotherPart(it.id) }.map { BodyId(it.id) }.toSet()
        val row = view.shownBy(Selection.Feature(solid))

        // Visibility: the row's eye holds its own body, and hiding it leaves the block drawn.
        assertEquals(own, row.bodies, "the solid's row holds its own body alone")
        view.toggleHidden(row)
        assertTrue(view.drawing.scene.bodies.any { ofAnotherPart(it.id) }, "the block is still drawn")
        assertTrue(view.drawing.scene.bodies.none { BodyId(it.id) in own }, "the solid is hidden")
        view.toggleHidden(row)

        // Highlight: the pointer on the row lights the solid's faces alone, and so does the element holding it.
        assertTrue(highlightedFaces(session, Selection.Feature(solid)).isNotEmpty())
        assertTrue(highlightedFaces(session, Selection.Feature(solid)).none { ofAnotherPart(it.body) }, "a feature lights its own faces")
        session.part.features.single { it.id == solid }.element?.let { element ->
            assertTrue(highlightedFaces(session, Selection.Element(element)).none { ofAnotherPart(it.body) }, "an element too")
        }

        // Isolate: isolating the solid hides the block.
        view.isolate(row)
        assertTrue(view.drawing.scene.bodies.none { ofAnotherPart(it.id) }, "isolating the solid hides the block")
        view.stopIsolating()

        // Inspector and picks: a face of the block is no face of the solid.
        val theirs = view.shown.faces.first { ofAnotherPart(it.body) }
        assertNotEquals(solid, makerOf(theirs), "a face of another part is made by none of this part's features")
        assertNotEquals(solid, featureOf(Selection.Faces(listOf(theirs))))
        assertEquals(solid, makerOf(view.shown.faces.first { !ofAnotherPart(it.body) }))
    }

    private fun makerOfAny(body: SceneBody) = makerOfName(body.mesh.faces.first().face.name)
}
