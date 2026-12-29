package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import com.isycat.compose.ditto.ItemList
import dittocad.model.document.Anchor
import dittocad.model.document.Axis
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.SketchPlane
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.linkingSnap
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * CON-04 (Model: links): an element's link parts are listed one by one, each saying what it holds (its location, its
 * facing, its aim) and what it is tied to, a turned facing's angle typed as an angle; unlinking one leaves the rest.
 */
@OptIn(ExperimentalTestApi::class)
class LinkPartRowsTest {
    private val withFlat = Part().adding("flat", ConstructionFeature(Datum.Plane(SketchPlane.XY)))
    private val withHinge = withFlat.first.adding("hinge", ConstructionFeature(Datum.Line(Axis.X)))
    private val made = withHinge.first.adding("tilted", ConstructionFeature(Datum.Plane()))
    private val part = made.first
    private val session = Session(part, "tilt")
    private val owner = HandleOwner.Feature(made.second)
    private val hinge = Anchor.Construction(part.id, withHinge.second)
    private val located = SnapLink(SnappedHandle(part.id, owner, HandleNames.LOCATION), hinge)
    private val facing = SnapLink(
        SnappedHandle(part.id, owner, listOf(HandleNames.FACING)),
        Anchor.Turned(part.id, Anchor.Construction(part.id, withFlat.second), hinge),
        "30 deg",
    )

    init {
        session.changeDocument(session.document.linkingSnap(located).linkingSnap(facing))
    }

    @Test
    fun eachPartSaysWhatItHoldsAndATurnedFacingsAngleIsTypedAsAnAngle() = uiTest {
        setContent { DittoTheme { ItemList(listOf(located, facing).map { snapItem(session, it) }, null, {}) } }
        waitForIdle()
        assertEquals(2, onAllNodesWithTag(SNAP_LINK_ROW).fetchSemanticsNodes().size, "one row a part")
        onNodeWithText("Located at").assertExists()
        onNodeWithText("Facing").assertExists()
        onNodeWithText("Angle").assertExists()
        onNodeWithText("Distance").assertDoesNotExist()
    }

    @Test
    fun unlinkingOnePartLeavesTheOther() {
        session.unlinkSnap(located)
        assertEquals(listOf(facing.copy(offset = "")), session.document.snapLinks, "the facing part stays")
        assertEquals(
            ConstructionFeature(Datum.Plane(angle = "30 deg")),
            session.part.feature(made.second).definition,
            "and the plane's own angle",
        )
    }
}
