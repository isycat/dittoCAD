package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchFeature
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Slot tool: three clicks, the two centres and a side, draw a slot whole, its sides touching its round ends, the
 * ends as round as each other; a slot drawn level is held level.
 */
class SlotToolTest {
    private val part = Session(Part(), "plate")
    private val sketch = FeatureId("F1")

    // Looking straight down at the XY plane, 800 by 600 pixels.
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2)
    private val size = 800 to 600

    private fun pointer() = SketchPointer(part, sketch, camera, size, reach = 8f)

    private fun pixel(x: Double, y: Double): Offset = camera.project(Vec3(x, y, 0.0), size.first, size.second)!!.pixel.let {
        Offset(it.x.toFloat(), it.y.toFloat())
    }

    private fun definition() = (part.part.feature(sketch).definition as SketchFeature).sketch

    @Test
    fun threeClicksDrawASlotHeldLevelWithItsEndsTouchingItsSides() {
        part.newSketch()
        part.view.sketch.use(SketchTool.SLOT)
        pointer().click(pixel(-20.0, 0.0), adding = false)
        pointer().click(pixel(20.0, 0.3), adding = false)
        pointer().click(pixel(0.0, 6.0), adding = false)
        val drawn = definition()
        assertEquals(2, drawn.curves.count { it is SketchCurve.Line && !it.construction }, "a line along each side")
        assertEquals(2, drawn.curves.count { it is SketchCurve.Arc }, "a round end at each centre")
        assertEquals(1, drawn.curves.count { it.construction }, "a construction line from centre to centre")
        assertEquals(4, drawn.constraints.count { it is SketchConstraint.Tangent })
        assertTrue(drawn.constraints.any { it is SketchConstraint.Equal }, "ends as round as each other")
        assertTrue(drawn.constraints.any { it is SketchConstraint.Horizontal }, "drawn within a few degrees of level, held level")

        val solved = part.evaluation.sketches.getValue(sketch)
        assertEquals(emptySet(), solved.conflicting)
        // Free to move as a whole, to lengthen, and to widen: its two centres and its width.
        assertEquals(4, solved.freedom.count, "its centres, on one level, and its width")
        val region = regionsOf(solved).single()
        val radius = drawn.curves.filterIsInstance<SketchCurve.Arc>().first().let { solved.geometry.radii.getValue(it.id) }
        val length = drawn.curves.single {
            it.construction
        }.points.map { solved.geometry.points.getValue(it) }.let { (a, b) -> a.distanceTo(b) }
        val area = dittocad.kernel.check.MassProperties.of(
            dittocad.kernel.construct.Solids.extrude(region.profile, dittocad.kernel.math.Frame.WORLD, 1.0, "slot").orThrow(),
        ).volume
        assertTrue(abs(area - (length * 2 * radius + PI * radius * radius)) < 1e-6, "a slot's area: $area")
        // Held level, the centre line settles halfway between the two clicked heights, a little under the side clicked.
        assertTrue(abs(radius - 5.85) < 0.01 && abs(length - 40.0) < 0.01, "as clicked: radius $radius, length $length")
    }
}
