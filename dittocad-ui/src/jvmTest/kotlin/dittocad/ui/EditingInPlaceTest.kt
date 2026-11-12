package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The bracket's boss element opened in place, as double-clicking it, its row or its edit button does. */
class EditingInPlaceTest {
    private val boss = ElementId("E1")
    private val bracket = Session(BracketModel.document(), BracketModel.TITLE)
    private val workspace = Workspace(bracket)

    @Test
    fun anOpenElementShowsItsOwnResultWithTheRestFadedAndOutOfReach() {
        bracket.view.enter(boss)
        val shown = bracket.view.shown
        assertEquals(setOf("F1", "F2"), shown.bodies.map { it.id }.toSet(), "the disc as the boss made it, and the plate around it")
        val reached = shown.faces.filter { bracket.part.reaches(it, boss) }.map { it.body }.toSet()
        assertEquals(setOf("F2"), reached, "only the boss's own faces can be picked")
        assertTrue(highlightedFaces(bracket, Selection.Element(boss)).all { it.body == "F2" })
    }

    @Test
    fun whatIsAddedWhileAnElementIsOpenGoesIntoIt() {
        bracket.view.enter(boss)
        bracket.add("pin", ExtrudeFeature(ProfileDefinition.Circle("2 mm"), "40 mm", origin = listOf("30 mm", "20 mm", "0 mm")))
        val pin = bracket.part.features.single { it.name == "pin" }
        assertEquals(boss, pin.element)
        assertEquals(
            listOf(BodyId("F2"), BodyId(pin.id.value)),
            bracket.evaluation.targetsOf(FeatureId("F3"))?.targets,
            "the bore cuts the pin, now the boss's own, and still not the plate",
        )
        assertTrue(BodyId(pin.id.value) in bracket.evaluation.elementBodies.getValue(boss), "the pin is the boss's own body")
    }

    @Test
    fun enterOpensTheSelectedElementAndEscapeClearsTheSelectionThenLeaves() {
        bracket.view.select(Selection.Element(boss))
        assertTrue(workspace.runKeys("Enter"))
        assertEquals(boss, bracket.view.editing)
        bracket.view.select(Selection.Feature(FeatureId("F2")))
        assertTrue(workspace.runKeys("Escape"))
        assertEquals(Selection.Empty, bracket.view.selection)
        assertEquals(boss, bracket.view.editing, "the first Escape only clears the selection")
        assertTrue(workspace.runKeys("Escape"))
        assertEquals(null, bracket.view.editing)
        assertTrue(workspace.runKeys("Escape"), "then the part")
        assertTrue(!bracket.view.inPart)
        assertTrue(!workspace.runKeys("Escape"), "nothing is left to go back from")
    }

    @Test
    fun aDoubleClickOpensTheElementOfTheScopeThatAFaceWasMadeIn() {
        val (nested, inner) = bracket.part.addingElement("inner", boss)
        val part = nested.updating(FeatureId("F2")) { it.copy(element = inner) }
        assertEquals(boss, part.childOf(null, FeatureId("F2")), "from the part, the boss")
        assertEquals(inner, part.childOf(boss, FeatureId("F2")), "from the boss, the element inside it")
        assertEquals(null, part.childOf(inner, FeatureId("F2")), "from its own element, the feature itself")
        assertEquals(null, part.childOf(null, FeatureId("F1")), "the plate is the part's own")
    }

    @Test
    fun aFeatureMadeAnElementOfItsOwnStaysWhereItWasAndShapesTheSameBodies() {
        val volumes = bracket.evaluation.bodies.keys
        bracket.view.select(Selection.Feature(FeatureId("F1")))
        assertTrue(workspace.runCommand(Commands.GROUP))
        val made = bracket.part.element(checkNotNull(bracket.part.feature(FeatureId("F1")).element))
        assertTrue(made.name != "plate", "named for itself, not after the volume in it: ${made.name}")
        assertEquals(null, made.parent)
        assertEquals(made.id, bracket.part.feature(FeatureId("F1")).element)
        assertEquals(Selection.Element(made.id), bracket.view.selection)
        assertEquals(volumes, bracket.evaluation.bodies.keys)
        assertTrue(workspace.runKeys("Delete"))
        assertTrue(bracket.part.features.none { it.id == FeatureId("F1") }, "deleting the element deletes the plate in it")
        bracket.undo()
        assertEquals(made.id, bracket.part.feature(FeatureId("F1")).element, "and undoing brings both back")
    }
}
