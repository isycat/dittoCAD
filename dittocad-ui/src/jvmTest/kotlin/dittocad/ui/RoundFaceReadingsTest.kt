package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import dittocad.kernel.geometry.Cylinder
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.TargetScope
import kotlin.test.Test

/** A curved round face reads its radius alone: no diameter, centre or axis, clutter beside it (report 673). */
@OptIn(ExperimentalTestApi::class)
class RoundFaceReadingsTest {
    // A plate with a hole of radius 3 through it.
    private val part = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("30 mm", "30 mm"), "10 mm")).first.adding(
        "hole",
        ExtrudeFeature(
            ProfileDefinition.Circle("3 mm"),
            "40 mm",
            origin = listOf("15 mm", "15 mm", "-10 mm"),
            operation = Operation.Cut(TargetScope()),
        ),
    ).first

    @Test
    fun aHolesWallReadsItsRadiusAlone() = uiTest {
        val session = Session(part, "plate")
        session.view.select(Selection.Faces(listOf(session.view.shown.faces.first { it.face.surface is Cylinder })))
        setContent { DittoTheme { InspectorContent(session) } }
        waitForIdle()
        onNodeWithText("Radius").assertExists()
        onNodeWithText("3mm", useUnmergedTree = true).assertExists()
        listOf("Diameter", "Centre", "Axis").forEach { onNodeWithText(it).assertDoesNotExist() }
    }
}
