package dittocad.ui

import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Plane
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchCurve
import dittocad.viewport.FaceKey
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A hole sketched on the floor a shell made, and cut by the app's commands, builds on the shell: it is ordered after it
 * and cuts through the floor, a 3 mm round hole through 2 mm.
 */
class HoleInShelledFloorTest {
    private val session = Session(
        Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
            .adding("Shell", ShellFeature("2 mm", open = listOf(FaceReference("F1.top")))).first,
        "block",
    )
    private val workspace = Workspace(session)

    private fun volume() = MassProperties.of(session.evaluation.solids.getValue(BodyId("F1"))).volume

    @Test
    fun aHoleSketchedOnTheShelledFloorGoesAfterTheShellAndCutsTheFloor() {
        val floor = session.evaluation.solids.getValue(BodyId("F1")).faces
            .single { face -> face.surface is Plane && face.edges.all { abs(it.startVertex.position.z - FLOOR) < 1e-9 } }
        session.view.select(Selection.Faces(listOf(FaceKey("F1", floor))))
        assertEquals(true, workspace.runCommand(SketchCommands.SKETCH_ON))
        val sketch = checkNotNull(session.view.sketch.feature)
        session.editSketch(sketch) { drawn ->
            val (withCentre, centre) = drawn.addingPoint(10.0, 10.0)
            withCentre.addingCurve { SketchCurve.Circle(it, centre, RADIUS) }.first
        }
        session.view.sketch.open(null)
        session.view.select(Selection.Feature(sketch))
        val shelled = volume()
        assertEquals(true, workspace.runCommand(SketchCommands.CUT))
        session.view.tool?.let { session.applyTool() }
        val cut = session.part.features.last().id
        assertEquals(listOf(FeatureId("F1"), FeatureId("F2"), cut), session.evaluation.order, "the hole after the shell")
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(PI * RADIUS * RADIUS * FLOOR, shelled - volume(), 1e-6, "a round hole through the floor")
    }

    private companion object {
        const val FLOOR = 2.0
        const val RADIUS = 3.0
    }
}
