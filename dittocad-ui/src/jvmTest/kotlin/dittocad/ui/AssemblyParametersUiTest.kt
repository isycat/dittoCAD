package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import dittocad.model.document.AssemblyId
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.addingAssembly
import dittocad.model.evaluation.movingPart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** An assembly picked shows its own parameters and the document's, each with its lock; every part in it reads its own. */
@OptIn(ExperimentalTestApi::class)
class AssemblyParametersUiTest {
    private val session: Session
    private val group: AssemblyId
    private val block: PartId

    init {
        val (withGroup, id) = Document.of(Part()).withParameter("d", "4 mm").addingAssembly("Group")
        val (withPart, part) = withGroup.addingPart("Block", id)
        session = Session(
            withPart.movingPart(part, id).updatingPart(part) {
                it.adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("5 mm", "5 mm"), "h")).first
            },
            "assembly",
        )
        group = id
        block = part
    }

    private val scope get() = ParameterScope.OfAssembly(group)

    @Test
    fun anAssemblysParameterIsReadByItsPartsAndLockedUntilMadeDrivable() {
        session.setParameter(scope, "h", "12 mm")
        assertEquals(12.0, session.resultOf(block).evaluation.parameters.inScope.getValue("h").value)
        assertEquals(12.0, session.valuesFor(scope).getValue("h").value)
        assertEquals(false, session.parametersOf(scope).single().drivable)
        session.setParameterDrivable(scope, "h", true)
        assertEquals(true, session.document.assemblies.single().parameters.single().drivable)
    }

    @Test
    fun renamingAnAssemblysParameterRenamesWhatReadsIt() {
        session.setParameter(scope, "h", "12 mm")
        assertNull(session.renameParameter(scope, "h", "height"))
        val made = session.document.part(block).features.single().definition as ExtrudeFeature
        assertEquals("height", made.distance)
    }

    @Test
    fun goingToAnAssemblysParameterPicksTheAssembly() {
        session.setParameter(scope, "h", "12 mm")
        session.view.enterPart(block)
        assertTrue(session.goToParameter("h"))
        assertEquals(Selection.Assembly(group), session.view.selection)
    }

    @Test
    fun pickingTheAssemblyShowsItsParametersAndTheDocumentsEachWithALock() = uiTest {
        session.setParameter(scope, "h", "12 mm")
        session.view.enterPart(null)
        session.view.select(Selection.Assembly(group))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        onNodeWithTag("$PARAMETER_ROW:h", useUnmergedTree = true).assertExists()
        onNodeWithTag("$PARAMETER_ROW:d", useUnmergedTree = true).assertExists()
        onNodeWithTag(ADD_PARAMETER, useUnmergedTree = true).assertExists()
        onNodeWithTag("$PARAMETER_LOCK:h", useUnmergedTree = true).performMouseInput { click(center) }
        waitForIdle()
        assertEquals(true, session.parametersOf(scope).single().drivable, "a click on the assembly parameter's lock opens it")
    }
}
