package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.FeatureId
import dittocad.model.document.LoftFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.FeatureOutcome
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A loft through one region of a sketch keeps running through it while the sketch's own tools change the region. */
class LoftOnAnEditedSketchTest {
    // A 30 by 20 rectangle from the origin, a circle apart from it, and a disc 30 up over the rectangle's middle.
    private val low = run {
        var sketch = SketchDefinition()
        val corners = listOf(0.0 to 0.0, 30.0 to 0.0, 30.0 to 20.0, 0.0 to 20.0).map { (x, y) ->
            sketch.addingPoint(x, y).also { sketch = it.first }.second
        }
        corners.indices.forEach { at ->
            sketch = sketch.addingCurve { SketchCurve.Line(it, corners[at], corners[(at + 1) % corners.size]) }.first
        }
        circled(sketch, 60.0, 10.0) to corners.map { it.value }.sorted().joinToString("+")
    }
    private val high = circled(SketchDefinition(origin = listOf("0 mm", "0 mm", "30 mm")), 15.0, 10.0)

    private fun circled(sketch: SketchDefinition, x: Double, y: Double): SketchDefinition {
        val (with, centre) = sketch.addingPoint(x, y)
        return with.addingCurve { SketchCurve.Circle(it, centre, 5.0) }.first
    }

    private val made = Part().adding("low", SketchFeature(low.first)).let { (one, below) ->
        one.adding("high", SketchFeature(high)).let { (two, above) ->
            two.adding(
                "loft",
                LoftFeature(listOf(ProfileDefinition.Sketched(below, listOf(low.second)), ProfileDefinition.Sketched(above))),
            ).let { (part, loft) -> Triple(part, below, loft) }
        }
    }
    private val session = Session(made.first, "loft")
    private val sketch: FeatureId = made.second
    private val loft: FeatureId = made.third

    // Looking straight down at the XY plane, 800 by 600 pixels.
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2)
    private val size = 800 to 600

    private fun click(x: Double, y: Double) {
        val pixel = camera.project(Vec3(x, y, 0.0), size.first, size.second)!!.pixel
        SketchPointer(session, sketch, camera, size, reach = 8f).click(Offset(pixel.x.toFloat(), pixel.y.toFloat()), adding = false)
    }

    private fun volume(): Double {
        assertIs<FeatureOutcome.Done>(session.evaluation.outcomes[loft], "${session.evaluation.outcomes[loft]}")
        val solid = session.evaluation.solids.getValue(BodyId(loft.value))
        assertEquals(emptyList(), BodyCheck.findings(solid))
        return MassProperties.of(solid).volume
    }

    private fun corners(tool: SketchTool) {
        session.view.sketch.open(sketch)
        val whole = volume()
        session.view.sketch.use(tool)
        click(30.0, 20.0)
        val one = volume()
        assertTrue(one < whole, "one corner cut: $one of $whole")
        click(0.0, 20.0)
        val two = volume()
        assertTrue(two < one, "and another: $two of $one")
        session.undo()
        session.undo()
        assertEquals(made.first, session.part, "each undone in one step")
        assertEquals(whole, volume())
    }

    @Test
    fun cornersRoundedInItsProfileRoundTheLoft() = corners(SketchTool.FILLET)

    @Test
    fun cornersCutOffItsProfileAreCutOffTheLoft() = corners(SketchTool.CHAMFER)
}
