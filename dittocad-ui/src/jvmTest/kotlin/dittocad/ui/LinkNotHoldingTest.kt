package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.linkingSnap
import dittocad.model.evaluation.facePointAt
import dittocad.model.evaluation.middleOf
import kotlin.test.Test
import kotlin.test.assertNotNull

/** A link part whose target is gone says so under its row, with why, and stops saying so once the target is back. */
@OptIn(ExperimentalTestApi::class)
class LinkNotHoldingTest {
    @Test
    fun aPlaneFacingADeletedTopSaysItsFacingIsNotHolding() = uiTest {
        val (withPlate, plate) = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "20 mm"))
        val (part, plane) = withPlate.adding("plane", ConstructionFeature(Datum.Plane(SketchPlane.XY)))
        val session = Session(part, "held")
        val top = session.evaluation.solids.getValue(BodyId(plate.value)).faces
            .single { it.surface is Plane && (it.normalAt(middleOf(it)) dot Vec3.Z) > 0.5 }
        val anchor = assertNotNull(facePointAt(part.id, BodyId(plate.value), top, middleOf(top), session.evaluation.solids))
        val link = SnapLink(SnappedHandle(part.id, HandleOwner.Feature(plane), listOf(HandleNames.FACING)), anchor)
        session.changeDocument(session.document.linkingSnap(link))
        session.change(session.part.updating(plate) { it.copy(suppressed = true) })
        setContent { DittoTheme { PanelsAlone { SnapLinksSection(session, part.id, link.handle.of) } } }
        waitForIdle()
        onNode(NOT_HOLDING, useUnmergedTree = true).assertExists()
        session.change(session.part.updating(plate) { it.copy(suppressed = false) })
        waitForIdle()
        onNode(NOT_HOLDING, useUnmergedTree = true).assertDoesNotExist()
    }

    private companion object {
        val NOT_HOLDING = hasText("Not holding", substring = true)
    }
}
