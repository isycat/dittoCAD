package dittocad.ui

import dittocad.model.document.Axis
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.PartId
import dittocad.model.document.SketchPlane
import dittocad.model.document.sphere
import dittocad.model.evaluation.addingAssembly
import dittocad.model.evaluation.movingPart
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What is selected is seen (owner, 2026-11-18). Whatever is hidden,
 * a volume, an element, a part, an assembly, a construction plane, line, ray or point, is drawn while it is selected or
 * the pointer is on its row, its volumes see-through and its construction geometry as when shown, by one rule for every
 * kind ([PartView.revealed]); and goes again once neither, still hidden.
 */
class HiddenSelectedShownTest {
    private fun session(): Session {
        val bracket = BracketModel.document().copy(name = "bracket")
        val (withSub, sub) = Document.of(bracket).addingAssembly("Sub")
        val (withHeld, held) = withSub.addingPart("Held")
        val document = withHeld.movingPart(held, sub).updatingPart(held) { it.adding("ball", sphere("5 mm")).first }
        return Session(document, BracketModel.TITLE).apply {
            add("deck", ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "30 mm"))))
            add("axis", ConstructionFeature(Datum.Line(Axis.Z)))
            add("ray", ConstructionFeature(Datum.Line(Axis.X, runs = Direction.ALONG)))
            add("corner", ConstructionFeature(Datum.Point(listOf("5 mm", "5 mm", "5 mm"))))
            view.enterPart(PartId("P1"))
        }
    }

    private fun Session.feature(name: String) = Selection.Feature(part.features.single { it.name == name }.id)

    // Whether what [item] holds is drawn: its volumes among the scene's, see-through, and its construction geometry shown.
    private fun Session.drawn(item: Selection): Boolean {
        val shown = view.shownBy(item)
        val bodies = view.shown.bodies.map { it.id }.toSet()
        val datums = shownDatums(this).keys
        return shown.bodies.all { it.value in bodies && (it !in view.hidden || view.seeThrough(it.value)) } &&
            shown.datums.all { it in datums }
    }

    @Test
    fun everyKindHiddenIsDrawnWhileSelectedOrPointedAt() {
        val session = session()
        val kinds = listOf(
            "a volume" to session.feature("plate"),
            "an element" to Selection.Element(ElementId("E1")),
            "a construction plane" to session.feature("deck"),
            "a construction line" to session.feature("axis"),
            "a ray" to session.feature("ray"),
            "a point" to session.feature("corner"),
            "a part" to Selection.Part(PartId("P1")),
        )
        kinds.forEach { (kind, item) ->
            val shown = session.view.shownBy(item)
            assertFalse(shown.isEmpty(), "$kind shows something")
            session.view.select(Selection.Empty)
            session.view.setHidden(shown, hide = true)
            assertFalse(session.drawn(item), "$kind hidden is not drawn")
            session.view.select(item)
            assertTrue(session.drawn(item), "$kind hidden and selected is drawn")
            session.view.select(Selection.Empty)
            assertFalse(session.drawn(item), "$kind not selected is hidden again")
            session.view.pointing = item
            assertTrue(session.drawn(item), "$kind hidden, its row pointed at, is drawn")
            session.view.pointing = null
            assertFalse(session.drawn(item), "$kind pointed at no longer is hidden again")
            session.view.setHidden(shown, hide = false)
        }
    }

    @Test
    fun anAssemblyHiddenIsDrawnWhileSelected() {
        val session = session()
        session.view.enterPart(null)
        val sub = Selection.Assembly(session.document.assemblies.single().id)
        val shown = session.view.shownBy(sub)
        assertFalse(shown.isEmpty(), "the assembly shows its part")
        session.view.setHidden(shown, hide = true)
        assertFalse(session.drawn(sub))
        session.view.select(sub)
        assertTrue(session.drawn(sub), "selected, its parts are drawn see-through")
        session.view.select(Selection.Empty)
        assertFalse(session.drawn(sub))
    }
}
