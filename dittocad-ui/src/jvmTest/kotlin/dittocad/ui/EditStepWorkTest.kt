package dittocad.ui

import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What a step of an edit makes again on the window's thread, counted: the edges kept picked are found again in what
 * the viewport looks picks up in, made once for the scene (never a second, fresh one for the whole scene), and each
 * part's bodies are sorted out once a drawing, however many rows ask (the RC buggy, editing a chamfer while turning,
 * ran at 50 frames a second).
 */
class EditStepWorkTest {
    private fun box(x: Int, width: Int = 10) =
        ExtrudeFeature(ProfileDefinition.Rectangle("$width mm", "10 mm"), "10 mm", origin = listOf("$x mm", "0 mm", "0 mm"))

    @Test
    fun anEditStepFindsTheEdgesPickedInTheViewportsOwnPicks() {
        val session = Session(Part().adding("a", box(0)).first.adding("b", box(40)).first, "two boxes")
        val edge = session.view.picks.pickablesOf(session.view.shown).edges.map { it.key }.first { it.body == "F1" }
        session.view.select(Selection.Edges(listOf(edge)))
        val made = session.view.picks.made
        session.update(FeatureId("F2")) { it.copy(definition = box(40, 12)) }
        assertEquals(made + 1, session.view.picks.made, "made once for the new scene, and kept for the viewport")
        assertTrue(session.view.selection is Selection.Edges, "the edge still picked")
    }

    @Test
    fun eachPartsBodiesAreSortedOutOnceADrawing() {
        val session = Session(Part().adding("a", box(0)).first, "doc").apply {
            repeat(3) { n ->
                addPart()
                add("p$n", box(20 * (n + 1)))
            }
            view.enterPart(null)
        }
        val drawing = session.view.drawing
        repeat(5) { session.document.parts.forEach { part -> drawing.bodiesOf(part.id) } }
        assertEquals(1, drawing.sorted)
    }
}
