package dittocad.ui

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.DatumGeometry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Where a construction plane shows (owner reports 242, 254 and 357): it picks wherever its flat sheet is drawn, out to
 * its sharp edges and no further, and its reach stays put while other things change.
 */
class DatumReachTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)

    @Test
    fun aPlanePicksWhereItsSheetIsDrawnOutToItsEdgesAndNoFurther() {
        val reach = DatumReach(Vec3.ZERO, 40.0)
        val plane = DatumGeometry.Plane(dittocad.kernel.math.Frame(Vec3.ZERO, Vec3.X, Vec3.Y))
        val out = { x: Double, y: Double -> Vec3(reach.half * x, reach.half * y, 0.0) }
        // Within the square, out to its sides and corners, it is drawn and picks; past them it is neither.
        listOf(0.0 to 0.0, 0.7 to 0.0, 0.99 to 0.0, 0.99 to 0.99, -0.99 to 0.5).forEach { (x, y) ->
            assertTrue(reach.shows(plane, out(x, y)), "picks at ($x, $y) of its half")
        }
        listOf(1.01 to 0.0, 0.0 to -1.01, 1.3 to 1.3).forEach { (x, y) ->
            assertFalse(reach.shows(plane, out(x, y)), "does not pick at ($x, $y) of its half")
        }
        // The sheet painted is that very square.
        val sheet = reach.sheetOf(plane)
        assertEquals(setOf(out(-1.0, -1.0), out(1.0, -1.0), out(1.0, 1.0), out(-1.0, 1.0)), sheet.corners.toSet())
    }

    @Test
    fun aPlanesReachStaysPutWhileAnUnrelatedSizeChanges() {
        val before = DatumReach.of(sample)
        // The plate a millimetre and then ten longer: the model changes, the plane's reach does not.
        listOf("71 mm", "80 mm").forEach { width ->
            val plate = sample.part.features.first { (it.definition as? ExtrudeFeature)?.profile is ProfileDefinition.Rectangle }
            sample.update(plate.id) { feature ->
                val extrude = feature.definition as ExtrudeFeature
                feature.copy(definition = extrude.copy(profile = (extrude.profile as ProfileDefinition.Rectangle).copy(width = width)))
            }
            assertEquals(before, DatumReach.of(sample), "with the plate $width wide")
        }
    }

    @Test
    fun aReachGrowsOnlyWhenTheModelOutgrowsIt() {
        val small = DatumReach.around(Aabb(Vec3.ZERO, Vec3(30.0, 20.0, 8.0)))
        assertEquals(small, DatumReach.around(Aabb(Vec3.ZERO, Vec3(31.0, 20.0, 9.0))), "a little larger, the same")
        val large = DatumReach.around(Aabb(Vec3.ZERO, Vec3(300.0, 200.0, 100.0)))
        assertNotEquals(small, large, "ten times larger, wider")
        assertTrue(large.half >= Vec3(300.0, 200.0, 100.0).length * 0.5, "half the way across the model each way")
        assertTrue(large.half <= Vec3(300.0, 200.0, 100.0).length, "never more than across it each way (493)")
    }

    @Test
    fun aPlanesReachIsHeldWhileAHandleIsHeld() {
        sample.add("deck", ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "5 mm"))))
        assertIs<DatumGeometry.Plane>(sample.evaluation.datums[sample.part.features.last().id])
        val before = DatumReach.of(sample)
        val plate = sample.part.features.first { (it.definition as? ExtrudeFeature)?.profile is ProfileDefinition.Rectangle }
        val handle = handlesOf(plate, sample.evaluation.parameters.inScope, sample.evaluation.sketches, Vec3.X)
            .first { it.name == HandleName.WIDTH }
        sample.view.dragging = LiveDrag(handle, handle.length, Snap.NONE)
        // Pulled out to five times the model: held as it was while the handle is held, then fitted once it is let go.
        sample.dragTo(plate.id, checkNotNull(handle.drag(handle.length * 5)))
        assertEquals(before, DatumReach.of(sample), "held while the handle is")
        sample.view.dragging = null
        assertNotEquals(before, DatumReach.of(sample), "fitted to the model once let go")
    }
}
