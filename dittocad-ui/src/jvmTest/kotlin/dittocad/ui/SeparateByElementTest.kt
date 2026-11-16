package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import dittocad.kernel.check.MassProperties
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Report 452: separate by element creates linked
 * chamfers/fillets/whatevers per element. The link shares their radius, and editing one edits the radius of them all".
 * A fillet across blocks of two elements becomes one in each, the geometry unchanged, and a radius typed into either
 * changes both.
 */
class SeparateByElementTest {
    private fun block(x: Int) =
        ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm", origin = listOf("$x mm", "0 mm", "0 mm"))

    private fun topEdge(feature: String) = EdgeReference(FaceReference("$feature.side0"), FaceReference("$feature.top"))

    private val fillet = BlendFeature(listOf(topEdge("F1"), topEdge("F2")), "2 mm")

    private fun session(): Session {
        val (one, left) = Part().addingElement("left")
        val (two, right) = one.addingElement("right")
        val part = two.adding("a", block(0), element = left).first.adding("b", block(40), element = right).first
            .adding("Fillet", fillet).first
        return Session(part, "separate")
    }

    private fun Session.volumes() = listOf("F1", "F2").map { MassProperties.of(evaluation.bodies.getValue(BodyId(it))).volume }

    private fun assertNear(expected: List<Double>, actual: List<Double>, what: String) =
        assertTrue(expected.zip(actual).all { (e, a) -> abs(e - a) <= 1e-9 * e }, "$what: expected $expected, got $actual")

    @Test
    fun aFilletAcrossTwoElementsBecomesOneInEachSharingItsRadius() {
        val session = session()
        val fillet = session.part.features.last().id
        val before = session.volumes()
        session.view.select(Selection.Feature(fillet))
        assertTrue(session.separable() != null, "offered for a fillet across two elements")
        session.separateByElement()
        assertEquals(emptyList(), session.evaluation.problems)
        val made = session.part.features.filter { it.definition is BlendFeature }
        assertEquals(session.part.elements.map { it.id }.toSet(), made.map { it.element }.toSet(), "one in each element")
        assertEquals(listOf("Fillet_size"), made.map { (it.definition as BlendFeature).size }.distinct(), "both read one parameter")
        assertEquals("2 mm", session.part.parameters.single { it.name == "Fillet_size" }.expression)
        assertNear(before, session.volumes(), "the geometry unchanged")
        assertEquals(Selection.Rows(made.map { Selection.Feature(it.id) }), session.view.selection, "the new ones selected")

        // A radius typed into one is typed into both.
        val radius = { r: String -> session.writeSize("Fillet_size", r) { error("not the feature alone") } }
        radius("3 mm")
        val wider = session.volumes()
        assertTrue(wider.zip(before).all { (w, b) -> w < b }, "both rounded more: $wider")
        assertNear(listOf(wider[0]), listOf(wider[1]), "alike")

        // One undo step takes it all back.
        session.undo()
        session.undo()
        assertEquals(listOf(fillet), session.part.features.filter { it.definition is BlendFeature }.map { it.id })
        assertNear(before, session.volumes(), "back as it was")
    }

    /** Found in the exe: the left element stayed folded, its new fillet picked but not to be seen in the list. */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun eachNewFilletIsShownInTheListItsElementOpened() = uiTest {
        val session = session()
        setContent { App(Workspace(session)) }
        session.view.select(Selection.Feature(session.part.features.last().id))
        session.separateByElement()
        waitForIdle()
        session.part.features.filter { it.definition is BlendFeature }.forEach { made ->
            onNode(hasTestTag(VOLUME_ROW) and hasText(made.name)).assertExists("${made.name} is listed")
        }
    }

    @Test
    fun aFilletWithinOneElementIsNotOffered() {
        val session = session()
        session.change(
            session.part.updating(session.part.features.last().id) {
                it.copy(definition = BlendFeature(listOf(topEdge("F1")), "2 mm"))
            },
        )
        session.view.select(Selection.Feature(session.part.features.last().id))
        assertNull(session.separable())
    }
}
