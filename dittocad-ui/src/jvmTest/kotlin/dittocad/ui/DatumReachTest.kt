package dittocad.ui

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.model.document.Datum
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.DatumGeometry
import dittocad.viewport.Sheet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Where a construction plane shows (owner reports 242 and 254): it picks wherever its sheet is drawn, by the one fade
 * that draws it, and its reach stays put while other things change.
 */
class DatumReachTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)

    @Test
    fun aPlanePicksWhereItsSheetIsDrawnAndNotWhereItHasFadedAway() {
        val reach = DatumReach(Vec3.ZERO, 40.0)
        val plane = DatumGeometry.Plane(dittocad.kernel.math.Frame(Vec3.ZERO, Vec3.X, Vec3.Y))
        val out = { share: Double -> Vec3.X * (reach.half * share) }
        // Solid in the middle and most of the way out; where a fifth of it or less shows, it is not seen and does not pick.
        listOf(0.0, 0.5, 0.7).forEach { share ->
            assertTrue(reach.shows(plane, out(share)), "picks $share of the way out, where ${Sheet.fadeAt(share)} of it is drawn")
        }
        listOf(0.85, 1.0, 1.3).forEach { share ->
            assertFalse(reach.shows(plane, out(share)), "does not pick $share of the way out, where ${Sheet.fadeAt(share)} is drawn")
        }
        // The sheet's own corners carry the same fade the picking reads.
        val sheet = reach.sheetOf(plane)
        sheet.corners.forEachIndexed { index, corner ->
            assertEquals(Sheet.fadeAt(corner.length / reach.half), sheet.fades[index], 1e-12, "corner $index")
        }
    }

    @Test
    fun aPlanesReachStaysPutWhileAnUnrelatedSizeChanges() {
        val before = DatumReach.of(sample)
        // The plate a millimetre and then ten longer: the model changes, the plane's reach does not.
        listOf("71 mm", "80 mm").forEach { width ->
            val plate = sample.part.features.first { (it.definition as? FeatureDefinition.Extrude)?.profile is ProfileDefinition.Rectangle }
            sample.update(plate.id) { feature ->
                val extrude = feature.definition as FeatureDefinition.Extrude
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
        assertTrue(large.half >= Vec3(300.0, 200.0, 100.0).length * 0.75, "most of the way across the model each way")
    }

    @Test
    fun aPlanesReachIsHeldWhileAHandleIsHeld() {
        sample.add("deck", FeatureDefinition.Construction(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "5 mm"))))
        assertIs<DatumGeometry.Plane>(sample.evaluation.datums[sample.part.features.last().id])
        val before = DatumReach.of(sample)
        val plate = sample.part.features.first { (it.definition as? FeatureDefinition.Extrude)?.profile is ProfileDefinition.Rectangle }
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
