package dittocad.ui

import dittocad.kernel.check.MassProperties
import dittocad.model.document.CodeFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPointId
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * An extrusion of a sketch converted to code from the selection's actions, the sketch staying visual; and a script
 * written by hand bound to a sketch of the part from the inspector.
 */
class SketchInputsTest {
    /** A disc of radius 5 mm about the origin. */
    private val disc: SketchDefinition = SketchDefinition().addingCurve { SketchCurve.Circle(it, SketchPointId.ORIGIN, 4.0) }
        .let { (sketch, circle) -> sketch.constrained(SketchConstraint.Radius(circle, "5 mm")) }

    private fun volume(session: Session) = session.evaluation.solids.values.sumOf { MassProperties.of(it).volume }

    @Test
    fun anExtrusionOfASketchConvertsToCodeTheSketchStaying() {
        val part = Part().adding("disc", SketchFeature(disc)).first
            .adding("puck", ExtrudeFeature(ProfileDefinition.Sketched(FeatureId("F1")), "4 mm")).first
        val session = Session(part, "puck")
        val workspace = Workspace(session)
        session.view.select(Selection.Feature(FeatureId("F2")))
        assertTrue(workspace.runCommand(CONVERT))
        val code = assertIs<CodeFeature>(session.part.feature(FeatureId("F2")).definition)
        assertEquals(mapOf("outline" to FeatureId("F1")), code.sketches)
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(PI * 25.0 * 4.0, volume(session), 1e-6)
    }

    @Test
    fun aScriptsSketchInputIsBoundFromTheInspector() {
        val source = "val outline by sketch()\nval puck by volume(extrude(outline, 4.mm))\n"
        val session = Session(Part().adding("disc", SketchFeature(disc)).first.adding("puck", CodeFeature(source)).first, "puck")
        assertTrue(session.evaluation.problems.any { "outline" in it.said.toString() }, "${session.evaluation.problems}")
        session.bindSketch(FeatureId("F2"), "outline", FeatureId("F1"))
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(PI * 25.0 * 4.0, volume(session), 1e-6)
    }
}
