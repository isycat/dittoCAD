package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test

/** The inspector reads what a volume, a composite element or a cut picked takes up or takes away (report 674). */
@OptIn(ExperimentalTestApi::class)
class VolumeReadingTest {
    private fun block(x: String, operation: Operation = Operation.NewBody, height: String = "10 mm") =
        ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "10 mm"), height, origin = listOf(x, "0 mm", "0 mm"), operation = operation)

    // Two blocks of 20 x 10 x 10 side by side in a composite, and a cut of 5 x 10 x 10 taken from the second.
    private fun session(): Pair<Session, dittocad.model.document.ElementId> {
        val (withElement, element) = Part().addingElement("pair")
        val part = withElement.adding("left", block("0 mm"), element = element).first
            .adding("right", block("20 mm"), element = element).first
            .adding("notch", block("35 mm", Operation.Cut()).copy(profile = ProfileDefinition.Rectangle("5 mm", "10 mm"))).first
        return Session(part, "volumes") to element
    }

    private fun readsFor(session: Session, selection: Selection, label: String, value: String) = uiTest {
        session.view.select(selection)
        setContent { DittoTheme { InspectorContent(session) } }
        waitForIdle()
        onNodeWithText(label).assertExists()
        onNodeWithText(drawn(value)).assertExists()
    }

    @Test
    fun aVolumeReadsItsVolume() {
        val session = Session(Part().adding("block", block("0 mm")).first, "volumes")
        readsFor(session, Selection.Body(BodyId("F1")), "Volume", Units.shown.volume(2000.0))
    }

    @Test
    fun aCompositeReadsItsCombinedSolid() = uiTest {
        val (session, element) = session()
        session.view.select(Selection.Element(element))
        setContent { DittoTheme { InspectorContent(session) } }
        waitForIdle()
        onNodeWithText("Volume").assertExists()
        // 2 000 and 2 000 joined, less the 500 the notch takes.
        onNodeWithText(drawn(Units.shown.volume(3500.0))).assertExists()
    }

    @Test
    fun aCutReadsWhatItTakesAway() {
        val pocket = block("5 mm", Operation.Cut(), height = "4 mm").copy(profile = ProfileDefinition.Rectangle("5 mm", "5 mm"))
        val part = Part().adding("block", block("0 mm")).first.adding("pocket", pocket.copy(origin = listOf("5 mm", "2 mm", "6 mm"))).first
        readsFor(Session(part, "volumes"), Selection.Feature(FeatureId("F2")), "Cuts", "−" + Units.shown.volume(100.0))
    }
}
