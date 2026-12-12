package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Camera
import dittocad.viewport.Picking
import dittocad.viewport.Projection
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What finding the point to turn about costs with the pointer over no volume, between volumes and nearer them than the
 * origin, counted, never timed: the point of the model drawn nearest the pointer, found in a few nodes and edge pieces
 * round it, the same for a model of 16 volumes as for one of 400. Every edge of the model put on the screen first, as
 * it was, took the RC buggy half a second a press, with the model right in the middle of the view (owner, 2026-11-26).
 */
class OrbitPivotWorkTest {
    private val size = 1024 to 768

    private fun blocks(rows: Int): Session {
        var part = Part()
        repeat(rows * rows) { i ->
            val at = listOf("${i % rows * SPACING} mm", "${i / rows * SPACING} mm", "0 mm")
            part = part.adding("block $i", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm", origin = at)).first
        }
        return Session(part, "blocks")
    }

    /** The work of one pivot found with the pointer beside the model's middle; and the point found. */
    private fun pivotWork(rows: Int): Pair<Long, Vec3> {
        val session = blocks(rows)
        val scene = session.scene
        val middle = scene.bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) }.center
        val camera = Camera(middle, VIEWED, yaw = 0.6, pitch = 0.5, projection = Projection.PERSPECTIVE)
        val aim = Aim(scene, Picking(scene), camera, size, snap = 10f)
        val pickables = Pickables(scene)
        // A pixel over no volume nearest the middle of the view, between blocks: the model all round it.
        val centre = checkNotNull(camera.project(middle, size.first, size.second)).pixel
        val over = { at: Offset -> aim.picking.hitAt(camera.ray(at.x.toDouble(), at.y.toDouble(), size.first, size.second)) }
        val pointer = (0 until SEARCHED * SEARCHED).map { i ->
            Offset(centre.x.toFloat() + i % SEARCHED - SEARCHED / 2, centre.y.toFloat() + i / SEARCHED - SEARCHED / 2)
        }.filter { over(it) == null }.minBy { (it - Offset(centre.x.toFloat(), centre.y.toFloat())).getDistance() }
        assertNull(over(pointer), "over no volume")
        // Each body's trees made ahead of the pointer, as they are once the model is shown.
        runBlocking { pickables.warm() }
        val before = pickables.work.count
        val pivot = orbitPivot(session, aim, pickables, OrbitAbout.CURSOR, pointer)
        assertTrue(pivot != Vec3.ZERO, "the model beside the pointer, not the origin")
        val drawn = pickables.edges.flatMap { it.points }.minOf { point ->
            camera.project(point, size.first, size.second)?.pixel?.let { (Offset(it.x.toFloat(), it.y.toFloat()) - pointer).getDistance() }
                ?: Float.MAX_VALUE
        }
        val found = checkNotNull(camera.project(pivot, size.first, size.second)).pixel
            .let { (Offset(it.x.toFloat(), it.y.toFloat()) - pointer).getDistance() }
        assertTrue(found <= drawn + 0.5f, "the point found is drawn $found pixels from the pointer, a corner of the model $drawn")
        return pickables.work.count - before to pivot
    }

    @Test
    fun thePivotBesideTheModelCostsTheSameHoweverLargeTheModel() {
        val (few, _) = pivotWork(FEW)
        val (many, _) = pivotWork(MANY)
        println("pivot beside the model: $few steps for ${FEW * FEW} volumes, $many for ${MANY * MANY}")
        assertTrue(many <= MOST_STEPS, "$many steps for ${MANY * MANY} volumes, at most $MOST_STEPS")
        assertTrue(many <= few * 2, "$many steps for ${MANY * MANY} volumes against $few for ${FEW * FEW}")
    }

    /** Looking away from the model, nothing is found, and the search ends at once. */
    @Test
    fun nothingDrawnFindsNothing() {
        val session = blocks(FEW)
        val away = Camera(Vec3(5000.0, 0.0, 0.0), 300.0, yaw = Math.PI, pitch = 0.0, projection = Projection.PERSPECTIVE)
        val aim = Aim(session.scene, Picking(session.scene), away, size, snap = 10f)
        val pickables = Pickables(session.scene)
        assertEquals(null, pickables.nearestDrawnTo(Offset(100f, 100f), aim))
    }

    private companion object {
        const val SPACING = 30
        const val VIEWED = 900.0
        const val FEW = 4
        const val MANY = 20
        const val MOST_STEPS = 400L
        const val SEARCHED = 81
    }
}
