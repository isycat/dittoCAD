package dittocad.ui

import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.viewport.Picking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * An extrusion of a sketch just made, its tool open: a tap on its Distance arrow, which stands over the region it
 * sweeps, is the arrow's and opens the distance to type; it never takes the region away from the extrusion.
 */
class HandleTapInToolTest {
    private fun rectangle(): SketchDefinition {
        var drawn = SketchDefinition()
        val corners = listOf(0.0 to 0.0, 30.0 to 0.0, 30.0 to 20.0, 0.0 to 20.0).map { (x, y) ->
            drawn.addingPoint(x, y).also { drawn = it.first }.second
        }
        corners.indices.forEach { i -> drawn = drawn.addingCurve { SketchCurve.Line(it, corners[i], corners[(i + 1) % 4]) }.first }
        return drawn
    }

    @Test
    fun aTapOnAnExtrusionInProgressOpensItsDistanceAndKeepsItsRegion() {
        val session = Session(Part().adding("profile", SketchFeature(rectangle())).first, "sketch")
        session.view.select(Selection.Feature(FeatureId("F1")))
        val workspace = Workspace(session)
        check(workspace.runCommand(SketchCommands.EXTRUDE)) { "Extrude runs on the sketch" }
        val extrusion = assertNotNull(session.view.inContext?.feature, "the extrusion just made is open as its tool")
        // It starts at 0, with no end face over the region: given a depth, its end stands under its arrow.
        session.typeDepth()
        val profile = (session.part.feature(extrusion).definition as ExtrudeFeature).profile as ProfileDefinition.Sketched
        val (maker, handles) = assertNotNull(handlesShown(session))
        val arrow = handles.first { it.name == HandleName.DISTANCE }
        val end = session.view.shown.faces.first { it.face.name.value == "${extrusion.value}.top" }
        val region = Input.Region(profile.sketch, profile.regions?.firstOrNull() ?: "")
        val under = Under(Pick.OnFace(end), region = region)
        assertNotNull(session.inputAt(extrusion, under), "a click on the model there takes the region")
        assertNull(session.inputUnderHandle(extrusion, under), "a tap on the arrow there is the arrow's")
        session.tapped(maker, listOf(arrow))
        val aim = Aim(session.view.shown, Picking(session.view.shown), session.view.camera, WIDE to HIGH, SNAP)
        val (sizes, set) = typableSizes(session, aim, overOf(session, aim), LABEL, handlesShown(session))
        val distance = assertNotNull(sizes.firstOrNull { it.key == session.view.editingSize }, "the distance opens to type")
        set(distance, "30 mm")
        assertEquals("30 mm", (session.part.feature(extrusion).definition as ExtrudeFeature).distance)
    }

    private companion object {
        const val WIDE = 1600
        const val HIGH = 1000
        const val SNAP = 8f
        const val LABEL = 60f
    }
}
